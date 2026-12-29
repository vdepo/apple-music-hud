package com.applemusichud;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

public final class MusicPoller {
    private static final ModLog LOGGER = ModLog.get(ModConstants.MOD_ID);
    private static final String UNIT_SEP = "\u001F";

    private enum Platform {
        MACOS, LINUX, WINDOWS, UNSUPPORTED
    }

    private static final class HelperSpec {
        private final Platform platform;
        private final String resourcePath;
        private final String binFileName;
        private final boolean posixExecutable;
        private final boolean supportsLibrary;
        private final boolean supportsVolume;

        HelperSpec(Platform platform, String resourcePath, String binFileName, boolean posixExecutable, boolean supportsLibrary, boolean supportsVolume) {
            this.platform = platform;
            this.resourcePath = resourcePath;
            this.binFileName = binFileName;
            this.posixExecutable = posixExecutable;
            this.supportsLibrary = supportsLibrary;
            this.supportsVolume = supportsVolume;
        }

        Platform platform() { return platform; }
        String resourcePath() { return resourcePath; }
        String binFileName() { return binFileName; }
        boolean posixExecutable() { return posixExecutable; }
        boolean supportsLibrary() { return supportsLibrary; }
        boolean supportsVolume() { return supportsVolume; }

        static HelperSpec detect() {
            String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
            if (os.contains("mac")) {
                return new HelperSpec(Platform.MACOS, "/native/macos/apple-music-helper", "apple-music-hud-helper", true, true, true);
            }
            if (os.contains("linux")) {
                String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
                String res = (arch.contains("aarch64") || arch.contains("arm64"))
                    ? "/native/linux/media-helper-arm64"
                    : "/native/linux/media-helper-amd64";
                return new HelperSpec(Platform.LINUX, res, "apple-music-hud-helper", true, false, true);
            }
            if (os.contains("win")) {
                return new HelperSpec(Platform.WINDOWS, "/native/windows/media-helper.exe", "apple-music-hud-helper.exe", false, false, false);
            }
            return new HelperSpec(Platform.UNSUPPORTED, null, "apple-music-hud-helper", false, false, false);
        }
    }

    public enum LibrarySource {
        APPLE_MUSIC("apple_music", null),
        SPOTIFY("spotify", null),
        YOUTUBE_MUSIC("youtube_music", BrowserBridgeService.PROVIDER_YOUTUBE_MUSIC),
        SOUNDCLOUD("soundcloud", BrowserBridgeService.PROVIDER_SOUNDCLOUD);

        private final String prefKey;
        private final String bridgeProvider;

        LibrarySource(String prefKey, String bridgeProvider) {
            this.prefKey = prefKey;
            this.bridgeProvider = bridgeProvider;
        }

        public String prefKey() {
            return prefKey;
        }

        public String bridgeProvider() {
            return bridgeProvider;
        }

        public boolean isBridge() {
            return bridgeProvider != null;
        }
    }

    private final ArtworkSink artworkManager;
    private final LibraryArtworkSink libraryArtworkCache;
    private final SpotifyService spotifyService;
    private final BrowserBridgeService browserBridge;
    private final AtomicReference<TrackState> state = new AtomicReference<>(TrackState.EMPTY);
    private final AtomicBoolean stopping = new AtomicBoolean(false);
    private final AtomicBoolean windowActive = new AtomicBoolean(true);

    private volatile LibrarySource librarySource;
    private volatile String lastBridgeArtTrackKey = "";
    private volatile boolean musicClosed;
    private volatile boolean launchingMusic;
    private volatile int volume = 50;
    private volatile int lastSentVolume = -1;
    private volatile long lastVolumeWriteMs;
    private volatile long lastSeekWriteMs;
    private volatile boolean loadingPlaylists;
    private volatile List<PlaylistItem> playlists = Collections.emptyList();
    private volatile String loadingTracksPlaylistId;
    private final Map<String, List<LibraryTrackItem>> tracksCache = new ConcurrentHashMap<>();

    private volatile boolean loadingAlbums;
    private volatile List<AlbumItem> albums = Collections.emptyList();
    private volatile String loadingAlbumTracksName;
    private final Map<String, List<LibraryTrackItem>> albumTracksCache = new ConcurrentHashMap<>();
    private volatile boolean loadingAllTracks;
    private volatile List<LibraryTrackItem> allTracks = Collections.emptyList();

    private List<PlaylistItem> pendingPlaylists;
    private String pendingTracksPlaylistId;
    private List<LibraryTrackItem> pendingTracks;

