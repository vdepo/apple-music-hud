package com.applemusichud;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public final class SpotifyConfig {
    private static final Logger LOGGER = LoggerFactory.getLogger(ModConstants.MOD_ID);
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final String FILE_NAME = "applemusichud-spotify.json";

    public String clientId = "";
    public String accessToken = "";
    public String refreshToken = "";
    public long expiresAtEpochSec = 0L;
    public String preferredSource = "";

    private final transient Path customPath;

    public SpotifyConfig() {
        this(null);
    }

    SpotifyConfig(Path customPath) {
        this.customPath = customPath;
    }

    public static Path configPath(Path configDir) {
        return configDir.resolve(FILE_NAME);
    }

    public Path resolvedPath() {
        return customPath != null ? customPath : Path.of(FILE_NAME);
    }

    public static SpotifyConfig load(Path configDir) {
        Path path = configPath(configDir);
        if (!Files.exists(path)) {
            return new SpotifyConfig(path);
        }
        try {
            String raw = Files.readString(path, StandardCharsets.UTF_8);
            SpotifyConfig parsed = GSON.fromJson(raw, SpotifyConfig.class);
            if (parsed == null) {
                return new SpotifyConfig(path);
            }
            SpotifyConfig copy = new SpotifyConfig(path);
            copy.clientId = parsed.clientId;
            copy.accessToken = parsed.accessToken;
            copy.refreshToken = parsed.refreshToken;
            copy.expiresAtEpochSec = parsed.expiresAtEpochSec;
            copy.preferredSource = parsed.preferredSource;
            return copy;
        } catch (Exception e) {
            LOGGER.warn("Failed to read Spotify config, using defaults", e);
            return new SpotifyConfig(path);
        }
    }

    public synchronized void save() {
        Path path = resolvedPath();
        try {
            Files.createDirectories(path.getParent());
            Files.writeString(path, GSON.toJson(this), StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOGGER.warn("Failed to save Spotify config", e);
        }
    }

    public boolean hasClientId() {
        return clientId != null && !clientId.isBlank();
    }

    public boolean hasTokens() {
        return (accessToken != null && !accessToken.isBlank())
            || (refreshToken != null && !refreshToken.isBlank());
    }
}
