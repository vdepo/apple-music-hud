package com.applemusichud;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

final class SpotifyServiceTest {
    @Test
    void fetchesLibraryAndRefreshesExpiredToken(@TempDir Path tmpDir) throws Exception {
        AtomicInteger tokenRefreshes = new AtomicInteger();
        AtomicInteger playCalls = new AtomicInteger();

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = server.getAddress().getPort();
        String base = "http://127.0.0.1:" + port;

        server.createContext("/token", ex -> {
            tokenRefreshes.incrementAndGet();
            replyJson(ex, 200, "{\"access_token\":\"fresh_tok\",\"refresh_token\":\"ref_2\",\"expires_in\":3600}");
        });
        server.createContext("/v1/me/playlists", ex -> {
            assertEquals("Bearer fresh_tok", ex.getRequestHeaders().getFirst("Authorization"));
            replyJson(ex, 200, "{\"items\":[{\"id\":\"pl1\",\"name\":\"Chill Mix\"}]}");
        });
        server.createContext("/v1/playlists/pl1/tracks", ex ->
            replyJson(ex, 200, "{\"items\":[{\"track\":{\"id\":\"tr1\",\"name\":\"Nightcall\",\"duration_ms\":258000,"
                + "\"artists\":[{\"name\":\"Kavinsky\"}],\"album\":{\"id\":\"alb1\",\"name\":\"OutRun\",\"images\":[]}}}]}")
        );
        server.createContext("/v1/me/albums", ex ->
            replyJson(ex, 200, "{\"items\":[{\"album\":{\"id\":\"alb1\",\"name\":\"OutRun\",\"artists\":[{\"name\":\"Kavinsky\"}],\"images\":[]}}]}")
        );
        server.createContext("/v1/albums/alb1/tracks", ex ->
            replyJson(ex, 200, "{\"items\":[{\"id\":\"tr1\",\"name\":\"Nightcall\",\"duration_ms\":258000,\"artists\":[{\"name\":\"Kavinsky\"}]}]}")
        );
        server.createContext("/v1/me/tracks", ex ->
            replyJson(ex, 200, "{\"items\":[{\"track\":{\"id\":\"tr2\",\"name\":\"Resonance\",\"duration_ms\":212000,"
                + "\"artists\":[{\"name\":\"Home\"}],\"album\":{\"id\":\"alb2\",\"name\":\"Odyssey\",\"images\":[]}}}]}")
        );
        server.createContext("/v1/me/player/play", ex -> {
            playCalls.incrementAndGet();
            ex.sendResponseHeaders(204, -1);
            ex.close();
        });
        server.createContext("/v1/me/player/shuffle", ex -> {
            ex.sendResponseHeaders(204, -1);
            ex.close();
        });
        server.start();

        SpotifyConfig cfg = new SpotifyConfig(tmpDir.resolve("spotify.json"));
        cfg.clientId = "test_client_id";
        cfg.accessToken = "expired_tok";
        cfg.refreshToken = "ref_1";
        cfg.expiresAtEpochSec = Instant.now().getEpochSecond() - 10;

        SpotifyService svc = new SpotifyService(cfg, base + "/token", base + "/v1");
        try {
            CompletableFuture<List<PlaylistItem>> plFut = new CompletableFuture<>();
            svc.fetchPlaylists(plFut::complete);
            List<PlaylistItem> playlists = plFut.get(5, TimeUnit.SECONDS);
            assertEquals(1, playlists.size());
            assertEquals("Chill Mix", playlists.get(0).name());
            assertEquals(1, tokenRefreshes.get());

            CompletableFuture<List<LibraryTrackItem>> trFut = new CompletableFuture<>();
            svc.fetchPlaylistTracks("pl1", trFut::complete);
            List<LibraryTrackItem> plTracks = trFut.get(5, TimeUnit.SECONDS);
            assertEquals(1, plTracks.size());
            assertEquals("Nightcall", plTracks.get(0).title());
            assertEquals("Kavinsky", plTracks.get(0).artist());

            CompletableFuture<List<AlbumItem>> albFut = new CompletableFuture<>();
            svc.fetchAlbums(albFut::complete);
            List<AlbumItem> albums = albFut.get(5, TimeUnit.SECONDS);
            assertEquals(1, albums.size());
            assertEquals("OutRun", albums.get(0).name());

            CompletableFuture<List<LibraryTrackItem>> albTrFut = new CompletableFuture<>();
            svc.fetchAlbumTracks("OutRun", albTrFut::complete);
            assertEquals(1, albTrFut.get(5, TimeUnit.SECONDS).size());

            CompletableFuture<List<LibraryTrackItem>> allFut = new CompletableFuture<>();
            svc.fetchAllTracks(allFut::complete);
            List<LibraryTrackItem> allTracks = allFut.get(5, TimeUnit.SECONDS);
            assertEquals(1, allTracks.size());
            assertEquals("Resonance", allTracks.get(0).title());

            svc.playPlaylist("pl1", true);
            long deadline = System.currentTimeMillis() + 3000;
            while (playCalls.get() == 0 && System.currentTimeMillis() < deadline) {
                Thread.sleep(20);
            }
            assertEquals(1, playCalls.get());
        } finally {
            svc.shutdown();
            server.stop(0);
        }
    }

    private static void replyJson(com.sun.net.httpserver.HttpExchange ex, int status, String json) throws java.io.IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }
}