    private List<AlbumItem> pendingAlbums;
    private String pendingAlbumTracksName;
    private List<LibraryTrackItem> pendingAlbumTracks;
    private List<LibraryTrackItem> pendingAllTracks;
    private final Path helperBinPath;
    private final Path artPngPath;
    private final HelperSpec helperSpec;

    private volatile Process helperProcess;
    private volatile BufferedWriter helperStdin;
    private Thread readerThread;

    public MusicPoller(Path configDir, ArtworkSink artworkManager, LibraryArtworkSink libraryArtworkCache) {
        this.artworkManager = artworkManager;
        this.libraryArtworkCache = libraryArtworkCache;
        this.helperSpec = HelperSpec.detect();
        this.spotifyService = new SpotifyService(configDir);
        this.browserBridge = new BrowserBridgeService(configDir);
        this.browserBridge.setLibraryUpdateListener(this::onBridgeLibraryUpdated);
        this.browserBridge.setNowPlayingListener(this::onBridgeNowPlaying);
        this.librarySource = resolveInitialSource(spotifyService.getPreferredSource());
        Path tmp = java.nio.file.Paths.get(System.getProperty("java.io.tmpdir"));
        this.helperBinPath = tmp.resolve(helperSpec.binFileName());
        this.artPngPath = tmp.resolve("apple-music-hud-art.png");
    }

    private LibrarySource resolveInitialSource(String preferred) {
        if ("youtube_music".equalsIgnoreCase(preferred)) {
            return LibrarySource.YOUTUBE_MUSIC;
        }
        if ("soundcloud".equalsIgnoreCase(preferred)) {
            return LibrarySource.SOUNDCLOUD;
        }
        if ("spotify".equalsIgnoreCase(preferred)) {
            return LibrarySource.SPOTIFY;
        }
        return helperSpec.supportsLibrary() ? LibrarySource.APPLE_MUSIC : LibrarySource.SPOTIFY;
    }

    private List<LibrarySource> availableLibrarySources() {
        if (helperSpec.supportsLibrary()) {
            return Collections.unmodifiableList(java.util.Arrays.asList(
                LibrarySource.APPLE_MUSIC,
                LibrarySource.SPOTIFY,
                LibrarySource.YOUTUBE_MUSIC,
                LibrarySource.SOUNDCLOUD
            ));
        }
        return Collections.unmodifiableList(java.util.Arrays.asList(
            LibrarySource.SPOTIFY,
            LibrarySource.YOUTUBE_MUSIC,
            LibrarySource.SOUNDCLOUD
        ));
    }

    public boolean supportsLibrary() {
        return true;
    }

    public boolean supportsVolume() {
        return helperSpec.supportsVolume()
            || (librarySource == LibrarySource.SPOTIFY && spotifyService.isConnected())
            || (librarySource.isBridge() && browserBridge.isConnected(librarySource.bridgeProvider()));
    }

    public LibrarySource getLibrarySource() {
        return librarySource;
    }

    public LibrarySource getNextLibrarySource() {
        List<LibrarySource> sources = availableLibrarySources();
        int idx = sources.indexOf(librarySource);
        return sources.get((idx + 1) % sources.size());
    }

    public boolean isSpotifySource() {
        return librarySource == LibrarySource.SPOTIFY;
    }

    public boolean canSwitchLibrarySource() {
        return availableLibrarySources().size() > 1;
    }

    public String getSpotifyStatusHint() {
        return spotifyService.getStatusHint();
    }

    public int getBridgePort() {
        return browserBridge.getPort();
    }

    public void toggleLibrarySource() {
        if (!canSwitchLibrarySource()) {
            return;
        }
        librarySource = getNextLibrarySource();
        spotifyService.setPreferredSource(librarySource.prefKey());
        clearLibraryState();
    }

    private void clearLibraryState() {
        playlists = Collections.emptyList();
        albums = Collections.emptyList();
        allTracks = Collections.emptyList();
        tracksCache.clear();
        albumTracksCache.clear();
        loadingPlaylists = false;
        loadingAlbums = false;
        loadingAllTracks = false;
        loadingTracksPlaylistId = null;
        loadingAlbumTracksName = null;
    }

    public void start() {
        browserBridge.start();
        String resource = helperSpec.resourcePath();
        if (resource == null || MusicPoller.class.getResource(resource) == null) {
            LOGGER.info("Apple Music HUD: no bundled helper for platform {}, helper disabled.", helperSpec.platform());
            return;
        }
        readerThread = new Thread(this::runHelperLoop, "apple-music-hud-events");
        readerThread.setDaemon(true);
        readerThread.start();
    }

