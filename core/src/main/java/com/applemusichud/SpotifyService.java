package com.applemusichud;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public final class SpotifyService {
    private static final Logger LOGGER = LoggerFactory.getLogger(ModConstants.MOD_ID);
    private static final int CALLBACK_PORT = 28473;
    private static final String REDIRECT_URI = "http://127.0.0.1:" + CALLBACK_PORT + "/callback";
    private static final String SCOPES = String.join(" ",
        "user-read-playback-state",
        "user-modify-playback-state",
        "user-read-currently-playing",
        "playlist-read-private",
        "playlist-read-collaborative",
        "user-library-read"
    );

    private final HttpClient http = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(6))
        .build();
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "apple-music-hud-spotify");
        t.setDaemon(true);
        return t;
    });

    private volatile SpotifyConfig config;
    private volatile boolean loggingIn;
    private volatile String statusHint = "";
    private volatile HttpServer callbackServer;

    private final Map<String, String> albumNameToId = new ConcurrentHashMap<>();
    private final Map<String, String> artKeyToUrl = new ConcurrentHashMap<>();

    private final java.nio.file.Path configDir;
    private final String tokenUrl;
    private final String apiBaseUrl;

    public SpotifyService(java.nio.file.Path configDir) {
        this(configDir, SpotifyConfig.load(configDir), "https://accounts.spotify.com/api/token", "https://api.spotify.com/v1");
    }

    SpotifyService(SpotifyConfig config, String tokenUrl, String apiBaseUrl) {
        this(config.resolvedPath().getParent(), config, tokenUrl, apiBaseUrl);
    }

    private SpotifyService(java.nio.file.Path configDir, SpotifyConfig config, String tokenUrl, String apiBaseUrl) {
        this.configDir = configDir;
        this.config = config;
        this.tokenUrl = tokenUrl;
        this.apiBaseUrl = apiBaseUrl;
    }

    public String getPreferredSource() {
        return config.preferredSource == null ? "" : config.preferredSource;
    }

    public void setPreferredSource(String source) {
        config.preferredSource = source == null ? "" : source;
        config.save();
    }

    public boolean isConnected() {
        return config.hasClientId() && config.hasTokens();
    }

    public boolean isLoggingIn() {
        return loggingIn;
    }

    public String getStatusHint() {
        return statusHint;
    }

    public void startLogin(Runnable onConnected) {
        if (loggingIn) {
            return;
        }
        // Reload config in case user just pasted clientId
        if (configDir != null) {
            config = SpotifyConfig.load(configDir);
        }
        if (!config.hasClientId()) {
            config.save(); // create template file so user can edit it easily
            statusHint = "clientId";
            java.nio.file.Path parent = config.resolvedPath().getParent();
            if (parent != null) {
                openInBrowser(parent.toUri().toString());
            }
            return;
        }

        statusHint = "";
        loggingIn = true;
        executor.execute(() -> runPkceLogin(onConnected));
    }

    private void runPkceLogin(Runnable onConnected) {
        stopCallbackServer();
        try {
            String verifier = randomUrlSafe(64);
            String challenge = sha256Base64Url(verifier);
            String expectedState = randomUrlSafe(24);

            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", CALLBACK_PORT), 0);
            callbackServer = server;
            server.createContext("/callback", exchange -> {
                try {
                    String query = exchange.getRequestURI().getRawQuery();
                    String code = queryParam(query, "code");
                    String state = queryParam(query, "state");
                    String error = queryParam(query, "error");

                    String html;
                    if (error != null || code == null || !expectedState.equals(state)) {
                        html = "<html><body style='font-family:sans-serif;background:#14141a;color:#fff;padding:40px'>"
                            + "<h2>Spotify login cancelled or failed</h2><p>You can close this tab.</p></body></html>";
                        sendHtml(exchange, 400, html);
                        loggingIn = false;
                        stopCallbackServer();
                        return;
                    }

                    boolean ok = exchangeCodeForTokens(code, verifier);
                    if (ok) {
                        html = "<html><body style='font-family:sans-serif;background:#14141a;color:#1db954;padding:40px'>"
                            + "<h2>Spotify connected!</h2><p style='color:#fff'>Return to Minecraft.</p></body></html>";
                        sendHtml(exchange, 200, html);
                        loggingIn = false;
                        stopCallbackServer();
                        if (onConnected != null) {
                            onConnected.run();
                        }
                    } else {
                        html = "<html><body style='font-family:sans-serif;background:#14141a;color:#ff5555;padding:40px'>"
                            + "<h2>Token exchange failed</h2><p style='color:#fff'>Check your Spotify Client ID and Redirect URI.</p></body></html>";
                        sendHtml(exchange, 500, html);
                        loggingIn = false;
                        stopCallbackServer();
                    }
                } catch (Exception e) {
                    LOGGER.warn("Spotify OAuth callback error", e);
                    loggingIn = false;
                    stopCallbackServer();
                }
            });
            server.start();

            String authUrl = "https://accounts.spotify.com/authorize"
                + "?client_id=" + urlEncode(config.clientId.trim())
                + "&response_type=code"
                + "&redirect_uri=" + urlEncode(REDIRECT_URI)
                + "&scope=" + urlEncode(SCOPES)
                + "&code_challenge_method=S256"
                + "&code_challenge=" + urlEncode(challenge)
                + "&state=" + urlEncode(expectedState);
            openInBrowser(authUrl);
        } catch (Exception e) {
            LOGGER.warn("Failed to start Spotify PKCE login", e);
            loggingIn = false;
            stopCallbackServer();
        }
    }

    private boolean exchangeCodeForTokens(String code, String verifier) {
        String body = "grant_type=authorization_code"
            + "&code=" + urlEncode(code)
            + "&redirect_uri=" + urlEncode(REDIRECT_URI)
            + "&client_id=" + urlEncode(config.clientId.trim())
            + "&code_verifier=" + urlEncode(verifier);
        return postTokenForm(body);
    }

    private boolean refreshAccessToken() {
        if (config.refreshToken == null || config.refreshToken.isBlank() || !config.hasClientId()) {
            return false;
        }
        String body = "grant_type=refresh_token"
            + "&refresh_token=" + urlEncode(config.refreshToken)
            + "&client_id=" + urlEncode(config.clientId.trim());
        return postTokenForm(body);
    }

    private boolean postTokenForm(String formBody) {
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(tokenUrl))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(formBody))
                .build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                LOGGER.warn("Spotify token endpoint returned HTTP {}", resp.statusCode());
                return false;
            }
            JsonObject obj = JsonParser.parseString(resp.body()).getAsJsonObject();
            String access = getString(obj, "access_token");
            if (access.isEmpty()) {
                return false;
            }
            config.accessToken = access;
            String refresh = getString(obj, "refresh_token");
            if (!refresh.isEmpty()) {
                config.refreshToken = refresh;
            }
            long expiresIn = obj.has("expires_in") ? obj.get("expires_in").getAsLong() : 3600L;
            config.expiresAtEpochSec = Instant.now().getEpochSecond() + expiresIn;
            config.save();
            return true;
        } catch (Exception e) {
            LOGGER.warn("Spotify token request failed", e);
            return false;
        }
    }

    private String ensureToken() {
        if (!config.hasClientId()) {
            return null;
        }
        long now = Instant.now().getEpochSecond();
        if (config.accessToken != null && !config.accessToken.isBlank() && now + 60 < config.expiresAtEpochSec) {
            return config.accessToken;
        }
        if (refreshAccessToken()) {
            return config.accessToken;
        }
        return null;
    }

    private JsonObject apiGet(String path) {
        String token = ensureToken();
        if (token == null) {
            return null;
        }
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(apiBaseUrl + path))
                .timeout(Duration.ofSeconds(10))
                .header("Authorization", "Bearer " + token)
                .GET()
                .build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() == 401 && refreshAccessToken()) {
                req = HttpRequest.newBuilder(URI.create(apiBaseUrl + path))
                    .timeout(Duration.ofSeconds(10))
                    .header("Authorization", "Bearer " + config.accessToken)
                    .GET()
                    .build();
                resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            }
            if (resp.statusCode() < 200 || resp.statusCode() >= 300 || resp.body().isBlank()) {
                return null;
            }
            return JsonParser.parseString(resp.body()).getAsJsonObject();
        } catch (Exception e) {
            LOGGER.debug("Spotify GET {} failed", path, e);
            return null;
        }
    }

    private void apiAction(String method, String path, String jsonBody) {
        String token = ensureToken();
        if (token == null) {
            return;
        }
        try {
            HttpRequest.BodyPublisher pub = jsonBody == null
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8);
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(apiBaseUrl + path))
                .timeout(Duration.ofSeconds(8))
                .header("Authorization", "Bearer " + token)
                .method(method, pub);
            if (jsonBody != null) {
                b.header("Content-Type", "application/json");
            }
            http.send(b.build(), HttpResponse.BodyHandlers.discarding());
        } catch (Exception e) {
            LOGGER.debug("Spotify {} {} failed", method, path, e);
        }
    }

    public void fetchPlaylists(Consumer<List<PlaylistItem>> onResult) {
        executor.execute(() -> {
            List<PlaylistItem> list = new ArrayList<>();
            JsonObject root = apiGet("/me/playlists?limit=50");
            if (root != null && root.has("items") && root.get("items").isJsonArray()) {
                for (JsonElement el : root.getAsJsonArray("items")) {
                    if (!el.isJsonObject()) continue;
                    JsonObject obj = el.getAsJsonObject();
                    String id = getString(obj, "id");
                    String name = getString(obj, "name");
                    if (!id.isEmpty() && !name.isEmpty()) {
                        list.add(new PlaylistItem(id, name));
                    }
                }
            }
            onResult.accept(Collections.unmodifiableList(list));
        });
    }

    public void fetchPlaylistTracks(String playlistId, Consumer<List<LibraryTrackItem>> onResult) {
        executor.execute(() -> {
            List<LibraryTrackItem> list = new ArrayList<>();
            JsonObject root = apiGet("/playlists/" + urlEncode(playlistId) + "/tracks?limit=100");
            if (root != null && root.has("items") && root.get("items").isJsonArray()) {
                for (JsonElement el : root.getAsJsonArray("items")) {
                    if (!el.isJsonObject()) continue;
                    JsonObject itemObj = el.getAsJsonObject();
                    if (!itemObj.has("track") || !itemObj.get("track").isJsonObject()) continue;
                    LibraryTrackItem item = parseTrackObject(itemObj.getAsJsonObject("track"), null, null);
                    if (item != null) {
                        list.add(item);
                    }
                }
            }
            onResult.accept(Collections.unmodifiableList(list));
        });
    }

    public void fetchAlbums(Consumer<List<AlbumItem>> onResult) {
        executor.execute(() -> {
            List<AlbumItem> list = new ArrayList<>();
            JsonObject root = apiGet("/me/albums?limit=50");
            if (root != null && root.has("items") && root.get("items").isJsonArray()) {
                for (JsonElement el : root.getAsJsonArray("items")) {
                    if (!el.isJsonObject()) continue;
                    JsonObject wrapper = el.getAsJsonObject();
                    if (!wrapper.has("album") || !wrapper.get("album").isJsonObject()) continue;
                    JsonObject alb = wrapper.getAsJsonObject("album");
                    String id = getString(alb, "id");
                    String name = getString(alb, "name");
                    String artist = joinArtists(alb);
                    if (!id.isEmpty() && !name.isEmpty()) {
                        albumNameToId.put(name, id);
                        String img = pickSmallImageUrl(alb);
                        if (!img.isEmpty()) {
                            artKeyToUrl.put("alb:" + name, img);
                        }
                        list.add(new AlbumItem(name, artist));
                    }
                }
            }
            onResult.accept(Collections.unmodifiableList(list));
        });
    }

    public void fetchAlbumTracks(String albumName, Consumer<List<LibraryTrackItem>> onResult) {
        executor.execute(() -> {
            List<LibraryTrackItem> list = new ArrayList<>();
            String albumId = albumNameToId.get(albumName);
            if (albumId != null) {
                JsonObject root = apiGet("/albums/" + urlEncode(albumId) + "/tracks?limit=50");
                if (root != null && root.has("items") && root.get("items").isJsonArray()) {
                    String artUrl = artKeyToUrl.getOrDefault("alb:" + albumName, "");
                    for (JsonElement el : root.getAsJsonArray("items")) {
                        if (!el.isJsonObject()) continue;
                        LibraryTrackItem item = parseTrackObject(el.getAsJsonObject(), albumName, artUrl);
                        if (item != null) {
                            list.add(item);
                        }
                    }
                }
            }
            onResult.accept(Collections.unmodifiableList(list));
        });
    }

    public void fetchAllTracks(Consumer<List<LibraryTrackItem>> onResult) {
        executor.execute(() -> {
            List<LibraryTrackItem> list = new ArrayList<>();
            JsonObject root = apiGet("/me/tracks?limit=50");
            if (root != null && root.has("items") && root.get("items").isJsonArray()) {
                for (JsonElement el : root.getAsJsonArray("items")) {
                    if (!el.isJsonObject()) continue;
                    JsonObject wrapper = el.getAsJsonObject();
                    if (!wrapper.has("track") || !wrapper.get("track").isJsonObject()) continue;
                    LibraryTrackItem item = parseTrackObject(wrapper.getAsJsonObject("track"), null, null);
                    if (item != null) {
                        list.add(item);
                    }
                }
            }
            onResult.accept(Collections.unmodifiableList(list));
        });
    }

    public void fetchArtwork(String artKey, LibraryArtworkSink cache) {
        String url = artKeyToUrl.get(artKey);
        if (url == null || url.isBlank()) {
            cache.markMissing(artKey);
            return;
        }
        executor.execute(() -> {
            try {
                HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(6))
                    .GET()
                    .build();
                HttpResponse<byte[]> resp = http.send(req, HttpResponse.BodyHandlers.ofByteArray());
                if (resp.statusCode() != 200 || resp.body().length == 0) {
                    cache.markMissing(artKey);
                    return;
                }
                byte[] pngBytes = toScaledPng(resp.body(), 40);
                if (pngBytes == null || pngBytes.length == 0) {
                    cache.markMissing(artKey);
                    return;
                }
                cache.submitPending(artKey, pngBytes);
            } catch (Exception e) {
                LOGGER.debug("Failed to load Spotify cover for {}", artKey, e);
                cache.markMissing(artKey);
            }
        });
    }

    public void playPlaylist(String playlistId, boolean shuffle) {
        executor.execute(() -> {
            apiAction("PUT", "/me/player/shuffle?state=" + shuffle, null);
            JsonObject body = new JsonObject();
            body.addProperty("context_uri", "spotify:playlist:" + playlistId);
            apiAction("PUT", "/me/player/play", body.toString());
        });
    }

    public void playTrack(String playlistId, String trackId) {
        executor.execute(() -> {
            JsonObject body = new JsonObject();
            body.addProperty("context_uri", "spotify:playlist:" + playlistId);
            JsonObject offset = new JsonObject();
            offset.addProperty("uri", "spotify:track:" + trackId);
            body.add("offset", offset);
            apiAction("PUT", "/me/player/play", body.toString());
        });
    }

    public void playAlbum(String albumName, boolean shuffle) {
        String albumId = albumNameToId.get(albumName);
        if (albumId == null) {
            return;
        }
        executor.execute(() -> {
            apiAction("PUT", "/me/player/shuffle?state=" + shuffle, null);
            JsonObject body = new JsonObject();
            body.addProperty("context_uri", "spotify:album:" + albumId);
            apiAction("PUT", "/me/player/play", body.toString());
        });
    }

    public void playLibraryTrack(String trackId, String albumName) {
        executor.execute(() -> {
            JsonObject body = new JsonObject();
            String albumId = albumName != null ? albumNameToId.get(albumName) : null;
            if (albumId != null) {
                body.addProperty("context_uri", "spotify:album:" + albumId);
                JsonObject offset = new JsonObject();
                offset.addProperty("uri", "spotify:track:" + trackId);
                body.add("offset", offset);
            } else {
                JsonArray uris = new JsonArray();
                uris.add("spotify:track:" + trackId);
                body.add("uris", uris);
            }
            apiAction("PUT", "/me/player/play", body.toString());
        });
    }

    public void setVolume(int vol) {
        int clamped = Math.max(0, Math.min(100, vol));
        executor.execute(() -> apiAction("PUT", "/me/player/volume?volume_percent=" + clamped, null));
    }

    public void shutdown() {
        stopCallbackServer();
        executor.shutdownNow();
    }

    private void stopCallbackServer() {
        HttpServer s = callbackServer;
        callbackServer = null;
        if (s != null) {
            s.stop(0);
        }
    }

    private LibraryTrackItem parseTrackObject(JsonObject track, String fallbackAlbum, String fallbackArtUrl) {
        String id = getString(track, "id");
        String title = getString(track, "name");
        if (id.isEmpty() || title.isEmpty()) {
            return null;
        }
        String artist = joinArtists(track);
        String album = fallbackAlbum != null ? fallbackAlbum : "";
        String imgUrl = fallbackArtUrl != null ? fallbackArtUrl : "";
        if (track.has("album") && track.get("album").isJsonObject()) {
            JsonObject alb = track.getAsJsonObject("album");
            if (album.isEmpty()) {
                album = getString(alb, "name");
            }
            String albId = getString(alb, "id");
            if (!album.isEmpty() && !albId.isEmpty()) {
                albumNameToId.putIfAbsent(album, albId);
            }
            if (imgUrl.isEmpty()) {
                imgUrl = pickSmallImageUrl(alb);
            }
        }
        double durationSec = track.has("duration_ms") ? track.get("duration_ms").getAsDouble() / 1000.0 : 0.0;
        LibraryTrackItem item = new LibraryTrackItem(id, title, artist, album, durationSec);
        if (!imgUrl.isEmpty()) {
            artKeyToUrl.putIfAbsent(item.artKey(), imgUrl);
        }
        return item;
    }

    private static byte[] toScaledPng(byte[] raw, int size) throws IOException {
        BufferedImage src = ImageIO.read(new ByteArrayInputStream(raw));
        if (src == null) {
            return null;
        }
        BufferedImage dst = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = dst.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(src, 0, 0, size, size, null);
        } finally {
            g.dispose();
        }
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(dst, "png", baos);
        return baos.toByteArray();
    }

    private static String pickSmallImageUrl(JsonObject obj) {
        if (!obj.has("images") || !obj.get("images").isJsonArray()) {
            return "";
        }
        JsonArray arr = obj.getAsJsonArray("images");
        if (arr.isEmpty()) {
            return "";
        }
        // Spotify returns images largest-first; pick the smallest one for fast 20x20 thumbnails
        JsonElement last = arr.get(arr.size() - 1);
        return last.isJsonObject() ? getString(last.getAsJsonObject(), "url") : "";
    }

    private static String joinArtists(JsonObject obj) {
        if (!obj.has("artists") || !obj.get("artists").isJsonArray()) {
            return "";
        }
        List<String> names = new ArrayList<>();
        for (JsonElement el : obj.getAsJsonArray("artists")) {
            if (el.isJsonObject()) {
                String n = getString(el.getAsJsonObject(), "name");
                if (!n.isEmpty()) {
                    names.add(n);
                }
            }
        }
        return String.join(", ", names);
    }

    private static String getString(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) {
            return "";
        }
        return obj.get(key).getAsString().trim();
    }

    private static String randomUrlSafe(int byteLen) {
        byte[] bytes = new byte[byteLen];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String sha256Base64Url(String input) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] digest = md.digest(input.getBytes(StandardCharsets.US_ASCII));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
    }

    private static String urlEncode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static String queryParam(String query, String key) {
        if (query == null || query.isEmpty()) {
            return null;
        }
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && pair.substring(0, eq).equals(key)) {
                return URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
            }
        }
        return null;
    }

    private static void sendHtml(com.sun.net.httpserver.HttpExchange exchange, int code, String html) throws IOException {
        byte[] bytes = html.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
        exchange.sendResponseHeaders(code, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static void openInBrowser(String url) {
        try {
            String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
            if (os.contains("mac")) {
                new ProcessBuilder("open", url).start();
            } else if (os.contains("win")) {
                new ProcessBuilder("cmd", "/c", "start", "", url).start();
            } else {
                new ProcessBuilder("xdg-open", url).start();
            }
        } catch (IOException e) {
            LOGGER.warn("Failed to open URL in browser: {}", url, e);
        }
    }
}
