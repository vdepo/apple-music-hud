package com.applemusichud;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;

public final class MusicHudRenderer {
    private static final ResourceLocation NOW_PLAYING_BG = ResourceLocation.withDefaultNamespace("toast/system");

    private static final int CARD_X = 6;
    private static final int CARD_Y = 6;
    private static final int CARD_HEIGHT = 42;
    private static final int MIN_WIDTH = 152;
    private static final int MAX_WIDTH = 212;
    private static final int PAD_X = 7;
    private static final int ART_SIZE = 22;
    private static final int TEXT_GAP = 6;
    private static final int PROGRESS_HEIGHT = 2;

    private static final int BTN_WIDTH = 24;
    private static final int BTN_HEIGHT = 18;
    private static final int BTN_GAP = 6;

    private static final int COLOR_TITLE = 0xFFFFFFFF;
    private static final int COLOR_TITLE_PAUSED = 0xFFC8C8D0;
    private static final int COLOR_ARTIST = 0xFFB8B8C0;
    private static final int COLOR_TIME = 0xFF9E9EA8;
    private static final int COLOR_ART_BORDER = 0x80000000;
    private static final int COLOR_BAR_BG = 0x40FFFFFF;
    private static final int COLOR_BAR_FILL = 0xFFE8E8F0;
    private static final int COLOR_BAR_FILL_PAUSED = 0x88A0A0B0;
    private static final int COLOR_OVERLAY = 0xC4101016;
    private static final int COLOR_BTN_BG = 0x26FFFFFF;
    private static final int COLOR_BTN_HOVER = 0x52FFFFFF;
    private static final int COLOR_ICON = 0xFFFFFFFF;
    private static final int COLOR_ICON_MUTED = 0xFFD0D0DA;

    private final MusicPoller poller;
    private final ArtworkTextureManager artworkManager;
    private final HudConfig hudConfig;

    private boolean hidden;
    private boolean lastVisible;
    private int lastX = CARD_X;
    private int lastY = CARD_Y;
    private int lastWidth;
    private int prevBtnX;
    private int playBtnX;
    private int nextBtnX;
    private int btnY;

    // Per-track / per-second render caches (avoid per-frame allocations, font scans, and scissor flushes on VulkanMod)
    private String cachedTrackId;
    private boolean cachedHasTrack;
    private int cachedCardWidth = MIN_WIDTH;
    private String cachedTrimmedTitle = "Apple Music";
    private String cachedTrimmedArtist = "";
    private int cachedDurationSec = -1;
    private String cachedDurationStr = "0:00";
    private int cachedDurationW;
    private int cachedElapsedSec = -1;
    private String cachedElapsedStr = "0:00";
    private int cachedElapsedW;

    public MusicHudRenderer(MusicPoller poller, ArtworkTextureManager artworkManager, HudConfig hudConfig) {
        this.poller = poller;
        this.artworkManager = artworkManager;
        this.hudConfig = hudConfig != null ? hudConfig : new HudConfig();
    }

    public void setHidden(boolean hidden) {
        this.hidden = hidden;
    }

    public boolean isHidden() {
        return hidden;
    }