    public TrackState getState() {
        return state.get();
    }

    public void setWindowActive(boolean active) {
        boolean prev = windowActive.getAndSet(active);
        if (!prev && active) {
            sendHelperCommand("sync");
        }
    }

    public void playPause() {
        if (librarySource.isBridge() && browserBridge.isConnected(librarySource.bridgeProvider())) {
            browserBridge.playPause(librarySource.bridgeProvider());
            return;
        }
        sendHelperCommand("playpause");
    }

    public void nextTrack() {
        if (librarySource.isBridge() && browserBridge.isConnected(librarySource.bridgeProvider())) {
            browserBridge.nextTrack(librarySource.bridgeProvider());
            return;
        }
        sendHelperCommand("next");
    }

    public void previousTrack() {
        if (librarySource.isBridge() && browserBridge.isConnected(librarySource.bridgeProvider())) {
            browserBridge.previousTrack(librarySource.bridgeProvider());
            return;
        }
        sendHelperCommand("prev");
    }

    public boolean isMusicClosed() {
        if (librarySource == LibrarySource.SPOTIFY) {
            return !spotifyService.isConnected();
        }
        if (librarySource.isBridge()) {
            return !browserBridge.isConnected(librarySource.bridgeProvider());
        }
        return musicClosed;
    }

    public boolean isLaunchingMusic() {
        if (librarySource == LibrarySource.SPOTIFY) {
            return spotifyService.isLoggingIn();
        }
        if (librarySource.isBridge()) {
            return false;
        }
        return launchingMusic;
    }

    public boolean isLoadingPlaylists() {
        return loadingPlaylists;
    }

    public List<PlaylistItem> getPlaylists() {
        return playlists;
    }

    public boolean isLoadingTracks(String playlistId) {
        return playlistId != null && playlistId.equals(loadingTracksPlaylistId);
    }

    public List<LibraryTrackItem> getCachedTracks(String playlistId) {
        if (playlistId == null) {
            return null;
        }
        return tracksCache.get(playlistId);
    }

    public void requestPlaylists(boolean force) {
        if (!force && !playlists.isEmpty() && !isMusicClosed()) {
            return;
        }
        if (force) {
            tracksCache.clear();
        }
        if (librarySource == LibrarySource.SPOTIFY) {
            if (!spotifyService.isConnected()) return;
            loadingPlaylists = true;
            spotifyService.fetchPlaylists(list -> {
                if (librarySource == LibrarySource.SPOTIFY) {
                    playlists = list;
                    loadingPlaylists = false;
                }
            });
            return;
        }
        if (librarySource.isBridge()) {
            String provider = librarySource.bridgeProvider();
            if (!browserBridge.isConnected(provider)) return;
            List<PlaylistItem> cached = browserBridge.getPlaylists(provider);
            if (!force && !cached.isEmpty()) {
                playlists = cached;
                loadingPlaylists = false;
                return;
            }
            playlists = cached;
            loadingPlaylists = cached.isEmpty();
            browserBridge.requestPlaylists(provider);
            return;
        }
        loadingPlaylists = true;
        sendHelperCommand("playlists");
    }

    public void requestTracks(String playlistId, boolean force) {
        if (playlistId == null || playlistId.isEmpty()) {
            return;
        }
        if (!force && tracksCache.containsKey(playlistId)) {
            return;
        }
        if (librarySource == LibrarySource.SPOTIFY) {
            if (!spotifyService.isConnected()) return;
            loadingTracksPlaylistId = playlistId;
            spotifyService.fetchPlaylistTracks(playlistId, list -> {
                if (librarySource == LibrarySource.SPOTIFY) {
                    tracksCache.put(playlistId, list);
                    if (playlistId.equals(loadingTracksPlaylistId)) {
                        loadingTracksPlaylistId = null;
                    }
                }
            });
            return;
        }
        if (librarySource.isBridge()) {
            String provider = librarySource.bridgeProvider();
            if (!browserBridge.isConnected(provider)) return;
            List<LibraryTrackItem> cached = browserBridge.getPlaylistTracks(provider, playlistId);
            if (!force && cached != null) {
                tracksCache.put(playlistId, cached);
                loadingTracksPlaylistId = null;
                return;
            }
            loadingTracksPlaylistId = playlistId;
            browserBridge.requestPlaylistTracks(provider, playlistId);
            return;
        }
        loadingTracksPlaylistId = playlistId;
        sendHelperCommand("tracks" + UNIT_SEP + playlistId);
    }

