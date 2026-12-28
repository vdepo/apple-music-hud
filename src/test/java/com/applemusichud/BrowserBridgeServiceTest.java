package com.applemusichud;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

final class BrowserBridgeServiceTest {
    @Test
    void syncsLibraryNowPlayingAndLongPollsCommands(@TempDir Path tmpDir) throws Exception {
        BrowserBridgeConfig cfg = new BrowserBridgeConfig(tmpDir.resolve("bridge.json"));
        cfg.port = 0;
        cfg.token = "test-bridge-token-123";
        cfg.enabled = true;

        BrowserBridgeService bridge = new BrowserBridgeService(cfg);
        AtomicReference<String> updatedProvider = new AtomicReference<>();
        AtomicReference<BrowserBridgeService.NowPlayingUpdate> nowPlaying = new AtomicReference<>();
        bridge.setLibraryUpdateListener(updatedProvider::set);
        bridge.setNowPlayingListener(nowPlaying::set);
        bridge.start();

        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
        String base = "http://127.0.0.1:" + bridge.getPort();

        try {
            assertTrue(bridge.isRunning());
            assertTrue(bridge.getPort() > 0);
            assertFalse(bridge.isConnected(BrowserBridgeService.PROVIDER_YOUTUBE_MUSIC));

            // Unauthorized request must be rejected with 401
            HttpResponse<String> unauth = client.send(
                HttpRequest.newBuilder(URI.create(base + "/health")).GET().build(),
                HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(401, unauth.statusCode());

            // Authorized health check
            HttpResponse<String> health = client.send(
                HttpRequest.newBuilder(URI.create(base + "/health"))
                    .header("X-Bridge-Token", cfg.token)
                    .GET().build(),
                HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(200, health.statusCode());
            assertTrue(health.body().contains("\"ok\":true"));

            // Sync YouTube Music library + now playing
            String ytPayload = """
                {
                  "provider": "youtube_music",
                  "state": {
                    "hasTrack": true,
                    "playing": true,
                    "trackId": "yt_1",
                    "title": "Midnight City",
                    "artist": "M83",
                    "durationSeconds": 243,
                    "positionSeconds": 15,
                    "volume": 72,
                    "artworkUrl": "https://example.com/art.png"
                  },
                  "playlists": [{"id": "LM", "name": "Liked Music"}],
                  "playlistTracks": {
                    "LM": [{"id": "yt_1", "title": "Midnight City", "artist": "M83", "album": "Hurry Up", "durationSeconds": 243}]
                  },
                  "albums": [{"name": "Hurry Up", "artist": "M83"}],
                  "albumTracks": {
                    "Hurry Up": [{"id": "yt_1", "title": "Midnight City", "artist": "M83", "album": "Hurry Up", "durationSeconds": 243}]
                  },
                  "allTracks": [{"id": "yt_1", "title": "Midnight City", "artist": "M83", "album": "Hurry Up", "durationSeconds": 243}]
                }
                """;
            HttpResponse<String> syncYt = client.send(
                HttpRequest.newBuilder(URI.create(base + "/v1/sync"))
                    .header("X-Bridge-Token", cfg.token)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(ytPayload))
                    .build(),
                HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(200, syncYt.statusCode());
            assertTrue(bridge.isConnected(BrowserBridgeService.PROVIDER_YOUTUBE_MUSIC));
            assertEquals(BrowserBridgeService.PROVIDER_YOUTUBE_MUSIC, updatedProvider.get());

            List<PlaylistItem> pls = bridge.getPlaylists(BrowserBridgeService.PROVIDER_YOUTUBE_MUSIC);
            assertEquals(1, pls.size());
            assertEquals("Liked Music", pls.get(0).name());
            assertEquals(1, bridge.getPlaylistTracks(BrowserBridgeService.PROVIDER_YOUTUBE_MUSIC, "LM").size());
            assertEquals(1, bridge.getAlbums(BrowserBridgeService.PROVIDER_YOUTUBE_MUSIC).size());
            assertEquals(1, bridge.getAlbumTracks(BrowserBridgeService.PROVIDER_YOUTUBE_MUSIC, "Hurry Up").size());
            assertEquals(1, bridge.getAllTracks(BrowserBridgeService.PROVIDER_YOUTUBE_MUSIC).size());

            BrowserBridgeService.NowPlayingUpdate np = nowPlaying.get();
            assertNotNull(np);
            assertEquals("Midnight City", np.trackState().title());
            assertEquals(72, np.volume());

            // Long-poll commands for SoundCloud wakes up immediately when playTrack is enqueued
            CompletableFuture<HttpResponse<String>> pollFuture = client.sendAsync(
                HttpRequest.newBuilder(URI.create(base + "/v1/commands?provider=soundcloud&waitMs=5000"))
                    .header("X-Bridge-Token", cfg.token)
                    .GET().build(),
                HttpResponse.BodyHandlers.ofString()
            );
            Thread.sleep(60);
            bridge.playTrack(BrowserBridgeService.PROVIDER_SOUNDCLOUD, "sc_pl", "sc_tr_42");
            HttpResponse<String> cmdResp = pollFuture.get(3, TimeUnit.SECONDS);
            assertEquals(200, cmdResp.statusCode());
            assertTrue(cmdResp.body().contains("\"type\":\"play_track\""));
            assertTrue(cmdResp.body().contains("\"trackId\":\"sc_tr_42\""));
            assertTrue(bridge.isConnected(BrowserBridgeService.PROVIDER_SOUNDCLOUD));

            // Disconnect SoundCloud
            HttpResponse<String> disc = client.send(
                HttpRequest.newBuilder(URI.create(base + "/v1/disconnect"))
                    .header("X-Bridge-Token", cfg.token)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("{\"provider\":\"soundcloud\"}"))
                    .build(),
                HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(200, disc.statusCode());
            assertFalse(bridge.isConnected(BrowserBridgeService.PROVIDER_SOUNDCLOUD));
        } finally {
            bridge.shutdown();
        }
    }
}