    public void render(GuiGraphics graphics, Minecraft client, boolean inScreen, int mouseX, int mouseY) {
        if (hidden
            || client.options.hideGui
            || client.screen instanceof MusicLibraryScreen
            || (!inScreen && client.getDebugOverlay().showDebugScreen())) {
            lastVisible = false;
            return;
        }

        TrackState state = poller.getState();
        boolean hasTrack = state.hasTrack();
        if (!hasTrack && !inScreen && hudConfig.isAutoHideWhenIdle()) {
            lastVisible = false;
            return;
        }
        Font font = client.font;

        String trackId = hasTrack ? state.trackId() : "";
        if (hasTrack != cachedHasTrack || !trackId.equals(cachedTrackId)) {
            cachedHasTrack = hasTrack;
            cachedTrackId = trackId;
            String title = hasTrack ? state.title() : "Apple Music";
            String artist = hasTrack ? state.artist() : I18n.get("hud.applemusichud.idle_subtitle");
            int neededTextW = Math.max(font.width(title), font.width(artist));
            cachedCardWidth = Math.clamp(PAD_X + ART_SIZE + TEXT_GAP + neededTextW + PAD_X, MIN_WIDTH, MAX_WIDTH);
            int maxTextW = Math.max(8, (cachedCardWidth - PAD_X) - (PAD_X + ART_SIZE + TEXT_GAP));
            cachedTrimmedTitle = trimToWidth(font, title, maxTextW);
            cachedTrimmedArtist = artist.isEmpty() ? "" : trimToWidth(font, artist, maxTextW);
        }

        int cardWidth = cachedCardWidth;
        int x = hudConfig.resolveX(client.getWindow().getGuiScaledWidth(), cardWidth);
        int y = hudConfig.resolveY(client.getWindow().getGuiScaledHeight(), CARD_HEIGHT);
        lastX = x;
        lastY = y;

        int artX = x + PAD_X;
        int artY = y + 5;
        int textX = artX + ART_SIZE + TEXT_GAP;
        int textAreaW = (x + cardWidth - PAD_X) - textX;

        int totalBtnsW = BTN_WIDTH * 3 + BTN_GAP * 2;
        int btnsStartX = textX + Math.max(0, (textAreaW - totalBtnsW) / 2);
        prevBtnX = btnsStartX;
        playBtnX = btnsStartX + BTN_WIDTH + BTN_GAP;
        nextBtnX = playBtnX + BTN_WIDTH + BTN_GAP;
        btnY = y + 7;
        lastWidth = cardWidth;
        lastVisible = true;

        boolean hovered = inScreen && isInside(mouseX, mouseY, x, y, cardWidth, CARD_HEIGHT);

        // Vanilla toast frame
        graphics.blitSprite(RenderType::guiTextured, NOW_PLAYING_BG, x, y, cardWidth, CARD_HEIGHT);

        // Album artwork or pixel-art music notes fallback
        ResourceLocation artId = hasTrack ? artworkManager.getOrUpdateArtwork(client) : null;
        graphics.fill(artX - 1, artY - 1, artX + ART_SIZE + 1, artY + ART_SIZE + 1, COLOR_ART_BORDER);
        if (artId != null) {
            graphics.blit(RenderType::guiTextured, artId, artX, artY, 0.0f, 0.0f, ART_SIZE, ART_SIZE, ART_SIZE, ART_SIZE);
        } else {
            int iconX = artX + (ART_SIZE - 16) / 2;
            int iconY = artY + (ART_SIZE - 16) / 2;
            drawMusicNoteIcon(graphics, iconX, iconY, COLOR_ICON_MUTED);
        }

        // Title & artist (pre-trimmed per track change — zero scissor/batch flush per frame)
        if (textAreaW > 8) {
            int titleColor = state.playing() ? COLOR_TITLE : COLOR_TITLE_PAUSED;
            graphics.drawString(font, cachedTrimmedTitle, textX, y + 6, titleColor, true);
            if (!cachedTrimmedArtist.isEmpty()) {
                graphics.drawString(font, cachedTrimmedArtist, textX, y + 17, COLOR_ARTIST, true);
            }
        }

        // Hover controls overlay (on any Screen with cursor)
        if (hovered) {
            graphics.fill(textX - 2, y + 4, x + cardWidth - PAD_X + 2, y + 27, COLOR_OVERLAY);

            boolean hoverPrev = isInside(mouseX, mouseY, prevBtnX, btnY, BTN_WIDTH, BTN_HEIGHT);
            boolean hoverPlay = isInside(mouseX, mouseY, playBtnX, btnY, BTN_WIDTH, BTN_HEIGHT);
            boolean hoverNext = isInside(mouseX, mouseY, nextBtnX, btnY, BTN_WIDTH, BTN_HEIGHT);

            graphics.fill(prevBtnX, btnY, prevBtnX + BTN_WIDTH, btnY + BTN_HEIGHT, hoverPrev ? COLOR_BTN_HOVER : COLOR_BTN_BG);
            graphics.fill(playBtnX, btnY, playBtnX + BTN_WIDTH, btnY + BTN_HEIGHT, hoverPlay ? COLOR_BTN_HOVER : COLOR_BTN_BG);
            graphics.fill(nextBtnX, btnY, nextBtnX + BTN_WIDTH, btnY + BTN_HEIGHT, hoverNext ? COLOR_BTN_HOVER : COLOR_BTN_BG);

            drawPrevIcon(graphics, prevBtnX + BTN_WIDTH / 2, btnY + BTN_HEIGHT / 2, hoverPrev ? COLOR_ICON : COLOR_ICON_MUTED);
            if (state.playing()) {
                drawPauseIcon(graphics, playBtnX + BTN_WIDTH / 2, btnY + BTN_HEIGHT / 2, hoverPlay ? COLOR_ICON : COLOR_ICON_MUTED);
            } else {
                drawPlayIcon(graphics, playBtnX + BTN_WIDTH / 2, btnY + BTN_HEIGHT / 2, hoverPlay ? COLOR_ICON : COLOR_ICON_MUTED);
            }
            drawNextIcon(graphics, nextBtnX + BTN_WIDTH / 2, btnY + BTN_HEIGHT / 2, hoverNext ? COLOR_ICON : COLOR_ICON_MUTED);
        }

        // Bottom row: elapsed time + thin progress bar + total duration (cached per integer second)
        int rowY = y + CARD_HEIGHT - 12;
        double elapsedSecVal = state.currentPositionSeconds();
        double durationSecVal = state.durationSeconds();
        int elapsedInt = Math.max(0, (int) Math.floor(elapsedSecVal));
        int durationInt = Math.max(0, (int) Math.floor(durationSecVal));
        if (elapsedInt != cachedElapsedSec) {
            cachedElapsedSec = elapsedInt;
            cachedElapsedStr = formatTimeSeconds(elapsedInt);
            cachedElapsedW = font.width(cachedElapsedStr);
        }
        if (durationInt != cachedDurationSec) {
            cachedDurationSec = durationInt;
            cachedDurationStr = formatTimeSeconds(durationInt);
            cachedDurationW = font.width(cachedDurationStr);
        }

        graphics.drawString(font, cachedElapsedStr, x + PAD_X, rowY, COLOR_TIME, false);
        graphics.drawString(font, cachedDurationStr, x + cardWidth - PAD_X - cachedDurationW, rowY, COLOR_TIME, false);

        int barX = x + PAD_X + cachedElapsedW + 5;
        int barEndX = x + cardWidth - PAD_X - cachedDurationW - 5;
        int barW = barEndX - barX;
        int barY = rowY + 3;
        if (hudConfig.isShowProgressBar() && barW > 8) {
            graphics.fill(barX, barY, barX + barW, barY + PROGRESS_HEIGHT, COLOR_BAR_BG);
            int fillW = Math.round(barW * state.progress());
            if (fillW > 0) {
                int barColor = state.playing() ? COLOR_BAR_FILL : COLOR_BAR_FILL_PAUSED;
                graphics.fill(barX, barY, barX + fillW, barY + PROGRESS_HEIGHT, barColor);
            }
        }
    }