    public void launchMusic() {
        if (librarySource == LibrarySource.SPOTIFY) {
            spotifyService.startLogin(() -> requestPlaylists(true));
            return;
        }
        if (librarySource.isBridge()) {
            browserBridge.openProviderInBrowser(librarySource.bridgeProvider());
            return;
        }
        launchingMusic = true;
        loadingPlaylists = true;
        sendHelperCommand("launch");
    }

    public void playPlaylist(String playlistId, boolean shuffle) {
        if (playlistId == null || playlistId.isEmpty()) {
            return;
        }
        if (librarySource == LibrarySource.SPOTIFY) {
            spotifyService.playPlaylist(playlistId, shuffle);
            return;
        }
        if (librarySource.isBridge()) {
            browserBridge.playPlaylist(librarySource.bridgeProvider(), playlistId, shuffle);
            return;
        }
        sendHelperCommand((shuffle ? "play_playlist_shuffle" : "play_playlist") + UNIT_SEP + playlistId);
    }

    public void playTrack(String playlistId, String trackId) {
        if (playlistId == null || playlistId.isEmpty() || trackId == null || trackId.isEmpty()) {
            return;
        }
        if (librarySource == LibrarySource.SPOTIFY) {
            spotifyService.playTrack(playlistId, trackId);
            return;
        }
        if (librarySource.isBridge()) {
            browserBridge.playTrack(librarySource.bridgeProvider(), playlistId, trackId);
            return;
        }
        sendHelperCommand("play_track" + UNIT_SEP + playlistId + UNIT_SEP + trackId);
    }

    public boolean isLoadingAlbums() {
        return loadingAlbums;
    }

    public List<AlbumItem> getAlbums() {
        return albums;
    }

    public boolean isLoadingAlbumTracks(String albumName) {
        return albumName != null && albumName.equals(loadingAlbumTracksName);
    }

    public List<LibraryTrackItem> getCachedAlbumTracks(String albumName) {
        if (albumName == null) {
            return null;
        }
        return albumTracksCache.get(albumName);
    }

    public void requestAlbums(boolean force) {
        if (!force && !albums.isEmpty() && !isMusicClosed()) {
            return;
        }
        if (force) {
            albumTracksCache.clear();
        }
        if (librarySource == LibrarySource.SPOTIFY) {
            if (!spotifyService.isConnected()) return;
            loadingAlbums = true;
            spotifyService.fetchAlbums(list -> {
                if (librarySource == LibrarySource.SPOTIFY) {
                    albums = list;
                    loadingAlbums = false;
                }
            });
            return;
        }
        if (librarySource.isBridge()) {
            String provider = librarySource.bridgeProvider();
            if (!browserBridge.isConnected(provider)) return;
            List<AlbumItem> cached = browserBridge.getAlbums(provider);
            if (!force && !cached.isEmpty()) {
                albums = cached;
                loadingAlbums = false;
                return;
            }
            albums = cached;
            loadingAlbums = cached.isEmpty();
            browserBridge.requestAlbums(provider);
            return;
        }
        loadingAlbums = true;
        sendHelperCommand("albums");
    }

    public void requestAlbumTracks(String albumName, boolean force) {
        if (albumName == null || albumName.isEmpty()) {
            return;
        }
        if (!force && albumTracksCache.containsKey(albumName)) {
            return;
        }
        if (librarySource == LibrarySource.SPOTIFY) {
            if (!spotifyService.isConnected()) return;
            loadingAlbumTracksName = albumName;
            spotifyService.fetchAlbumTracks(albumName, list -> {
                if (librarySource == LibrarySource.SPOTIFY) {
                    albumTracksCache.put(albumName, list);
                    if (albumName.equals(loadingAlbumTracksName)) {
                        loadingAlbumTracksName = null;
                    }
                }
            });
            return;
        }
        if (librarySource.isBridge()) {
            String provider = librarySource.bridgeProvider();
            if (!browserBridge.isConnected(provider)) return;
            List<LibraryTrackItem> cached = browserBridge.getAlbumTracks(provider, albumName);
            if (!force && cached != null) {
                albumTracksCache.put(albumName, cached);
                loadingAlbumTracksName = null;
                return;
            }
            loadingAlbumTracksName = albumName;
            browserBridge.requestAlbumTracks(provider, albumName);
            return;
        }
        loadingAlbumTracksName = albumName;
        sendHelperCommand("album_tracks" + UNIT_SEP + albumName);
    }

    public boolean isLoadingAllTracks() {
        return loadingAllTracks;
    }

    public List<LibraryTrackItem> getAllTracks() {
        return allTracks;
    }

