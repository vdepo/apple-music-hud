package com.applemusichud;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Local loopback HTTP/JSON bridge for browser-based music services (YouTube Music, SoundCloud).
 * Event-driven with long-polling commands so idle CPU stays near 0%.
 */
public final class BrowserBridgeService {
    private static final ModLog LOGGER = ModLog.get(ModConstants.MOD_ID);
    private static final Gson GSON = new Gson();
    private static final long CONNECTED_TTL_MS = 15_000L;
    private static final long MAX_LONG_POLL_MS = 25_000L;
    private static final int MAX_BODY_BYTES = 2 * 1024 * 1024;
    private static final int MAX_QUEUED_COMMANDS = 32;

    public static final String PROVIDER_YOUTUBE_MUSIC = "youtube_music";
    public static final String PROVIDER_SOUNDCLOUD = "soundcloud";

    public static final class NowPlayingUpdate {
        private final String provider;
        private final TrackState trackState;
        private final int volume;
        private final String artworkUrl;

        public NowPlayingUpdate(String provider, TrackState trackState, int volume, String artworkUrl) {
            this.provider = provider;
            this.trackState = trackState;
            this.volume = volume;
            this.artworkUrl = artworkUrl;
        }

        public String provider() { return provider; }
        public TrackState trackState() { return trackState; }
        public int volume() { return volume; }
        public String artworkUrl() { return artworkUrl; }
    }

    private static final class ProviderBucket {
        volatile long lastSeenMs;
        volatile List<PlaylistItem> playlists = Collections.emptyList();
        volatile List<AlbumItem> albums = Collections.emptyList();
        volatile List<LibraryTrackItem> allTracks = Collections.emptyList();
        final Map<String, List<LibraryTrackItem>> playlistTracks = new ConcurrentHashMap<>();
        final Map<String, List<LibraryTrackItem>> albumTracks = new ConcurrentHashMap<>();
        final Map<String, String> artUrls = new ConcurrentHashMap<>();
        final Deque<JsonObject> commandQueue = new ArrayDeque<>();
    }

    private final BrowserBridgeConfig config;
    private final ExecutorService serverExecutor;
    private final ExecutorService artExecutor;
    private final Map<String, ProviderBucket> buckets = new ConcurrentHashMap<>();
    private final AtomicBoolean running = new AtomicBoolean(false);

    private volatile HttpServer server;
    private volatile int boundPort;
    private volatile Consumer<String> libraryUpdateListener;
    private volatile Consumer<NowPlayingUpdate> nowPlayingListener;

    public BrowserBridgeService(java.nio.file.Path configDir) {
        this(BrowserBridgeConfig.load(configDir));
    }