    static String formatTime(double seconds) {
        return formatTimeSeconds(Math.max(0, (int) Math.floor(seconds)));
    }

    private static String formatTimeSeconds(int total) {
        int hours = total / 3600;
        int mins = (total % 3600) / 60;
        int secs = total % 60;
        if (hours > 0) {
            return hours + ":" + (mins < 10 ? "0" : "") + mins + ":" + (secs < 10 ? "0" : "") + secs;
        }
        return mins + ":" + (secs < 10 ? "0" : "") + secs;
    }

    private static String trimToWidth(Font font, String text, int maxW) {
        if (text == null || text.isEmpty() || font.width(text) <= maxW) {
            return text == null ? "" : text;
        }
        String ellipsis = "...";
        int ellW = font.width(ellipsis);
        if (maxW <= ellW) {
            return "";
        }
        return font.plainSubstrByWidth(text, maxW - ellW) + ellipsis;
    }

    public boolean handleMouseClick(Minecraft client, double mouseX, double mouseY, int button) {
        if (!lastVisible || button != 0) {
            return false;
        }
        if (!isInside(mouseX, mouseY, lastX, lastY, lastWidth, CARD_HEIGHT)) {
            return false;
        }

        if (isInside(mouseX, mouseY, prevBtnX, btnY, BTN_WIDTH, BTN_HEIGHT)) {
            poller.previousTrack();
            playClickSound(client);
            return true;
        }
        if (isInside(mouseX, mouseY, playBtnX, btnY, BTN_WIDTH, BTN_HEIGHT)) {
            poller.playPause();
            playClickSound(client);
            return true;
        }
        if (isInside(mouseX, mouseY, nextBtnX, btnY, BTN_WIDTH, BTN_HEIGHT)) {
            poller.nextTrack();
            playClickSound(client);
            return true;
        }
        return true;
    }

    private static void playClickSound(Minecraft client) {
        client.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
    }

    private static boolean isInside(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    static void drawMusicNoteIcon(GuiGraphics g, int x, int y, int color) {
        // 16x16 beamed eighth notes (0 OpenGL calls, no 1.21.6+ sprite dependency)
        g.fill(x + 5, y + 3, x + 13, y + 5, color);
        g.fill(x + 5, y + 5, x + 7, y + 11, color);
        g.fill(x + 11, y + 5, x + 13, y + 10, color);
        g.fill(x + 3, y + 10, x + 7, y + 13, color);
        g.fill(x + 9, y + 9, x + 13, y + 12, color);
    }

    static void drawPlayIcon(GuiGraphics g, int cx, int cy, int color) {
        int left = cx - 2;
        for (int i = 0; i < 4; i++) {
            g.fill(left + i, cy - 3 + i, left + i + 1, cy + 4 - i, color);
        }
    }

    static void drawPauseIcon(GuiGraphics g, int cx, int cy, int color) {
        g.fill(cx - 3, cy - 3, cx - 1, cy + 4, color);
        g.fill(cx + 1, cy - 3, cx + 3, cy + 4, color);
    }

    static void drawPrevIcon(GuiGraphics g, int cx, int cy, int color) {
        g.fill(cx - 4, cy - 3, cx - 3, cy + 4, color);
        int right = cx + 3;
        for (int i = 0; i < 4; i++) {
            g.fill(right - i, cy - 3 + i, right - i + 1, cy + 4 - i, color);
        }
    }

    static void drawNextIcon(GuiGraphics g, int cx, int cy, int color) {
        int left = cx - 3;
        for (int i = 0; i < 4; i++) {
            g.fill(left + i, cy - 3 + i, left + i + 1, cy + 4 - i, color);
        }
        g.fill(cx + 3, cy - 3, cx + 4, cy + 4, color);
    }
}