    public void requestAllTracks(boolean force) {
        if (!force && !allTracks.isEmpty() && !isMusicClosed()) {
            return;
        }
        if (librarySource == LibrarySource.SPOTIFY) {
            if (!spotifyService.isConnected()) return;
            loadingAllTracks = true;
            spotifyService.fetchAllTracks(list -> {
                if (librarySource == LibrarySource.SPOTIFY) {
                    allTracks = list;
                    loadingAllTracks = false;
                }
            });
            return;
        }
        if (librarySource.isBridge()) {
            String provider = librarySource.bridgeProvider();
            if (!browserBridge.isConnected(provider)) return;
            List<LibraryTrackItem> cached = browserBridge.getAllTracks(provider);
            if (!force && !cached.isEmpty()) {
                allTracks = cached;
                loadingAllTracks = false;
                return;
            }
            allTracks = cached;
            loadingAllTracks = cached.isEmpty();
            browserBridge.requestAllTracks(provider);
            return;
        }
        loadingAllTracks = true;
        sendHelperCommand("all_tracks");
    }

    public void playAlbum(String albumName, boolean shuffle) {
        if (albumName == null || albumName.isEmpty()) {
            return;
        }
        if (librarySource == LibrarySource.SPOTIFY) {
            spotifyService.playAlbum(albumName, shuffle);
            return;
        }
        if (librarySource.isBridge()) {
            browserBridge.playAlbum(librarySource.bridgeProvider(), albumName, shuffle);
            return;
        }
        sendHelperCommand((shuffle ? "play_album_shuffle" : "play_album") + UNIT_SEP + albumName);
    }

    public void playLibraryTrack(String trackId, String albumName) {
        if (trackId == null || trackId.isEmpty()) {
            return;
        }
        if (librarySource == LibrarySource.SPOTIFY) {
            spotifyService.playLibraryTrack(trackId, albumName);
            return;
        }
        if (librarySource.isBridge()) {
            browserBridge.playLibraryTrack(librarySource.bridgeProvider(), trackId, albumName);
            return;
        }
        String alb = albumName == null ? "" : albumName;
        sendHelperCommand("play_lib_track" + UNIT_SEP + trackId + UNIT_SEP + alb);
    }

    public void requestTrackArtwork(String playlistId, String trackId, String artKey) {
        if (trackId == null || trackId.isEmpty() || artKey == null || artKey.isEmpty()) {
            return;
        }
        libraryArtworkCache.markRequested(artKey);
        if (librarySource == LibrarySource.SPOTIFY) {
            spotifyService.fetchArtwork(artKey, libraryArtworkCache);
            return;
        }
        if (librarySource.isBridge()) {
            browserBridge.fetchArtwork(librarySource.bridgeProvider(), artKey, libraryArtworkCache);
            return;
        }
        String pid = playlistId == null ? "" : playlistId;
        sendHelperCommand("track_art" + UNIT_SEP + pid + UNIT_SEP + trackId + UNIT_SEP + artKey);
    }

    public int getVolume() {
        return volume;
    }

    public void requestVolume() {
        sendHelperCommand("get_volume");
    }

    public void setVolume(int vol, boolean force) {
        int clamped = Math.max(0, Math.min(100, vol));
        volume = clamped;
        long now = System.currentTimeMillis();
        if (force || (clamped != lastSentVolume && now - lastVolumeWriteMs >= 40L)) {
            if (clamped != lastSentVolume || force) {
                lastSentVolume = clamped;
                lastVolumeWriteMs = now;
                if (librarySource.isBridge() && browserBridge.isConnected(librarySource.bridgeProvider())) {
                    browserBridge.setVolume(librarySource.bridgeProvider(), clamped);
                } else if (librarySource == LibrarySource.SPOTIFY && spotifyService.isConnected() && !helperSpec.supportsVolume()) {
                    spotifyService.setVolume(clamped);
                } else {
                    sendHelperCommand("set_volume" + UNIT_SEP + clamped);
                }
            }
        }
    }

    public void seekTo(double seconds) {
        TrackState cur = state.get();
        if (!cur.hasTrack() || cur.durationSeconds() <= 0.0 || Double.isNaN(seconds) || Double.isInfinite(seconds)) {
            return;
        }
        double clamped = Math.max(0.0, Math.min(cur.durationSeconds(), seconds));
        lastSeekWriteMs = System.currentTimeMillis();
        state.updateAndGet(prev -> (prev.hasTrack() && cur.trackId().equals(prev.trackId())) ? prev.withPosition(clamped) : prev);
        sendHelperCommand("seek" + UNIT_SEP + String.format(Locale.ROOT, "%.3f", clamped));
    }