    BrowserBridgeService(BrowserBridgeConfig config) {
        this.config = config;
        this.boundPort = config.port;
        this.serverExecutor = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "apple-music-hud-bridge");
            t.setDaemon(true);
            return t;
        });
        this.artExecutor = Executors.newFixedThreadPool(2, r -> {
            Thread t = new Thread(r, "apple-music-hud-bridge-art");
            t.setDaemon(true);
            return t;
        });
        buckets.put(PROVIDER_YOUTUBE_MUSIC, new ProviderBucket());
        buckets.put(PROVIDER_SOUNDCLOUD, new ProviderBucket());
    }

    public void setLibraryUpdateListener(Consumer<String> listener) {
        this.libraryUpdateListener = listener;
    }

    public void setNowPlayingListener(Consumer<NowPlayingUpdate> listener) {
        this.nowPlayingListener = listener;
    }

    public int getPort() {
        return boundPort;
    }

    public String getToken() {
        return config.token;
    }

    public boolean isRunning() {
        return running.get();
    }

    public void start() {
        if (!config.enabled || !running.compareAndSet(false, true)) {
            return;
        }
        try {
            HttpServer srv = HttpServer.create(new InetSocketAddress("127.0.0.1", config.port), 0);
            srv.createContext("/health", this::handleHealth);
            srv.createContext("/v1/sync", this::handleSync);
            srv.createContext("/v1/commands", this::handleCommands);
            srv.createContext("/v1/disconnect", this::handleDisconnect);
            srv.setExecutor(serverExecutor);
            srv.start();
            this.server = srv;
            this.boundPort = srv.getAddress().getPort();
            LOGGER.info("Apple Music HUD: browser bridge listening on http://127.0.0.1:{}", boundPort);
        } catch (IOException e) {
            running.set(false);
            LOGGER.warn("Apple Music HUD: failed to start browser bridge on port {}", config.port, e);
        }
    }

    public void shutdown() {
        running.set(false);
        for (ProviderBucket bucket : buckets.values()) {
            synchronized (bucket.commandQueue) {
                bucket.commandQueue.notifyAll();
            }
        }
        HttpServer srv = server;
        server = null;
        if (srv != null) {
            srv.stop(0);
        }
        serverExecutor.shutdownNow();
        artExecutor.shutdownNow();
    }

    public boolean isConnected(String provider) {
        ProviderBucket b = bucketFor(provider);
        if (b == null || b.lastSeenMs == 0L) {
            return false;
        }
        return (System.currentTimeMillis() - b.lastSeenMs) <= CONNECTED_TTL_MS;
    }

    public List<PlaylistItem> getPlaylists(String provider) {
        ProviderBucket b = bucketFor(provider);
        return b == null ? Collections.emptyList() : b.playlists;
    }

    public List<LibraryTrackItem> getPlaylistTracks(String provider, String playlistId) {
        ProviderBucket b = bucketFor(provider);
        if (b == null || playlistId == null) {
            return null;
        }
        return b.playlistTracks.get(playlistId);
    }

    public List<AlbumItem> getAlbums(String provider) {
        ProviderBucket b = bucketFor(provider);
        return b == null ? Collections.emptyList() : b.albums;
    }

    public List<LibraryTrackItem> getAlbumTracks(String provider, String albumName) {
        ProviderBucket b = bucketFor(provider);
        if (b == null || albumName == null) {
            return null;
        }
        return b.albumTracks.get(albumName);
    }

    public List<LibraryTrackItem> getAllTracks(String provider) {
        ProviderBucket b = bucketFor(provider);
        return b == null ? Collections.emptyList() : b.allTracks;
    }

    public void requestPlaylists(String provider) {
        enqueueCommand(provider, cmd("refresh_playlists"));
    }

    public void requestPlaylistTracks(String provider, String playlistId) {
        JsonObject c = cmd("refresh_playlist_tracks");
        c.addProperty("playlistId", playlistId);
        enqueueCommand(provider, c);
    }

    public void requestAlbums(String provider) {
        enqueueCommand(provider, cmd("refresh_albums"));
    }

    public void requestAlbumTracks(String provider, String albumName) {
        JsonObject c = cmd("refresh_album_tracks");
        c.addProperty("albumName", albumName);
        enqueueCommand(provider, c);
    }

    public void requestAllTracks(String provider) {
        enqueueCommand(provider, cmd("refresh_all_tracks"));
    }

    public void playPause(String provider) {
        enqueueCommand(provider, cmd("playpause"));
    }

    public void nextTrack(String provider) {
        enqueueCommand(provider, cmd("next"));
    }

    public void previousTrack(String provider) {
        enqueueCommand(provider, cmd("prev"));
    }

    public void setVolume(String provider, int volume) {
        JsonObject c = cmd("set_volume");
        c.addProperty("volume", Math.max(0, Math.min(100, volume)));
        enqueueCommand(provider, c);
    }

    public void playPlaylist(String provider, String playlistId, boolean shuffle) {
        JsonObject c = cmd("play_playlist");
        c.addProperty("playlistId", playlistId);
        c.addProperty("shuffle", shuffle);
        enqueueCommand(provider, c);
    }

    public void playTrack(String provider, String playlistId, String trackId) {
        JsonObject c = cmd("play_track");
        c.addProperty("playlistId", playlistId);
        c.addProperty("trackId", trackId);
        enqueueCommand(provider, c);
    }

    public void playAlbum(String provider, String albumName, boolean shuffle) {
        JsonObject c = cmd("play_album");
        c.addProperty("albumName", albumName);
        c.addProperty("shuffle", shuffle);
        enqueueCommand(provider, c);
    }

    public void playLibraryTrack(String provider, String trackId, String albumName) {
        JsonObject c = cmd("play_library_track");
        c.addProperty("trackId", trackId);
        c.addProperty("albumName", albumName == null ? "" : albumName);
        enqueueCommand(provider, c);
    }

    public void openProviderInBrowser(String provider) {
        String url = PROVIDER_SOUNDCLOUD.equals(provider)
            ? "https://soundcloud.com/you/library"
            : "https://music.youtube.com/library";
        openBrowser(url);
    }

    public void fetchArtwork(String provider, String artKey, LibraryArtworkSink cache) {
        ProviderBucket b = bucketFor(provider);
        String url = b == null ? null : b.artUrls.get(artKey);
        if (!isHttpUrl(url)) {
            cache.markMissing(artKey);
            return;
        }
        artExecutor.submit(() -> {
            try {
                SimpleHttp.Response resp = SimpleHttp.send("GET", url, null, null, 5000, 8000);
                if (resp.statusCode() == 200 && resp.bodyBytes().length > 0) {
                    cache.submitPending(artKey, resp.bodyBytes());
                } else {
                    cache.markMissing(artKey);
                }
            } catch (Exception e) {
                LOGGER.debug("Failed to load bridge artwork for {}", artKey, e);
                cache.markMissing(artKey);
            }
        });
    }

    public void fetchNowPlayingArtwork(String url, String trackKey, ArtworkSink artworkManager) {
        if (!isHttpUrl(url)) {
            artworkManager.clearArtwork(trackKey);
            return;
        }
        artExecutor.submit(() -> {
            try {
                SimpleHttp.Response resp = SimpleHttp.send("GET", url, null, null, 5000, 8000);
                if (resp.statusCode() == 200 && resp.bodyBytes().length > 0) {
                    artworkManager.submitPendingArtwork(trackKey, resp.bodyBytes());
                } else {
                    artworkManager.clearArtwork(trackKey);
                }
            } catch (Exception e) {
                LOGGER.debug("Failed to load bridge now-playing artwork", e);
                artworkManager.clearArtwork(trackKey);
            }
        });
    }

    private void handleHealth(HttpExchange ex) throws IOException {
        if (handleCorsAndAuth(ex)) return;
        if (!"GET".equalsIgnoreCase(ex.getRequestMethod())) {
            replyJson(ex, 405, "{\"error\":\"method_not_allowed\"}");
            return;
        }
        JsonObject res = new JsonObject();
        res.addProperty("ok", true);
        res.addProperty("port", boundPort);
        JsonObject providers = new JsonObject();
        providers.addProperty(PROVIDER_YOUTUBE_MUSIC, isConnected(PROVIDER_YOUTUBE_MUSIC));
        providers.addProperty(PROVIDER_SOUNDCLOUD, isConnected(PROVIDER_SOUNDCLOUD));
        res.add("connected", providers);
        replyJson(ex, 200, GSON.toJson(res));
    }

    private void handleSync(HttpExchange ex) throws IOException {
        if (handleCorsAndAuth(ex)) return;
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            replyJson(ex, 405, "{\"error\":\"method_not_allowed\"}");
            return;
        }
        String body = readBody(ex);
        if (body == null) {
            replyJson(ex, 413, "{\"error\":\"payload_too_large\"}");
            return;
        }
        JsonObject root;
        try {
            root = parseJsonObject(body);
        } catch (Exception e) {
            replyJson(ex, 400, "{\"error\":\"invalid_json\"}");
            return;
        }

        String provider = normalizeProvider(str(root, "provider"));
        ProviderBucket bucket = bucketFor(provider);
        if (bucket == null) {
            replyJson(ex, 400, "{\"error\":\"unknown_provider\"}");
            return;
        }

        bucket.lastSeenMs = System.currentTimeMillis();
        boolean libraryChanged = false;

        if (root.has("playlists") && root.get("playlists").isJsonArray()) {
            List<PlaylistItem> list = new ArrayList<>();
            for (JsonElement el : root.getAsJsonArray("playlists")) {
                if (!el.isJsonObject()) continue;
                JsonObject o = el.getAsJsonObject();
                String id = str(o, "id");
                String name = str(o, "name");
                if (!id.isEmpty() && !name.isEmpty()) {
                    list.add(new PlaylistItem(id, name));
                }
            }
            bucket.playlists = Collections.unmodifiableList(list);
            libraryChanged = true;
        }

        if (root.has("playlistTracks") && root.get("playlistTracks").isJsonObject()) {
            JsonObject map = root.getAsJsonObject("playlistTracks");
            for (Map.Entry<String, JsonElement> entry : map.entrySet()) {
                if (entry.getValue().isJsonArray()) {
                    bucket.playlistTracks.put(entry.getKey(), parseTracks(entry.getValue().getAsJsonArray(), bucket));
                    libraryChanged = true;
                }
            }
        }

        if (root.has("albums") && root.get("albums").isJsonArray()) {
            List<AlbumItem> list = new ArrayList<>();
            for (JsonElement el : root.getAsJsonArray("albums")) {
                if (!el.isJsonObject()) continue;
                JsonObject o = el.getAsJsonObject();
                String name = str(o, "name");
                String artist = str(o, "artist");
                if (!name.isEmpty()) {
                    list.add(new AlbumItem(name, artist));
                    String artUrl = str(o, "artworkUrl");
                    if (isHttpUrl(artUrl)) {
                        bucket.artUrls.put("alb:" + name, artUrl);
                    }
                }
            }
            bucket.albums = Collections.unmodifiableList(list);
            libraryChanged = true;
        }

        if (root.has("albumTracks") && root.get("albumTracks").isJsonObject()) {
            JsonObject map = root.getAsJsonObject("albumTracks");
            for (Map.Entry<String, JsonElement> entry : map.entrySet()) {
                if (entry.getValue().isJsonArray()) {
                    bucket.albumTracks.put(entry.getKey(), parseTracks(entry.getValue().getAsJsonArray(), bucket));
                    libraryChanged = true;
                }
            }
        }

        if (root.has("allTracks") && root.get("allTracks").isJsonArray()) {
            bucket.allTracks = parseTracks(root.getAsJsonArray("allTracks"), bucket);
            libraryChanged = true;
        }

        if (libraryChanged) {
            Consumer<String> listener = libraryUpdateListener;
            if (listener != null) {
                listener.accept(provider);
            }
        }

        if (root.has("state") && root.get("state").isJsonObject()) {
            JsonObject st = root.getAsJsonObject("state");
            boolean hasTrack = st.has("hasTrack") ? st.get("hasTrack").getAsBoolean() : !str(st, "title").isEmpty();
            boolean playing = st.has("playing") && st.get("playing").getAsBoolean();
            String trackId = str(st, "trackId");
            String title = str(st, "title");
            String artist = str(st, "artist");
            double duration = num(st, "durationSeconds");
            double position = num(st, "positionSeconds");
            int vol = st.has("volume") && !st.get("volume").isJsonNull() ? st.get("volume").getAsInt() : -1;
            String artUrl = str(st, "artworkUrl");

            TrackState trackState = hasTrack
                ? new TrackState(true, playing, trackId, title, artist, duration, position, System.nanoTime())
                : TrackState.EMPTY;
            Consumer<NowPlayingUpdate> listener = nowPlayingListener;
            if (listener != null) {
                listener.accept(new NowPlayingUpdate(provider, trackState, vol, artUrl));
            }
        }

        replyJson(ex, 200, "{\"ok\":true}");
    }

    private void handleCommands(HttpExchange ex) throws IOException {
        if (handleCorsAndAuth(ex)) return;
        if (!"GET".equalsIgnoreCase(ex.getRequestMethod())) {
            replyJson(ex, 405, "{\"error\":\"method_not_allowed\"}");
            return;
        }
        Map<String, String> params = parseQuery(ex.getRequestURI().getRawQuery());
        String provider = normalizeProvider(params.get("provider"));
        ProviderBucket bucket = bucketFor(provider);
        if (bucket == null) {
            replyJson(ex, 400, "{\"error\":\"unknown_provider\"}");
            return;
        }
        bucket.lastSeenMs = System.currentTimeMillis();

        long waitMs = 0L;
        if (params.containsKey("waitMs")) {
            try {
                waitMs = Math.max(0L, Math.min(MAX_LONG_POLL_MS, Long.parseLong(params.get("waitMs"))));
            } catch (NumberFormatException ignored) {
            }
        }

        List<JsonObject> drained = drainCommands(bucket, waitMs);
        bucket.lastSeenMs = System.currentTimeMillis();

        JsonObject res = new JsonObject();
        JsonArray arr = new JsonArray();
        for (JsonObject c : drained) {
            arr.add(c);
        }
        res.add("commands", arr);
        replyJson(ex, 200, GSON.toJson(res));
    }

    private void handleDisconnect(HttpExchange ex) throws IOException {
        if (handleCorsAndAuth(ex)) return;
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            replyJson(ex, 405, "{\"error\":\"method_not_allowed\"}");
            return;
        }
        String body = readBody(ex);
        if (body == null) {
            replyJson(ex, 413, "{\"error\":\"payload_too_large\"}");
            return;
        }
        try {
            JsonObject root = parseJsonObject(body);
            String provider = normalizeProvider(str(root, "provider"));
            ProviderBucket bucket = bucketFor(provider);
            if (bucket != null) {
                bucket.lastSeenMs = 0L;
                synchronized (bucket.commandQueue) {
                    bucket.commandQueue.clear();
                    bucket.commandQueue.notifyAll();
                }
            }
        } catch (Exception ignored) {
        }
        replyJson(ex, 200, "{\"ok\":true}");
    }

    private List<JsonObject> drainCommands(ProviderBucket bucket, long waitMs) {
        synchronized (bucket.commandQueue) {
            if (bucket.commandQueue.isEmpty() && waitMs > 0L && running.get()) {
                long deadline = System.currentTimeMillis() + waitMs;
                while (bucket.commandQueue.isEmpty() && running.get()) {
                    long remaining = deadline - System.currentTimeMillis();
                    if (remaining <= 0L) {
                        break;
                    }
                    try {
                        bucket.commandQueue.wait(remaining);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
            if (bucket.commandQueue.isEmpty()) {
                return Collections.emptyList();
            }
            List<JsonObject> out = new ArrayList<>(bucket.commandQueue.size());
            while (!bucket.commandQueue.isEmpty()) {
                out.add(bucket.commandQueue.pollFirst());
            }
            return out;
        }
    }

    private void enqueueCommand(String provider, JsonObject command) {
        ProviderBucket bucket = bucketFor(provider);
        if (bucket == null) {
            return;
        }
        synchronized (bucket.commandQueue) {
            while (bucket.commandQueue.size() >= MAX_QUEUED_COMMANDS) {
                bucket.commandQueue.pollFirst();
            }
            bucket.commandQueue.addLast(command);
            bucket.commandQueue.notifyAll();
        }
    }

    private boolean handleCorsAndAuth(HttpExchange ex) throws IOException {
        ex.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        ex.getResponseHeaders().set("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
        ex.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type, X-Bridge-Token");
        if ("OPTIONS".equalsIgnoreCase(ex.getRequestMethod())) {
            ex.sendResponseHeaders(204, -1);
            ex.close();
            return true;
        }
        String supplied = ex.getRequestHeaders().getFirst("X-Bridge-Token");
        if (supplied == null || !supplied.equals(config.token)) {
            replyJson(ex, 401, "{\"error\":\"unauthorized\"}");
            return true;
        }
        return false;
    }

    private List<LibraryTrackItem> parseTracks(JsonArray arr, ProviderBucket bucket) {
        List<LibraryTrackItem> list = new ArrayList<>(arr.size());
        for (JsonElement el : arr) {
            if (!el.isJsonObject()) continue;
            JsonObject o = el.getAsJsonObject();
            String id = str(o, "id");
            String title = str(o, "title");
            String artist = str(o, "artist");
            String album = str(o, "album");
            double duration = num(o, "durationSeconds");
            if (id.isEmpty() || title.isEmpty()) continue;
            LibraryTrackItem item = new LibraryTrackItem(id, title, artist, album, duration);
            list.add(item);
            String artUrl = str(o, "artworkUrl");
            if (isHttpUrl(artUrl)) {
                bucket.artUrls.put(item.artKey(), artUrl);
            }
        }
        return Collections.unmodifiableList(list);
    }

    private ProviderBucket bucketFor(String provider) {
        String key = normalizeProvider(provider);
        return key == null ? null : buckets.get(key);
    }

    private static String normalizeProvider(String provider) {
        if (provider == null) return null;
        String lower = provider.trim().toLowerCase(Locale.ROOT);
        if ("youtube_music".equals(lower) || "ytmusic".equals(lower) || "youtube".equals(lower)) {
            return PROVIDER_YOUTUBE_MUSIC;
        }
        if ("soundcloud".equals(lower) || "sc".equals(lower)) {
            return PROVIDER_SOUNDCLOUD;
        }
        return null;
    }

    private static JsonObject cmd(String type) {
        JsonObject o = new JsonObject();
        o.addProperty("type", type);
        return o;
    }

    private static String readBody(HttpExchange ex) throws IOException {
        try (InputStream is = ex.getRequestBody()) {
            byte[] buf = readUpTo(is, MAX_BODY_BYTES + 1);
            if (buf.length > MAX_BODY_BYTES) {
                return null;
            }
            return new String(buf, StandardCharsets.UTF_8);
        }
    }

    private static void replyJson(HttpExchange ex, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static Map<String, String> parseQuery(String query) {
        if (query == null || query.trim().isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, String> map = new ConcurrentHashMap<>();
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                try {
                    String k = URLDecoder.decode(pair.substring(0, eq), "UTF-8");
                    String v = URLDecoder.decode(pair.substring(eq + 1), "UTF-8");
                    map.put(k, v);
                } catch (java.io.UnsupportedEncodingException e) {
                    throw new IllegalStateException(e);
                }
            }
        }
        return map;
    }

    private static byte[] readUpTo(InputStream is, int maxBytes) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int remaining = maxBytes;
        while (remaining > 0) {
            int n = is.read(chunk, 0, Math.min(chunk.length, remaining));
            if (n < 0) {
                break;
            }
            out.write(chunk, 0, n);
            remaining -= n;
        }
        return out.toByteArray();
    }

    private static boolean isHttpUrl(String url) {
        return url != null && (url.startsWith("https://") || url.startsWith("http://"));
    }

    private static String str(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) {
            return "";
        }
        return obj.get(key).getAsString();
    }

    private static double num(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) {
            return 0.0;
        }
        try {
            return obj.get(key).getAsDouble();
        } catch (Exception e) {
            return 0.0;
        }
    }

    @SuppressWarnings("deprecation")
    private static JsonObject parseJsonObject(String json) {
        return new JsonParser().parse(json).getAsJsonObject();
    }

    private static void openBrowser(String url) {
        try {
            String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
            ProcessBuilder pb;
            if (os.contains("mac")) {
                pb = new ProcessBuilder("open", url);
            } else if (os.contains("win")) {
                pb = new ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", url);
            } else {
                pb = new ProcessBuilder("xdg-open", url);
            }
            pb.start();
        } catch (IOException e) {
            LOGGER.warn("Failed to open browser URL {}", url, e);
        }
    }
}
