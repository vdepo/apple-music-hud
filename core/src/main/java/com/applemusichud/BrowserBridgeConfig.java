package com.applemusichud;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.SecureRandom;
import java.util.Base64;

public final class BrowserBridgeConfig {
    private static final Logger LOGGER = LoggerFactory.getLogger(ModConstants.MOD_ID);
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final String FILE_NAME = "applemusichud-bridge.json";
    public static final int DEFAULT_PORT = 28474;

    public int port = DEFAULT_PORT;
    public String token = "";
    public boolean enabled = true;

    private final transient Path customPath;

    public BrowserBridgeConfig() {
        this(null);
    }

    BrowserBridgeConfig(Path customPath) {
        this.customPath = customPath;
    }

    public static Path configPath(Path configDir) {
        return configDir.resolve(FILE_NAME);
    }

    private Path resolvedPath() {
        return customPath != null ? customPath : Paths.get(FILE_NAME);
    }

    public static BrowserBridgeConfig load(Path configDir) {
        Path path = configPath(configDir);
        BrowserBridgeConfig parsed = null;
        if (Files.exists(path)) {
            try {
                String raw = new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
                parsed = GSON.fromJson(raw, BrowserBridgeConfig.class);
            } catch (Exception e) {
                LOGGER.warn("Failed to read browser bridge config, using defaults", e);
            }
        }
        BrowserBridgeConfig cfg = new BrowserBridgeConfig(path);
        if (parsed != null) {
            cfg.port = parsed.port;
            cfg.token = parsed.token;
            cfg.enabled = parsed.enabled;
        }
        boolean dirty = false;
        if (cfg.port <= 0 || cfg.port > 65535) {
            cfg.port = DEFAULT_PORT;
            dirty = true;
        }
        if (cfg.token == null || cfg.token.trim().isEmpty()) {
            cfg.token = generateToken();
            dirty = true;
        }
        if (dirty || !Files.exists(path)) {
            cfg.save();
        }
        return cfg;
    }

    public synchronized void save() {
        Path path = resolvedPath();
        try {
            if (path.getParent() != null) {
                Files.createDirectories(path.getParent());
            }
            Files.write(path, GSON.toJson(this).getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            LOGGER.warn("Failed to save browser bridge config", e);
        }
    }

    public static String generateToken() {
        byte[] bytes = new byte[24];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
