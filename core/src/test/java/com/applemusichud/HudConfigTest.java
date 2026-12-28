package com.applemusichud;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HudConfigTest {

    @Test
    void defaultsAndCornerResolution(@TempDir Path dir) {
        HudConfig cfg = HudConfig.load(dir);
        assertTrue(Files.exists(dir.resolve("applemusichud-hud.json")));
        assertEquals("TOP_LEFT", cfg.position);
        assertEquals(6, cfg.resolveX(400, 160));
        assertEquals(6, cfg.resolveY(240, 42));
        assertFalse(cfg.isAutoHideWhenIdle());
        assertTrue(cfg.isShowProgressBar());

        cfg.position = "BOTTOM_RIGHT";
        cfg.offsetX = 10;
        cfg.offsetY = 12;
        assertEquals(230, cfg.resolveX(400, 160));
        assertEquals(186, cfg.resolveY(240, 42));
    }

    @Test
    void loadsCustomValuesAndNormalizesInvalidPosition(@TempDir Path dir) throws Exception {
        String json = "{\"position\":\"invalid\",\"offsetX\":-5,\"offsetY\":14,\"autoHideWhenIdle\":true,\"showProgressBar\":false}";
        Files.write(dir.resolve("applemusichud-hud.json"), json.getBytes(StandardCharsets.UTF_8));

        HudConfig cfg = HudConfig.load(dir);
        assertEquals("TOP_LEFT", cfg.position);
        assertEquals(0, cfg.offsetX);
        assertEquals(14, cfg.offsetY);
        assertTrue(cfg.isAutoHideWhenIdle());
        assertFalse(cfg.isShowProgressBar());
    }
}
