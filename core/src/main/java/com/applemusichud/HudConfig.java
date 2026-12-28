package com.applemusichud;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * User-editable HUD layout and visibility config (config/applemusichud-hud.json).
 * Pure Java 8, zero Minecraft/OpenGL dependencies.
 */
public final class HudConfig {
    private static final Logger LOGGER = LoggerFactory.getLogger(ModConstants.MOD_ID);
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final String FILE_NAME = "applemusichud-hud.json";

    public String position = "TOP_LEFT";
    public int offsetX = 6;
    public int offsetY = 6;
    public boolean autoHideWhenIdle = false;
    public boolean showProgressBar = true;

    public static HudConfig load(Path configDir) {
        if (configDir == null) {
            return new HudConfig();
        }
        Path file = configDir.resolve(FILE_NAME);
        if (Files.exists(file)) {
            try {
                String raw = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
                HudConfig loaded = GSON.fromJson(raw, HudConfig.class);
                if (loaded != null) {
                    loaded.normalize();
                    return loaded;
                }
            } catch (Exception e) {
                LOGGER.warn("Failed to read {}: {}", file, e.getMessage());
            }
        }
        HudConfig defaults = new HudConfig();
        defaults.save(configDir);
        return defaults;
    }

    public void save(Path configDir) {
        if (configDir == null) {
            return;
        }
        try {
            Files.createDirectories(configDir);
            Files.write(configDir.resolve(FILE_NAME), GSON.toJson(this).getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            LOGGER.debug("Failed to write {}", FILE_NAME, e);
        }
    }

    public void normalize() {
        String p = position == null ? "" : position.trim().toUpperCase(Locale.ROOT);
        if (!"TOP_LEFT".equals(p) && !"TOP_RIGHT".equals(p)
            && !"BOTTOM_LEFT".equals(p) && !"BOTTOM_RIGHT".equals(p)) {
            position = "TOP_LEFT";
        } else {
            position = p;
        }
        if (offsetX < 0) {
            offsetX = 0;
        }
        if (offsetY < 0) {
            offsetY = 0;
        }
    }

    public int resolveX(int screenWidth, int cardWidth) {
        if ("TOP_RIGHT".equals(position) || "BOTTOM_RIGHT".equals(position)) {
            return Math.max(0, screenWidth - cardWidth - offsetX);
        }
        return offsetX;
    }

    public int resolveY(int screenHeight, int cardHeight) {
        if ("BOTTOM_LEFT".equals(position) || "BOTTOM_RIGHT".equals(position)) {
            return Math.max(0, screenHeight - cardHeight - offsetY);
        }
        return offsetY;
    }

    public boolean isAutoHideWhenIdle() {
        return autoHideWhenIdle;
    }

    public boolean isShowProgressBar() {
        return showProgressBar;
    }
}