    private void sendHelperCommand(String cmd) {
        BufferedWriter writer = helperStdin;
        if (writer == null) {
            return;
        }
        synchronized (writer) {
            try {
                writer.write(cmd);
                writer.newLine();
                writer.flush();
            } catch (IOException e) {
                LOGGER.debug("Failed to send command to Apple Music helper: {}", cmd, e);
            }
        }
    }

    private void runHelperLoop() {
        int restarts = 0;
        while (!stopping.get() && restarts < 3) {
            try {
                extractHelper();
                ProcessBuilder pb = new ProcessBuilder(
                    helperBinPath.toAbsolutePath().toString(),
                    artPngPath.toAbsolutePath().toString()
                );
                pb.redirectError(ProcessBuilder.Redirect.to(new java.io.File(helperSpec.platform() == Platform.WINDOWS ? "NUL" : "/dev/null")));
                Process proc = pb.start();
                helperProcess = proc;
                helperStdin = new BufferedWriter(new OutputStreamWriter(proc.getOutputStream(), StandardCharsets.UTF_8));

                try (BufferedReader reader = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while (!stopping.get() && (line = reader.readLine()) != null) {
                        handleEventLine(line);
                    }
                }
                int code = proc.waitFor();
                if (!stopping.get()) {
                    restarts++;
                    LOGGER.warn("Apple Music HUD helper exited with code {}, restarting ({}/3)", code, restarts);
                    Thread.sleep(500L);
                }
            } catch (Exception e) {
                if (!stopping.get()) {
                    restarts++;
                    LOGGER.warn("Apple Music HUD helper failed ({}/3)", restarts, e);
                }
            }
        }
    }

    private void extractHelper() throws IOException {
        String resource = helperSpec.resourcePath();
        try (InputStream in = resource == null ? null : MusicPoller.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IOException("Missing native helper resource: " + resource);
            }
            Files.copy(in, helperBinPath, StandardCopyOption.REPLACE_EXISTING);
            if (helperSpec.posixExecutable()) {
                Files.setPosixFilePermissions(helperBinPath, PosixFilePermissions.fromString("rwxr-xr-x"));
            }
        }
    }

    private void handleEventLine(String line) {
        if (line.isEmpty() || "stopped".equals(line)) {
            if (state.get().hasTrack()) {
                state.set(TrackState.EMPTY);
            }
            return;
        }

        String[] parts = line.split(UNIT_SEP, -1);
        String kind = parts[0];

        if ("playing".equals(kind) || "paused".equals(kind)) {
            if (parts.length < 6) {
                return;
            }
            String trackKey = parts[1];
            String title = parts[2];
            String artist = parts[3];
            double duration = parseDouble(parts[4]);
            double position = parseDouble(parts[5]);
            if (title.isEmpty()) {
                state.set(TrackState.EMPTY);
                return;
            }
            boolean isPlaying = "playing".equals(kind);
            TrackState prev = state.get();
            boolean sameTrack = prev.hasTrack() && trackKey.equals(prev.trackId());
            if (duration <= 0.0 && sameTrack) {
                duration = prev.durationSeconds();
            }
            if (position < 0.0) {
                position = sameTrack ? prev.currentPositionSeconds() : 0.0;
            } else if (sameTrack && System.currentTimeMillis() - lastSeekWriteMs < 350L
                && Math.abs(position - prev.currentPositionSeconds()) > 1.5) {
                position = prev.currentPositionSeconds();
            }
            state.set(new TrackState(true, isPlaying, trackKey, title, artist, duration, position, System.nanoTime()));
        } else if ("pos".equals(kind) && parts.length >= 3) {
            String trackKey = parts[1];
            double position = parseDouble(parts[2]);
            state.updateAndGet(prev -> {
                if (!prev.hasTrack() || !trackKey.equals(prev.trackId())) {
                    return prev;
                }
                if (System.currentTimeMillis() - lastSeekWriteMs < 350L
                    && Math.abs(position - prev.currentPositionSeconds()) > 1.5) {
                    return prev;
                }
                return prev.withPosition(position);
            });
        } else if ("art".equals(kind) && parts.length >= 2) {
            loadArtwork(parts[1]);
        } else if ("noart".equals(kind) && parts.length >= 2) {
            artworkManager.clearArtwork(parts[1]);
        } else if ("pl_closed".equals(kind)) {
            musicClosed = true;
            launchingMusic = false;
            loadingPlaylists = false;
            loadingAlbums = false;
            loadingTracksPlaylistId = null;
            loadingAlbumTracksName = null;
            loadingAllTracks = false;
            playlists = Collections.emptyList();
            albums = Collections.emptyList();
            allTracks = Collections.emptyList();
            tracksCache.clear();
            albumTracksCache.clear();
        } else if ("pl_begin".equals(kind)) {
            musicClosed = false;
            launchingMusic = false;
            pendingPlaylists = new ArrayList<>();
        } else if ("pl".equals(kind) && parts.length >= 3) {
            if (pendingPlaylists != null) {
                pendingPlaylists.add(new PlaylistItem(parts[1], parts[2]));
            }
        } else if ("pl_end".equals(kind)) {
            if (pendingPlaylists != null) {
                playlists = Collections.unmodifiableList(pendingPlaylists);
                pendingPlaylists = null;
            }
            loadingPlaylists = false;
        } else if ("tr_begin".equals(kind) && parts.length >= 2) {
            pendingTracksPlaylistId = parts[1];
            pendingTracks = new ArrayList<>();
        } else if ("tr".equals(kind) && parts.length >= 7) {
            if (pendingTracks != null && parts[1].equals(pendingTracksPlaylistId)) {
                pendingTracks.add(new LibraryTrackItem(parts[2], parts[3], parts[4], parts[5], parseDouble(parts[6])));
            }
        } else if ("tr_end".equals(kind) && parts.length >= 2) {
            if (pendingTracks != null && parts[1].equals(pendingTracksPlaylistId)) {
                tracksCache.put(parts[1], Collections.unmodifiableList(pendingTracks));
            }
            if (parts[1].equals(loadingTracksPlaylistId)) {
                loadingTracksPlaylistId = null;
            }
            pendingTracksPlaylistId = null;
            pendingTracks = null;
        } else if ("alb_begin".equals(kind)) {
            musicClosed = false;
            launchingMusic = false;
            pendingAlbums = new ArrayList<>();
        } else if ("alb".equals(kind) && parts.length >= 3) {
            if (pendingAlbums != null) {
                pendingAlbums.add(new AlbumItem(parts[1], parts[2]));
            }
        } else if ("alb_end".equals(kind)) {
            if (pendingAlbums != null) {
                albums = Collections.unmodifiableList(pendingAlbums);
                pendingAlbums = null;
            }
            loadingAlbums = false;
        } else if ("atr_begin".equals(kind) && parts.length >= 2) {
            pendingAlbumTracksName = parts[1];
            pendingAlbumTracks = new ArrayList<>();
        } else if ("atr".equals(kind) && parts.length >= 7) {
            if (pendingAlbumTracks != null && parts[1].equals(pendingAlbumTracksName)) {
                pendingAlbumTracks.add(new LibraryTrackItem(parts[2], parts[3], parts[4], parts[5], parseDouble(parts[6])));
            }
        } else if ("atr_end".equals(kind) && parts.length >= 2) {
            if (pendingAlbumTracks != null && parts[1].equals(pendingAlbumTracksName)) {
                albumTracksCache.put(parts[1], Collections.unmodifiableList(pendingAlbumTracks));
            }
            if (parts[1].equals(loadingAlbumTracksName)) {
                loadingAlbumTracksName = null;
            }
            pendingAlbumTracksName = null;
            pendingAlbumTracks = null;
        } else if ("alltr_begin".equals(kind)) {
            musicClosed = false;
            launchingMusic = false;
            pendingAllTracks = new ArrayList<>();
        } else if ("alltr".equals(kind) && parts.length >= 6) {
            if (pendingAllTracks != null) {
                pendingAllTracks.add(new LibraryTrackItem(parts[1], parts[2], parts[3], parts[4], parseDouble(parts[5])));
            }
        } else if ("alltr_end".equals(kind)) {
            if (pendingAllTracks != null) {
                allTracks = Collections.unmodifiableList(pendingAllTracks);
                pendingAllTracks = null;
            }
            loadingAllTracks = false;
        } else if ("libart".equals(kind) && parts.length >= 3) {
            loadLibraryArtwork(parts[1], parts[2]);
        } else if ("nolibart".equals(kind) && parts.length >= 2) {
            libraryArtworkCache.markMissing(parts[1]);
        } else if ("vol".equals(kind) && parts.length >= 2) {
            if (System.currentTimeMillis() - lastVolumeWriteMs > 350L) {
                try {
                    int parsed = Integer.parseInt(parts[1].trim());
                    if (parsed >= 0 && parsed <= 100) {
                        volume = parsed;
                        lastSentVolume = parsed;
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        }
    }

    private void loadLibraryArtwork(String artKey, String base64Png) {
        try {
            byte[] pngBytes = Base64.getDecoder().decode(base64Png);
            if (pngBytes.length == 0) {
                libraryArtworkCache.markMissing(artKey);
                return;
            }
            libraryArtworkCache.submitPending(artKey, pngBytes);
        } catch (Exception e) {
            LOGGER.debug("Failed to decode library track artwork", e);
            libraryArtworkCache.markMissing(artKey);
        }
    }

    private void loadArtwork(String trackKey) {
        try {
            if (!Files.exists(artPngPath)) {
                artworkManager.clearArtwork(trackKey);
                return;
            }
            byte[] pngBytes = Files.readAllBytes(artPngPath);
            if (pngBytes.length == 0) {
                artworkManager.clearArtwork(trackKey);
                return;
            }
            artworkManager.submitPendingArtwork(trackKey, pngBytes);
        } catch (IOException e) {
            LOGGER.debug("Failed to read Apple Music artwork PNG", e);
            artworkManager.clearArtwork(trackKey);
        }
    }

    private static double parseDouble(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return 0.0;
        }
        try {
            return Double.parseDouble(raw.trim().replace(',', '.'));
        } catch (NumberFormatException e) {
            return 0.0;
        }
    }

    private void onBridgeLibraryUpdated(String provider) {
        if (!provider.equals(librarySource.bridgeProvider())) {
            return;
        }
        List<PlaylistItem> pls = browserBridge.getPlaylists(provider);
        if (!pls.isEmpty() || loadingPlaylists) {
            playlists = pls;
            loadingPlaylists = false;
        }
        String pendingPl = loadingTracksPlaylistId;
        if (pendingPl != null) {
            List<LibraryTrackItem> tr = browserBridge.getPlaylistTracks(provider, pendingPl);
            if (tr != null) {
                tracksCache.put(pendingPl, tr);
                loadingTracksPlaylistId = null;
            }
        }
        List<AlbumItem> albs = browserBridge.getAlbums(provider);
        if (!albs.isEmpty() || loadingAlbums) {
            albums = albs;
            loadingAlbums = false;
        }
        String pendingAlb = loadingAlbumTracksName;
        if (pendingAlb != null) {
            List<LibraryTrackItem> albTr = browserBridge.getAlbumTracks(provider, pendingAlb);
            if (albTr != null) {
                albumTracksCache.put(pendingAlb, albTr);
                loadingAlbumTracksName = null;
            }
        }
        List<LibraryTrackItem> all = browserBridge.getAllTracks(provider);
        if (!all.isEmpty() || loadingAllTracks) {
            allTracks = all;
            loadingAllTracks = false;
        }
    }

    private void onBridgeNowPlaying(BrowserBridgeService.NowPlayingUpdate update) {
        boolean activeProvider = update.provider().equals(librarySource.bridgeProvider());
        TrackState current = state.get();
        if (!activeProvider && current.hasTrack() && current.playing()) {
            return;
        }
        TrackState next = update.trackState();
        state.set(next);
        if (update.volume() >= 0 && update.volume() <= 100 && System.currentTimeMillis() - lastVolumeWriteMs > 350L) {
            volume = update.volume();
            lastSentVolume = update.volume();
        }
        if (next.hasTrack()) {
            String key = update.provider() + ":" + next.trackId() + ":" + next.title() + ":" + next.artist();
            if (!key.equals(lastBridgeArtTrackKey)) {
                lastBridgeArtTrackKey = key;
                if (update.artworkUrl() != null && !update.artworkUrl().isEmpty()) {
                    browserBridge.fetchNowPlayingArtwork(update.artworkUrl(), key, artworkManager);
                } else {
                    artworkManager.clearArtwork(key);
                }
            }
        } else {
            lastBridgeArtTrackKey = "";
            artworkManager.clearArtwork("");
        }
    }

    public void shutdown() {
        stopping.set(true);
        browserBridge.shutdown();
        spotifyService.shutdown();
        BufferedWriter writer = helperStdin;
        helperStdin = null;
        if (writer != null) {
            try {
                writer.close();
            } catch (IOException ignored) {
            }
        }
        Process proc = helperProcess;
        helperProcess = null;
        if (proc != null && proc.isAlive()) {
            proc.destroy();
        }
        try {
            Files.deleteIfExists(artPngPath);
            Files.deleteIfExists(helperBinPath);
        } catch (IOException ignored) {
        }
    }
}
