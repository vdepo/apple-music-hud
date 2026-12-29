package com.applemusichud;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class MusicLibraryScreen extends Screen {
    private static final Identifier MUSIC_NOTES_ICON = Identifier.withDefaultNamespace("icon/music_notes");

    private static final int COLOR_DIM = 0x70000000;
    private static final int COLOR_PANEL_BG = 0xEE14141A;
    private static final int COLOR_PANEL_BORDER = 0xFF2D2D38;
    private static final int COLOR_SIDEBAR_BG = 0xFF101016;
    private static final int COLOR_HEADER_BG = 0xFF1A1A22;
    private static final int COLOR_FOOTER_BG = 0xFF181820;
    private static final int COLOR_DIVIDER = 0xFF282834;
    private static final int COLOR_ACCENT = 0xFFFA233B;
    private static final int COLOR_ACCENT_HOVER = 0xFFFF3B52;
    private static final int COLOR_SPOTIFY = 0xFF1DB954;
    private static final int COLOR_SPOTIFY_HOVER = 0xFF1ED760;
    private static final int COLOR_YT_MUSIC = 0xFFFF0033;
    private static final int COLOR_YT_MUSIC_HOVER = 0xFFFF2E55;
    private static final int COLOR_SOUNDCLOUD = 0xFFFF5500;
    private static final int COLOR_SOUNDCLOUD_HOVER = 0xFFFF7029;
    private static final int COLOR_ROW_HOVER = 0x22FFFFFF;
    private static final int COLOR_ROW_SELECTED = 0x33FA233B;
    private static final int COLOR_BTN_BG = 0x24FFFFFF;
    private static final int COLOR_BTN_HOVER = 0x44FFFFFF;
    private static final int COLOR_TEXT = 0xFFFFFFFF;
    private static final int COLOR_MUTED = 0xFF9E9EA8;
    private static final int COLOR_BAR_BG = 0x38FFFFFF;
    private static final int COLOR_BAR_FILL = 0xFFFA233B;

    private static final int HEADER_H = 30;
    private static final int FOOTER_H = 44;
    private static final int TAB_H = 22;
    private static final int SUBHEADER_H = 26;
    private static final int PLAYLIST_ROW_H = 20;
    private static final int ALBUM_ROW_H = 26;
    private static final int TRACK_ROW_H = 28;
    private static final int TRACK_ART_SIZE = 20;

    private enum SidebarTab {
        PLAYLISTS,
        ALBUMS,
        SONGS
    }

    // Persistent UI state preserved across closing & reopening the library screen
    private static SidebarTab savedTab = SidebarTab.PLAYLISTS;
    private static String savedSearchQuery = "";
    private static String savedPlaylistId;
    private static String savedPlaylistName = "";
    private static String savedAlbumName;
    private static int savedSidebarScroll;
    private static int savedTrackScroll;

    private final MusicPoller poller;
    private final ArtworkTextureManager artworkManager;
    private final LibraryArtworkCache libraryArtworkCache;
    private final MusicHudRenderer hudRenderer;
    private final KeyMapping cycleKey;

    private SidebarTab activeTab = savedTab;
    private EditBox searchBox;
    private String searchQuery = savedSearchQuery;
    private String selectedPlaylistId = savedPlaylistId;
    private String selectedPlaylistName = savedPlaylistName;
    private String selectedAlbumName = savedAlbumName;

    private int sidebarScroll = savedSidebarScroll;
    private int trackScroll = savedTrackScroll;

    // Layout bounds computed in init()
    private int panelX, panelY, panelW, panelH;
    private int sidebarW;
    private int contentY, contentH;
    private int rightX, rightW;
    private int footerY;

    // Button rects
    private int refreshBtnX, refreshBtnY, refreshBtnW, refreshBtnH;
    private int sourceBtnX, sourceBtnY, sourceBtnW, sourceBtnH;
    private int closeBtnX, closeBtnY, closeBtnW, closeBtnH;
    private int playAllBtnX, playAllBtnY, playAllBtnW, playAllBtnH;
    private int shuffleBtnX, shuffleBtnY, shuffleBtnW, shuffleBtnH;
    private int launchBtnX, launchBtnY, launchBtnW, launchBtnH;
    private int prevBtnX, playBtnX, nextBtnX, ctrlBtnY, ctrlBtnW, ctrlBtnH;
    private int volIconX, volIconY, volIconW, volIconH;
    private int volTrackX, volTrackY, volTrackW, volTrackH;
    private int volPercentX;
    private boolean draggingVolume;
    private int lastNonZeroVolume = 50;
    private boolean draggingSeek;
    private double seekPreviewSeconds;
    private int seekBarX, seekBarY, seekBarW;

    public MusicLibraryScreen(
        MusicPoller poller,
        ArtworkTextureManager artworkManager,
        LibraryArtworkCache libraryArtworkCache,
        MusicHudRenderer hudRenderer,
        KeyMapping cycleKey
    ) {
        super(Component.translatable("screen.applemusichud.title"));
        this.poller = poller;
        this.artworkManager = artworkManager;
        this.libraryArtworkCache = libraryArtworkCache;
        this.hudRenderer = hudRenderer;
        this.cycleKey = cycleKey;
    }

    @Override
    protected void init() {
        panelW = Math.min(452, this.width - 28);
        panelH = Math.min(286, this.height - 28);
        panelX = (this.width - panelW) / 2;
        panelY = (this.height - panelH) / 2;
        sidebarW = Math.max(150, Math.min(180, panelW * 40 / 100));
        contentY = panelY + HEADER_H;
        contentH = panelH - HEADER_H - FOOTER_H;
        rightX = panelX + sidebarW + 1;
        rightW = panelW - sidebarW - 1;
        footerY = panelY + panelH - FOOTER_H;

        closeBtnW = 18;
        closeBtnH = 16;
        closeBtnX = panelX + panelW - closeBtnW - 7;
        closeBtnY = panelY + 7;

        refreshBtnW = 18;
        refreshBtnH = 16;
        refreshBtnX = closeBtnX - refreshBtnW - 4;
        refreshBtnY = panelY + 7;

        sourceBtnW = 72;
        sourceBtnH = 16;
        sourceBtnX = panelX + 92;
        sourceBtnY = panelY + 7;

        int searchW = Math.max(84, Math.min(156, panelW - 196));
        int searchX = refreshBtnX - searchW - 6;
        searchBox = new EditBox(this.font, searchX, panelY + 7, searchW, 16, Component.translatable("screen.applemusichud.search"));
        searchBox.setHint(Component.translatable("screen.applemusichud.search"));
        searchBox.setValue(searchQuery);
        searchBox.setResponder(val -> {
            searchQuery = val == null ? "" : val;
            trackScroll = 0;
            sidebarScroll = 0;
        });
        addRenderableWidget(searchBox);

        playAllBtnW = 62;
        playAllBtnH = 16;
        shuffleBtnW = 78;
        shuffleBtnH = 16;
        shuffleBtnX = panelX + panelW - shuffleBtnW - 8;
        shuffleBtnY = contentY + 5;
        playAllBtnX = shuffleBtnX - playAllBtnW - 5;
        playAllBtnY = contentY + 5;

        launchBtnW = 160;
        launchBtnH = 24;
        launchBtnX = panelX + (panelW - launchBtnW) / 2;
        launchBtnY = contentY + contentH / 2 + 8;

        ctrlBtnW = 22;
        ctrlBtnH = 18;
        ctrlBtnY = footerY + 7;

        int volPercentW = 24;
        volTrackW = panelW < 360 ? 44 : 56;
        volTrackH = 3;
        volIconW = 14;
        volIconH = 16;
        volPercentX = panelX + panelW - 8 - volPercentW;
        volTrackX = volPercentX - 5 - volTrackW;
        volTrackY = ctrlBtnY + (ctrlBtnH - volTrackH) / 2;
        volIconX = volTrackX - volIconW - 4;
        volIconY = ctrlBtnY + 1;

        nextBtnX = volIconX - ctrlBtnW - 8;
        playBtnX = nextBtnX - ctrlBtnW - 5;
        prevBtnX = playBtnX - ctrlBtnW - 5;

        poller.requestVolume();
        if (activeTab == SidebarTab.PLAYLISTS) {
            poller.requestPlaylists(false);
            if (selectedPlaylistId != null) {
                poller.requestTracks(selectedPlaylistId, false);
            }
        } else if (activeTab == SidebarTab.ALBUMS) {
            poller.requestAlbums(false);
            if (selectedAlbumName != null) {
                poller.requestAlbumTracks(selectedAlbumName, false);
            }
        } else {
            poller.requestAllTracks(false);
        }
    }

    private void saveViewState() {
        savedTab = activeTab;
        savedSearchQuery = searchQuery;
        savedPlaylistId = selectedPlaylistId;
        savedPlaylistName = selectedPlaylistName;
        savedAlbumName = selectedAlbumName;
        savedSidebarScroll = sidebarScroll;
        savedTrackScroll = trackScroll;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void removed() {
        saveViewState();
        super.removed();
    }

    @Override
    public void onClose() {
        saveViewState();
        // Esc returns to mini-player mode
        hudRenderer.setHidden(false);
        super.onClose();
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (!searchBox.isFocused() && cycleKey.matches(event)) {
            // Cycle key from Library -> Hidden
            hudRenderer.setHidden(true);
            Minecraft.getInstance().setScreen(null);
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        graphics.fill(0, 0, this.width, this.height, COLOR_DIM);

        // Main panel & border
        graphics.fill(panelX - 1, panelY - 1, panelX + panelW + 1, panelY + panelH + 1, COLOR_PANEL_BORDER);
        graphics.fill(panelX, panelY, panelX + panelW, panelY + panelH, COLOR_PANEL_BG);

        // Header
        MusicPoller.LibrarySource source = poller.getLibrarySource();
        int brandColor = brandColorFor(source, false);
        graphics.fill(panelX, panelY, panelX + panelW, panelY + HEADER_H, COLOR_HEADER_BG);
        graphics.fill(panelX, panelY + HEADER_H - 1, panelX + panelW, panelY + HEADER_H, COLOR_DIVIDER);
        graphics.fill(panelX + 10, panelY + 10, panelX + 13, panelY + 20, brandColor);
        graphics.drawString(this.font, sourceTitle(source), panelX + 18, panelY + 11, COLOR_TEXT, true);

        if (poller.canSwitchLibrarySource()) {
            boolean hoverSrc = isInside(mouseX, mouseY, sourceBtnX, sourceBtnY, sourceBtnW, sourceBtnH);
            graphics.fill(sourceBtnX, sourceBtnY, sourceBtnX + sourceBtnW, sourceBtnY + sourceBtnH,
                hoverSrc ? COLOR_BTN_HOVER : COLOR_BTN_BG);
            String switchLabel = sourceSwitchLabel(poller.getNextLibrarySource());
            graphics.drawString(this.font, switchLabel,
                sourceBtnX + (sourceBtnW - this.font.width(switchLabel)) / 2,
                sourceBtnY + 4, COLOR_MUTED, false);
        }

        // Refresh & Close buttons
        boolean hoverRefresh = isInside(mouseX, mouseY, refreshBtnX, refreshBtnY, refreshBtnW, refreshBtnH);
        graphics.fill(refreshBtnX, refreshBtnY, refreshBtnX + refreshBtnW, refreshBtnY + refreshBtnH,
            hoverRefresh ? COLOR_BTN_HOVER : COLOR_BTN_BG);
        graphics.drawString(this.font, "R", refreshBtnX + 6, refreshBtnY + 4, COLOR_TEXT, false);

        boolean hoverClose = isInside(mouseX, mouseY, closeBtnX, closeBtnY, closeBtnW, closeBtnH);
        graphics.fill(closeBtnX, closeBtnY, closeBtnX + closeBtnW, closeBtnY + closeBtnH,
            hoverClose ? COLOR_ACCENT : COLOR_BTN_BG);
        graphics.drawString(this.font, "x", closeBtnX + 6, closeBtnY + 4, COLOR_TEXT, false);

        // Hide search box when Music.app is closed
        boolean musicClosed = poller.isMusicClosed();
        searchBox.visible = !musicClosed;

        if (musicClosed) {
            renderClosedState(graphics, mouseX, mouseY);
        } else {
            renderLibraryBody(graphics, mouseX, mouseY);
        }

        renderFooter(graphics, mouseX, mouseY);

        // Render EditBox on top
        super.render(graphics, mouseX, mouseY, delta);
    }

    private void renderClosedState(GuiGraphics graphics, int mouseX, int mouseY) {
        int cx = panelX + panelW / 2;
        int cy = contentY + contentH / 2 - 22;

        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, MUSIC_NOTES_ICON, cx - 8, cy - 14, 16, 16);

        MusicPoller.LibrarySource source = poller.getLibrarySource();
        String msg;
        String btnLabel;
        if (source == MusicPoller.LibrarySource.SPOTIFY) {
            String msgKey;
            if (poller.isLaunchingMusic()) {
                msgKey = "screen.applemusichud.spotify_connecting";
            } else if ("clientId".equals(poller.getSpotifyStatusHint())) {
                msgKey = "screen.applemusichud.spotify_need_client_id";
            } else {
                msgKey = "screen.applemusichud.spotify_not_connected";
            }
            msg = I18n.get(msgKey);
            btnLabel = I18n.get("screen.applemusichud.spotify_connect");
        } else if (source == MusicPoller.LibrarySource.YOUTUBE_MUSIC) {
            msg = I18n.get("screen.applemusichud.ytmusic_not_connected", poller.getBridgePort());
            btnLabel = I18n.get("screen.applemusichud.ytmusic_open");
        } else if (source == MusicPoller.LibrarySource.SOUNDCLOUD) {
            msg = I18n.get("screen.applemusichud.soundcloud_not_connected", poller.getBridgePort());
            btnLabel = I18n.get("screen.applemusichud.soundcloud_open");
        } else {
            msg = I18n.get(poller.isLaunchingMusic()
                ? "screen.applemusichud.launching"
                : "screen.applemusichud.not_running");
            btnLabel = I18n.get("screen.applemusichud.launch");
        }
        graphics.drawString(this.font, msg, cx - this.font.width(msg) / 2, cy + 8, COLOR_MUTED, false);

        if (!poller.isLaunchingMusic()) {
            boolean hoverLaunch = isInside(mouseX, mouseY, launchBtnX, launchBtnY, launchBtnW, launchBtnH);
            int btnColor = brandColorFor(source, hoverLaunch);
            graphics.fill(launchBtnX, launchBtnY, launchBtnX + launchBtnW, launchBtnY + launchBtnH, btnColor);
            graphics.drawString(this.font, btnLabel,
                launchBtnX + (launchBtnW - this.font.width(btnLabel)) / 2,
                launchBtnY + (launchBtnH - 8) / 2,
                COLOR_TEXT, true);
        }
    }

    private static int brandColorFor(MusicPoller.LibrarySource source, boolean hover) {
        return switch (source) {
            case SPOTIFY -> hover ? COLOR_SPOTIFY_HOVER : COLOR_SPOTIFY;
            case YOUTUBE_MUSIC -> hover ? COLOR_YT_MUSIC_HOVER : COLOR_YT_MUSIC;
            case SOUNDCLOUD -> hover ? COLOR_SOUNDCLOUD_HOVER : COLOR_SOUNDCLOUD;
            case APPLE_MUSIC -> hover ? COLOR_ACCENT_HOVER : COLOR_ACCENT;
        };
    }

    private static String sourceTitle(MusicPoller.LibrarySource source) {
        return switch (source) {
            case SPOTIFY -> "Spotify";
            case YOUTUBE_MUSIC -> "YT Music";
            case SOUNDCLOUD -> "SoundCloud";
            case APPLE_MUSIC -> "Apple Music";
        };
    }

    private static String sourceSwitchLabel(MusicPoller.LibrarySource next) {
        return switch (next) {
            case SPOTIFY -> "Spotify";
            case YOUTUBE_MUSIC -> "YT Music";
            case SOUNDCLOUD -> "SoundCloud";
            case APPLE_MUSIC -> "Music";
        };
    }

    private void renderLibraryBody(GuiGraphics graphics, int mouseX, int mouseY) {
        // Sidebar background & divider
        graphics.fill(panelX, contentY, panelX + sidebarW, footerY, COLOR_SIDEBAR_BG);
        graphics.fill(panelX + sidebarW, contentY, panelX + sidebarW + 1, footerY, COLOR_DIVIDER);

        // Sidebar tabs: Playlists | Albums | Songs
        int tab1W = sidebarW / 3;
        int tab2W = sidebarW / 3;
        int tab3W = sidebarW - tab1W - tab2W;
        int tab1X = panelX;
        int tab2X = tab1X + tab1W;
        int tab3X = tab2X + tab2W;

        boolean hoverTabPl = isInside(mouseX, mouseY, tab1X, contentY, tab1W, TAB_H);
        boolean hoverTabAlb = isInside(mouseX, mouseY, tab2X, contentY, tab2W, TAB_H);
        boolean hoverTabSongs = isInside(mouseX, mouseY, tab3X, contentY, tab3W, TAB_H);
        boolean isPlTab = activeTab == SidebarTab.PLAYLISTS;
        boolean isAlbTab = activeTab == SidebarTab.ALBUMS;
        boolean isSongsTab = activeTab == SidebarTab.SONGS;

        graphics.fill(tab1X, contentY, tab2X, contentY + TAB_H,
            isPlTab ? COLOR_HEADER_BG : (hoverTabPl ? COLOR_ROW_HOVER : COLOR_SIDEBAR_BG));
        graphics.fill(tab2X, contentY, tab3X, contentY + TAB_H,
            isAlbTab ? COLOR_HEADER_BG : (hoverTabAlb ? COLOR_ROW_HOVER : COLOR_SIDEBAR_BG));
        graphics.fill(tab3X, contentY, panelX + sidebarW, contentY + TAB_H,
            isSongsTab ? COLOR_HEADER_BG : (hoverTabSongs ? COLOR_ROW_HOVER : COLOR_SIDEBAR_BG));
        graphics.fill(panelX, contentY + TAB_H - 1, panelX + sidebarW, contentY + TAB_H, COLOR_DIVIDER);
        if (isPlTab) {
            graphics.fill(tab1X + 2, contentY + TAB_H - 2, tab2X - 2, contentY + TAB_H, COLOR_ACCENT);
        } else if (isAlbTab) {
            graphics.fill(tab2X + 2, contentY + TAB_H - 2, tab3X - 2, contentY + TAB_H, COLOR_ACCENT);
        } else {
            graphics.fill(tab3X + 2, contentY + TAB_H - 2, panelX + sidebarW - 2, contentY + TAB_H, COLOR_ACCENT);
        }

        String plTabLbl = trimToWidth(I18n.get("screen.applemusichud.tab_playlists"), tab1W - 4);
        String albTabLbl = trimToWidth(I18n.get("screen.applemusichud.tab_albums"), tab2W - 4);
        String songsTabLbl = trimToWidth(I18n.get("screen.applemusichud.tab_songs"), tab3W - 4);
        drawCenteredText(graphics, plTabLbl, tab1X, contentY + 7, tab1W, isPlTab ? COLOR_TEXT : COLOR_MUTED);
        drawCenteredText(graphics, albTabLbl, tab2X, contentY + 7, tab2W, isAlbTab ? COLOR_TEXT : COLOR_MUTED);
        drawCenteredText(graphics, songsTabLbl, tab3X, contentY + 7, tab3W, isSongsTab ? COLOR_TEXT : COLOR_MUTED);

        int sideListY = contentY + TAB_H;
        int sideListH = footerY - sideListY;

        if (isPlTab) {
            renderPlaylistSidebar(graphics, mouseX, mouseY, sideListY, sideListH);
        } else if (isAlbTab) {
            renderAlbumSidebar(graphics, mouseX, mouseY, sideListY, sideListH);
        } else {
            renderSongsSidebar(graphics, sideListY);
        }
        renderRightColumn(graphics, mouseX, mouseY);
    }

    private void renderSongsSidebar(GuiGraphics graphics, int listY) {
        List<LibraryTrackItem> all = poller.getAllTracks();
        List<LibraryTrackItem> filtered = filterTracks(all);
        String title = I18n.get("screen.applemusichud.all_songs");
        graphics.drawString(this.font, trimToWidth(title, sidebarW - 14), panelX + 8, listY + 10, COLOR_TEXT, true);
        String countStr = poller.isLoadingAllTracks() && all.isEmpty()
            ? I18n.get("screen.applemusichud.loading")
            : (filtered.size() == all.size()
                ? String.valueOf(all.size())
                : filtered.size() + " / " + all.size());
        graphics.drawString(this.font, countStr, panelX + 8, listY + 24, COLOR_ACCENT_HOVER, false);
        String hint = I18n.get("screen.applemusichud.songs_hint");
        int y = listY + 42;
        for (net.minecraft.util.FormattedCharSequence line : this.font.split(Component.literal(hint), Math.max(40, sidebarW - 16))) {
            graphics.drawString(this.font, line, panelX + 8, y, COLOR_MUTED, false);
            y += 10;
        }
    }

    private void renderPlaylistSidebar(GuiGraphics graphics, int mouseX, int mouseY, int listY, int listH) {
        List<PlaylistItem> playlists = filterPlaylists(poller.getPlaylists());
        if (selectedPlaylistId == null && !playlists.isEmpty()) {
            selectPlaylist(playlists.get(0));
        }

        if (poller.isLoadingPlaylists() && playlists.isEmpty()) {
            drawCenteredText(graphics, I18n.get("screen.applemusichud.loading"), panelX, listY + 18, sidebarW, COLOR_MUTED);
        } else if (playlists.isEmpty()) {
            drawCenteredText(graphics, I18n.get("screen.applemusichud.no_playlists"), panelX, listY + 18, sidebarW, COLOR_MUTED);
        } else {
            int maxScroll = Math.max(0, playlists.size() * PLAYLIST_ROW_H - listH);
            sidebarScroll = Math.clamp(sidebarScroll, 0, maxScroll);

            graphics.enableScissor(panelX, listY, panelX + sidebarW, footerY);
            int y = listY - sidebarScroll;
            for (PlaylistItem item : playlists) {
                if (y + PLAYLIST_ROW_H > listY && y < footerY) {
                    boolean selected = item.id().equals(selectedPlaylistId);
                    boolean hovered = isInside(mouseX, mouseY, panelX, Math.max(y, listY), sidebarW,
                        Math.min(y + PLAYLIST_ROW_H, footerY) - Math.max(y, listY));
                    if (selected) {
                        graphics.fill(panelX, y, panelX + sidebarW, y + PLAYLIST_ROW_H, COLOR_ROW_SELECTED);
                        graphics.fill(panelX, y + 3, panelX + 2, y + PLAYLIST_ROW_H - 3, COLOR_ACCENT);
                    } else if (hovered) {
                        graphics.fill(panelX, y, panelX + sidebarW, y + PLAYLIST_ROW_H, COLOR_ROW_HOVER);
                    }
                    String trimmed = trimToWidth(item.name(), sidebarW - 14);
                    graphics.drawString(this.font, trimmed, panelX + 8, y + 6, selected ? COLOR_TEXT : 0xFFD4D4DC, false);
                }
                y += PLAYLIST_ROW_H;
            }
            graphics.disableScissor();
        }
    }

    private void renderAlbumSidebar(GuiGraphics graphics, int mouseX, int mouseY, int listY, int listH) {
        List<AlbumItem> albums = filterAlbums(poller.getAlbums());
        if (selectedAlbumName == null && !albums.isEmpty()) {
            selectAlbum(albums.get(0));
        }

        if (poller.isLoadingAlbums() && albums.isEmpty()) {
            drawCenteredText(graphics, I18n.get("screen.applemusichud.loading"), panelX, listY + 18, sidebarW, COLOR_MUTED);
        } else if (albums.isEmpty()) {
            drawCenteredText(graphics, I18n.get("screen.applemusichud.no_albums"), panelX, listY + 18, sidebarW, COLOR_MUTED);
        } else {
            int maxScroll = Math.max(0, albums.size() * ALBUM_ROW_H - listH);
            sidebarScroll = Math.clamp(sidebarScroll, 0, maxScroll);

            graphics.enableScissor(panelX, listY, panelX + sidebarW, footerY);
            int y = listY - sidebarScroll;
            for (AlbumItem item : albums) {
                if (y + ALBUM_ROW_H > listY && y < footerY) {
                    boolean selected = item.name().equals(selectedAlbumName);
                    boolean hovered = isInside(mouseX, mouseY, panelX, Math.max(y, listY), sidebarW,
                        Math.min(y + ALBUM_ROW_H, footerY) - Math.max(y, listY));
                    if (selected) {
                        graphics.fill(panelX, y, panelX + sidebarW, y + ALBUM_ROW_H, COLOR_ROW_SELECTED);
                        graphics.fill(panelX, y + 3, panelX + 2, y + ALBUM_ROW_H - 3, COLOR_ACCENT);
                    } else if (hovered) {
                        graphics.fill(panelX, y, panelX + sidebarW, y + ALBUM_ROW_H, COLOR_ROW_HOVER);
                    }
                    graphics.drawString(this.font, trimToWidth(item.name(), sidebarW - 14), panelX + 8, y + 4,
                        selected ? COLOR_TEXT : 0xFFD4D4DC, false);
                    if (!item.artist().isEmpty()) {
                        graphics.drawString(this.font, trimToWidth(item.artist(), sidebarW - 14), panelX + 8, y + 14, COLOR_MUTED, false);
                    }
                }
                y += ALBUM_ROW_H;
            }
            graphics.disableScissor();
        }
    }

    private void renderRightColumn(GuiGraphics graphics, int mouseX, int mouseY) {
        boolean isPlaylistMode = activeTab == SidebarTab.PLAYLISTS;
        boolean isAlbumMode = activeTab == SidebarTab.ALBUMS;
        boolean isSongsMode = activeTab == SidebarTab.SONGS;

        String headerTitle;
        boolean hasSelection;
        if (isPlaylistMode) {
            headerTitle = selectedPlaylistName;
            hasSelection = selectedPlaylistId != null;
        } else if (isAlbumMode) {
            headerTitle = selectedAlbumName;
            hasSelection = selectedAlbumName != null;
        } else {
            headerTitle = I18n.get("screen.applemusichud.all_songs");
            hasSelection = true;
        }
        if (!hasSelection) {
            drawCenteredText(graphics, I18n.get(isPlaylistMode
                ? "screen.applemusichud.select_playlist"
                : "screen.applemusichud.select_album"), rightX, contentY + 24, rightW, COLOR_MUTED);
            return;
        }

        // Subheader with selection name + Play / Shuffle buttons
        graphics.fill(rightX, contentY + SUBHEADER_H - 1, panelX + panelW, contentY + SUBHEADER_H, COLOR_DIVIDER);
        int maxTitleW = Math.max(30, playAllBtnX - (rightX + 8) - 6);
        graphics.drawString(this.font, trimToWidth(headerTitle, maxTitleW), rightX + 8, contentY + 9, COLOR_TEXT, true);

        boolean hoverPlayAll = isInside(mouseX, mouseY, playAllBtnX, playAllBtnY, playAllBtnW, playAllBtnH);
        graphics.fill(playAllBtnX, playAllBtnY, playAllBtnX + playAllBtnW, playAllBtnY + playAllBtnH,
            hoverPlayAll ? COLOR_ACCENT_HOVER : COLOR_ACCENT);
        String playLbl = I18n.get("screen.applemusichud.play");
        graphics.drawString(this.font, playLbl, playAllBtnX + (playAllBtnW - this.font.width(playLbl)) / 2, playAllBtnY + 4, COLOR_TEXT, false);

        boolean hoverShuffle = isInside(mouseX, mouseY, shuffleBtnX, shuffleBtnY, shuffleBtnW, shuffleBtnH);
        graphics.fill(shuffleBtnX, shuffleBtnY, shuffleBtnX + shuffleBtnW, shuffleBtnY + shuffleBtnH,
            hoverShuffle ? COLOR_BTN_HOVER : COLOR_BTN_BG);
        String shufLbl = I18n.get("screen.applemusichud.shuffle");
        graphics.drawString(this.font, shufLbl, shuffleBtnX + (shuffleBtnW - this.font.width(shufLbl)) / 2, shuffleBtnY + 4, COLOR_TEXT, false);

        // Track list
        int listY = contentY + SUBHEADER_H;
        int listH = footerY - listY;
        List<LibraryTrackItem> cached;
        boolean loading;
        if (isPlaylistMode) {
            cached = poller.getCachedTracks(selectedPlaylistId);
            loading = poller.isLoadingTracks(selectedPlaylistId);
        } else if (isAlbumMode) {
            cached = poller.getCachedAlbumTracks(selectedAlbumName);
            loading = poller.isLoadingAlbumTracks(selectedAlbumName);
        } else {
            cached = poller.getAllTracks();
            loading = poller.isLoadingAllTracks() && cached.isEmpty();
        }
        if (cached == null || loading) {
            drawCenteredText(graphics, I18n.get("screen.applemusichud.loading"), rightX, listY + 18, rightW, COLOR_MUTED);
            return;
        }

        List<LibraryTrackItem> tracks = filterTracks(cached);
        if (tracks.isEmpty()) {
            drawCenteredText(graphics, I18n.get("screen.applemusichud.empty_playlist"), rightX, listY + 18, rightW, COLOR_MUTED);
            return;
        }

        int maxScroll = Math.max(0, tracks.size() * TRACK_ROW_H - listH);
        trackScroll = Math.clamp(trackScroll, 0, maxScroll);

        Minecraft client = Minecraft.getInstance();
        String activeTrackId = poller.getState().trackId();
        String sourcePlaylistId = isPlaylistMode ? selectedPlaylistId : "";
        int fetchesThisFrame = 0;

        graphics.enableScissor(rightX, listY, panelX + panelW, footerY);
        int y = listY - trackScroll;
        for (LibraryTrackItem track : tracks) {
            if (y + TRACK_ROW_H > listY && y < footerY) {
                boolean isCurrent = track.id().equals(activeTrackId);
                boolean hovered = isInside(mouseX, mouseY, rightX, Math.max(y, listY), rightW,
                    Math.min(y + TRACK_ROW_H, footerY) - Math.max(y, listY));
                if (isCurrent) {
                    graphics.fill(rightX, y, panelX + panelW, y + TRACK_ROW_H, COLOR_ROW_SELECTED);
                } else if (hovered) {
                    graphics.fill(rightX, y, panelX + panelW, y + TRACK_ROW_H, COLOR_ROW_HOVER);
                }

                // Track artwork cover (lazy-loaded for visible rows only)
                int artX = rightX + 6;
                int artY = y + (TRACK_ROW_H - TRACK_ART_SIZE) / 2;
                String artKey = track.artKey();
                Identifier artTex = libraryArtworkCache.getTexture(client, artKey);
                if (artTex == null && fetchesThisFrame < 2 && libraryArtworkCache.needsFetch(artKey)) {
                    fetchesThisFrame++;
                    poller.requestTrackArtwork(sourcePlaylistId, track.id(), artKey);
                }

                graphics.fill(artX - 1, artY - 1, artX + TRACK_ART_SIZE + 1, artY + TRACK_ART_SIZE + 1, 0x80000000);
                if (artTex != null) {
                    graphics.blit(RenderPipelines.GUI_TEXTURED, artTex, artX, artY, 0.0f, 0.0f,
                        TRACK_ART_SIZE, TRACK_ART_SIZE, TRACK_ART_SIZE, TRACK_ART_SIZE);
                } else {
                    graphics.blitSprite(RenderPipelines.GUI_TEXTURED, MUSIC_NOTES_ICON,
                        artX + (TRACK_ART_SIZE - 16) / 2, artY + (TRACK_ART_SIZE - 16) / 2, 16, 16);
                }

                String durStr = MusicHudRenderer.formatTime(track.durationSeconds());
                int durW = this.font.width(durStr);
                int textX = artX + TRACK_ART_SIZE + 6;
                int maxTextW = Math.max(20, (panelX + panelW - durW - 14) - textX);

                graphics.drawString(this.font, trimToWidth(track.title(), maxTextW), textX, y + 5,
                    isCurrent ? COLOR_ACCENT_HOVER : COLOR_TEXT, false);
                if (!track.artist().isEmpty()) {
                    graphics.drawString(this.font, trimToWidth(track.artist(), maxTextW), textX, y + 15, COLOR_MUTED, false);
                }
                graphics.drawString(this.font, durStr, panelX + panelW - durW - 8, y + 10, COLOR_MUTED, false);
            }
            y += TRACK_ROW_H;
        }
        graphics.disableScissor();
    }

    private void renderFooter(GuiGraphics graphics, int mouseX, int mouseY) {
        graphics.fill(panelX, footerY, panelX + panelW, panelY + panelH, COLOR_FOOTER_BG);
        graphics.fill(panelX, footerY, panelX + panelW, footerY + 1, COLOR_DIVIDER);

        Minecraft client = Minecraft.getInstance();
        TrackState state = poller.getState();
        boolean hasTrack = state.hasTrack();

        // Artwork
        int artX = panelX + 8;
        int artY = footerY + 6;
        int artSize = 22;
        Identifier artId = hasTrack ? artworkManager.getOrUpdateArtwork(client) : null;
        if (artId != null) {
            graphics.blit(RenderPipelines.GUI_TEXTURED, artId, artX, artY, 0.0f, 0.0f, artSize, artSize, artSize, artSize);
        } else {
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, MUSIC_NOTES_ICON, artX + 3, artY + 3, 16, 16);
        }

        // Track title & artist
        int textX = artX + artSize + 7;
        int maxTextW = Math.max(40, prevBtnX - textX - 8);
        String title = hasTrack ? state.title() : "Apple Music";
        String artist = hasTrack ? state.artist() : I18n.get("hud.applemusichud.idle_subtitle");
        graphics.drawString(this.font, trimToWidth(title, maxTextW), textX, footerY + 7, COLOR_TEXT, true);
        graphics.drawString(this.font, trimToWidth(artist, maxTextW), textX, footerY + 18, COLOR_MUTED, false);

        // Controls
        boolean hoverPrev = isInside(mouseX, mouseY, prevBtnX, ctrlBtnY, ctrlBtnW, ctrlBtnH);
        boolean hoverPlay = isInside(mouseX, mouseY, playBtnX, ctrlBtnY, ctrlBtnW, ctrlBtnH);
        boolean hoverNext = isInside(mouseX, mouseY, nextBtnX, ctrlBtnY, ctrlBtnW, ctrlBtnH);

        graphics.fill(prevBtnX, ctrlBtnY, prevBtnX + ctrlBtnW, ctrlBtnY + ctrlBtnH, hoverPrev ? COLOR_BTN_HOVER : COLOR_BTN_BG);
        graphics.fill(playBtnX, ctrlBtnY, playBtnX + ctrlBtnW, ctrlBtnY + ctrlBtnH, hoverPlay ? COLOR_BTN_HOVER : COLOR_BTN_BG);
        graphics.fill(nextBtnX, ctrlBtnY, nextBtnX + ctrlBtnW, ctrlBtnY + ctrlBtnH, hoverNext ? COLOR_BTN_HOVER : COLOR_BTN_BG);

        MusicHudRenderer.drawPrevIcon(graphics, prevBtnX + ctrlBtnW / 2, ctrlBtnY + ctrlBtnH / 2, COLOR_TEXT);
        if (state.playing()) {
            MusicHudRenderer.drawPauseIcon(graphics, playBtnX + ctrlBtnW / 2, ctrlBtnY + ctrlBtnH / 2, COLOR_TEXT);
        } else {
            MusicHudRenderer.drawPlayIcon(graphics, playBtnX + ctrlBtnW / 2, ctrlBtnY + ctrlBtnH / 2, COLOR_TEXT);
        }
        MusicHudRenderer.drawNextIcon(graphics, nextBtnX + ctrlBtnW / 2, ctrlBtnY + ctrlBtnH / 2, COLOR_TEXT);

        // Volume speaker toggle + slider + percentage
        int vol = poller.getVolume();
        if (vol > 0) {
            lastNonZeroVolume = vol;
        }
        boolean hoverVolIcon = isInside(mouseX, mouseY, volIconX, ctrlBtnY, volIconW, ctrlBtnH);
        boolean hoverVolTrack = draggingVolume || isInside(mouseX, mouseY, volTrackX - 4, ctrlBtnY, volTrackW + 8, ctrlBtnH);
        if (hoverVolIcon) {
            graphics.fill(volIconX, volIconY, volIconX + volIconW, volIconY + volIconH, COLOR_BTN_HOVER);
        }
        drawSpeakerIcon(graphics, volIconX + 2, volIconY + 4, vol, hoverVolIcon ? COLOR_TEXT : COLOR_MUTED);

        graphics.fill(volTrackX, volTrackY, volTrackX + volTrackW, volTrackY + volTrackH, COLOR_BAR_BG);
        int volFillW = Math.round(volTrackW * (vol / 100.0f));
        if (volFillW > 0) {
            graphics.fill(volTrackX, volTrackY, volTrackX + volFillW, volTrackY + volTrackH,
                hoverVolTrack ? COLOR_ACCENT_HOVER : COLOR_ACCENT);
        }
        int knobX = volTrackX + volFillW - 2;
        int knobY = volTrackY - 3;
        graphics.fill(knobX, knobY, knobX + 5, knobY + 9, COLOR_TEXT);
        graphics.drawString(this.font, vol + "%", volPercentX, ctrlBtnY + 5, COLOR_MUTED, false);

        // Bottom progress bar with elapsed & total time (interactive scrubber)
        int barRowY = footerY + FOOTER_H - 11;
        boolean canSeek = hasTrack && state.durationSeconds() > 0.0;
        if (!canSeek) {
            draggingSeek = false;
        }
        double displayPos = (draggingSeek && canSeek)
            ? Math.max(0.0, Math.min(state.durationSeconds(), seekPreviewSeconds))
            : state.currentPositionSeconds();
        float displayProgress = canSeek ? (float) (displayPos / state.durationSeconds()) : 0.0f;

        String elapsed = MusicHudRenderer.formatTime(displayPos);
        String total = MusicHudRenderer.formatTime(state.durationSeconds());
        int elW = this.font.width(elapsed);
        int totW = this.font.width(total);
        int timeSlotW = Math.max(elW, totW);

        graphics.drawString(this.font, elapsed, panelX + 8, barRowY, draggingSeek ? COLOR_TEXT : COLOR_MUTED, false);
        graphics.drawString(this.font, total, panelX + panelW - 8 - totW, barRowY, COLOR_MUTED, false);

        int barX = panelX + 8 + timeSlotW + 6;
        int barEndX = panelX + panelW - 8 - totW - 6;
        int barW = barEndX - barX;
        if (barW > 12) {
            int barY = barRowY + 2;
            seekBarX = barX;
            seekBarY = barY;
            seekBarW = barW;
            boolean hoverSeek = canSeek && (draggingSeek || isInside(mouseX, mouseY, barX - 4, barRowY - 2, barW + 8, 12));
            graphics.fill(barX, barY, barX + barW, barY + 3, COLOR_BAR_BG);
            int fillW = Math.round(barW * displayProgress);
            if (fillW > 0) {
                graphics.fill(barX, barY, barX + fillW, barY + 3, hoverSeek ? COLOR_ACCENT_HOVER : COLOR_BAR_FILL);
            }
            if (hoverSeek) {
                int seekKnobX = barX + fillW - 2;
                int seekKnobY = barY - 3;
                graphics.fill(seekKnobX, seekKnobY, seekKnobX + 5, seekKnobY + 9, COLOR_TEXT);
            }
        } else {
            seekBarW = 0;
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (super.mouseClicked(event, doubleClick)) {
            return true;
        }
        if (event.button() != 0) {
            return false;
        }
        double mx = event.x();
        double my = event.y();

        // Header buttons
        if (isInside(mx, my, closeBtnX, closeBtnY, closeBtnW, closeBtnH)) {
            playClick();
            onClose();
            return true;
        }
        if (poller.canSwitchLibrarySource() && isInside(mx, my, sourceBtnX, sourceBtnY, sourceBtnW, sourceBtnH)) {
            playClick();
            poller.toggleLibrarySource();
            selectedPlaylistId = null;
            selectedPlaylistName = "";
            selectedAlbumName = null;
            sidebarScroll = 0;
            trackScroll = 0;
            libraryArtworkCache.clearRequestedOnRefresh();
            if (activeTab == SidebarTab.PLAYLISTS) {
                poller.requestPlaylists(true);
            } else if (activeTab == SidebarTab.ALBUMS) {
                poller.requestAlbums(true);
            } else {
                poller.requestAllTracks(true);
            }
            return true;
        }
        if (isInside(mx, my, refreshBtnX, refreshBtnY, refreshBtnW, refreshBtnH)) {
            playClick();
            libraryArtworkCache.clearRequestedOnRefresh();
            if (activeTab == SidebarTab.PLAYLISTS) {
                poller.requestPlaylists(true);
                if (selectedPlaylistId != null) {
                    poller.requestTracks(selectedPlaylistId, true);
                }
            } else if (activeTab == SidebarTab.ALBUMS) {
                poller.requestAlbums(true);
                if (selectedAlbumName != null) {
                    poller.requestAlbumTracks(selectedAlbumName, true);
                }
            } else {
                poller.requestAllTracks(true);
            }
            return true;
        }

        // Footer controls
        if (isInside(mx, my, prevBtnX, ctrlBtnY, ctrlBtnW, ctrlBtnH)) {
            playClick();
            poller.previousTrack();
            return true;
        }
        if (isInside(mx, my, playBtnX, ctrlBtnY, ctrlBtnW, ctrlBtnH)) {
            playClick();
            poller.playPause();
            return true;
        }
        if (isInside(mx, my, nextBtnX, ctrlBtnY, ctrlBtnW, ctrlBtnH)) {
            playClick();
            poller.nextTrack();
            return true;
        }
        if (isInside(mx, my, volIconX, ctrlBtnY, volIconW, ctrlBtnH)) {
            playClick();
            int cur = poller.getVolume();
            if (cur > 0) {
                lastNonZeroVolume = cur;
                poller.setVolume(0, true);
            } else {
                poller.setVolume(lastNonZeroVolume > 0 ? lastNonZeroVolume : 50, true);
            }
            return true;
        }
        if (isInside(mx, my, volTrackX - 4, ctrlBtnY, volTrackW + 8, ctrlBtnH)) {
            draggingVolume = true;
            updateVolumeFromMouse(mx, true);
            return true;
        }
        if (seekBarW > 12 && isInside(mx, my, seekBarX - 4, seekBarY - 4, seekBarW + 8, 12)) {
            TrackState state = poller.getState();
            if (state.hasTrack() && state.durationSeconds() > 0.0) {
                draggingSeek = true;
                updateSeekPreviewFromMouse(mx, state.durationSeconds());
                return true;
            }
        }

        // Closed state: Launch Apple Music button
        if (poller.isMusicClosed()) {
            if (!poller.isLaunchingMusic() && isInside(mx, my, launchBtnX, launchBtnY, launchBtnW, launchBtnH)) {
                playClick();
                poller.launchMusic();
                return true;
            }
            return false;
        }

        // Sidebar tabs click: Playlists | Albums | Songs
        int tab1W = sidebarW / 3;
        int tab2W = sidebarW / 3;
        int tab3W = sidebarW - tab1W - tab2W;
        int tab1X = panelX;
        int tab2X = tab1X + tab1W;
        int tab3X = tab2X + tab2W;
        if (isInside(mx, my, tab1X, contentY, tab1W, TAB_H)) {
            if (activeTab != SidebarTab.PLAYLISTS) {
                playClick();
                activeTab = SidebarTab.PLAYLISTS;
                sidebarScroll = 0;
                trackScroll = 0;
                poller.requestPlaylists(false);
                saveViewState();
            }
            return true;
        }
        if (isInside(mx, my, tab2X, contentY, tab2W, TAB_H)) {
            if (activeTab != SidebarTab.ALBUMS) {
                playClick();
                activeTab = SidebarTab.ALBUMS;
                sidebarScroll = 0;
                trackScroll = 0;
                poller.requestAlbums(false);
                saveViewState();
            }
            return true;
        }
        if (isInside(mx, my, tab3X, contentY, tab3W, TAB_H)) {
            if (activeTab != SidebarTab.SONGS) {
                playClick();
                activeTab = SidebarTab.SONGS;
                trackScroll = 0;
                poller.requestAllTracks(false);
                setFocused(searchBox);
                searchBox.setFocused(true);
                saveViewState();
            }
            return true;
        }

        // Play / Shuffle buttons
        boolean isPlTab = activeTab == SidebarTab.PLAYLISTS;
        boolean isAlbTab = activeTab == SidebarTab.ALBUMS;
        boolean isSongsTab = activeTab == SidebarTab.SONGS;
        if (isPlTab && selectedPlaylistId != null) {
            if (isInside(mx, my, playAllBtnX, playAllBtnY, playAllBtnW, playAllBtnH)) {
                playClick();
                poller.playPlaylist(selectedPlaylistId, false);
                return true;
            }
            if (isInside(mx, my, shuffleBtnX, shuffleBtnY, shuffleBtnW, shuffleBtnH)) {
                playClick();
                poller.playPlaylist(selectedPlaylistId, true);
                return true;
            }
        } else if (isAlbTab && selectedAlbumName != null) {
            if (isInside(mx, my, playAllBtnX, playAllBtnY, playAllBtnW, playAllBtnH)) {
                playClick();
                poller.playAlbum(selectedAlbumName, false);
                return true;
            }
            if (isInside(mx, my, shuffleBtnX, shuffleBtnY, shuffleBtnW, shuffleBtnH)) {
                playClick();
                poller.playAlbum(selectedAlbumName, true);
                return true;
            }
        } else if (isSongsTab) {
            List<LibraryTrackItem> tracks = filterTracks(poller.getAllTracks());
            if (!tracks.isEmpty()) {
                if (isInside(mx, my, playAllBtnX, playAllBtnY, playAllBtnW, playAllBtnH)) {
                    playClick();
                    LibraryTrackItem first = tracks.get(0);
                    poller.playLibraryTrack(first.id(), first.album());
                    return true;
                }
                if (isInside(mx, my, shuffleBtnX, shuffleBtnY, shuffleBtnW, shuffleBtnH)) {
                    playClick();
                    LibraryTrackItem pick = tracks.get((int) (Math.random() * tracks.size()));
                    poller.playLibraryTrack(pick.id(), pick.album());
                    return true;
                }
            }
        }

        // Left column click: select playlist or album
        int sideListY = contentY + TAB_H;
        int sideListH = footerY - sideListY;
        if (!isSongsTab && isInside(mx, my, panelX, sideListY, sidebarW, sideListH)) {
            if (isPlTab) {
                List<PlaylistItem> playlists = filterPlaylists(poller.getPlaylists());
                int idx = (int) ((my - sideListY + sidebarScroll) / PLAYLIST_ROW_H);
                if (idx >= 0 && idx < playlists.size()) {
                    playClick();
                    selectPlaylist(playlists.get(idx));
                    saveViewState();
                    return true;
                }
            } else {
                List<AlbumItem> albums = filterAlbums(poller.getAlbums());
                int idx = (int) ((my - sideListY + sidebarScroll) / ALBUM_ROW_H);
                if (idx >= 0 && idx < albums.size()) {
                    playClick();
                    selectAlbum(albums.get(idx));
                    saveViewState();
                    return true;
                }
            }
        }

        // Right column click: play track
        int listY = contentY + SUBHEADER_H;
        int listH = footerY - listY;
        if (isInside(mx, my, rightX, listY, rightW, listH)) {
            List<LibraryTrackItem> cached = isPlTab
                ? poller.getCachedTracks(selectedPlaylistId)
                : (isAlbTab ? poller.getCachedAlbumTracks(selectedAlbumName) : poller.getAllTracks());
            if (cached != null) {
                List<LibraryTrackItem> tracks = filterTracks(cached);
                int idx = (int) ((my - listY + trackScroll) / TRACK_ROW_H);
                if (idx >= 0 && idx < tracks.size()) {
                    playClick();
                    LibraryTrackItem chosen = tracks.get(idx);
                    if (isPlTab && selectedPlaylistId != null) {
                        poller.playTrack(selectedPlaylistId, chosen.id());
                    } else if (isAlbTab) {
                        poller.playLibraryTrack(chosen.id(), selectedAlbumName);
                    } else {
                        poller.playLibraryTrack(chosen.id(), chosen.album());
                    }
                    return true;
                }
            }
        }

        return false;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        if (draggingVolume && event.button() == 0) {
            updateVolumeFromMouse(event.x(), false);
            return true;
        }
        if (draggingSeek && event.button() == 0) {
            TrackState state = poller.getState();
            if (state.hasTrack() && state.durationSeconds() > 0.0) {
                updateSeekPreviewFromMouse(event.x(), state.durationSeconds());
            }
            return true;
        }
        return super.mouseDragged(event, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (draggingVolume && event.button() == 0) {
            updateVolumeFromMouse(event.x(), true);
            draggingVolume = false;
            return true;
        }
        if (draggingSeek && event.button() == 0) {
            draggingSeek = false;
            TrackState state = poller.getState();
            if (state.hasTrack() && state.durationSeconds() > 0.0) {
                updateSeekPreviewFromMouse(event.x(), state.durationSeconds());
                poller.seekTo(seekPreviewSeconds);
            }
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        if (isInside(mouseX, mouseY, volIconX - 2, footerY, panelX + panelW - volIconX, FOOTER_H)) {
            int delta = verticalAmount > 0 ? 5 : -5;
            int next = Math.max(0, Math.min(100, poller.getVolume() + delta));
            poller.setVolume(next, true);
            return true;
        }
        int step = (int) Math.round(-verticalAmount * 24.0);
        int sideListY = contentY + TAB_H;
        int sideListH = footerY - sideListY;
        if (isInside(mouseX, mouseY, panelX, sideListY, sidebarW, sideListH)) {
            sidebarScroll += step;
            return true;
        }
        int listY = contentY + SUBHEADER_H;
        int listH = footerY - listY;
        if (isInside(mouseX, mouseY, rightX, listY, rightW, listH)) {
            trackScroll += step;
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
    }

    private void updateVolumeFromMouse(double mx, boolean force) {
        double ratio = (mx - volTrackX) / (double) Math.max(1, volTrackW);
        int vol = (int) Math.round(Math.max(0.0, Math.min(1.0, ratio)) * 100.0);
        if (vol > 0) {
            lastNonZeroVolume = vol;
        }
        poller.setVolume(vol, force);
    }

    private void updateSeekPreviewFromMouse(double mx, double durationSeconds) {
        double ratio = (mx - seekBarX) / (double) Math.max(1, seekBarW);
        double clamped = Math.max(0.0, Math.min(1.0, ratio));
        seekPreviewSeconds = clamped * Math.max(0.0, durationSeconds);
    }

    private static void drawSpeakerIcon(GuiGraphics graphics, int x, int y, int vol, int color) {
        // Speaker body (left box + cone)
        graphics.fill(x, y + 2, x + 2, y + 6, color);
        graphics.fill(x + 2, y + 1, x + 4, y + 7, color);
        graphics.fill(x + 4, y, x + 5, y + 8, color);
        if (vol <= 0) {
            // Muted red X
            graphics.fill(x + 7, y + 2, x + 8, y + 3, COLOR_ACCENT);
            graphics.fill(x + 8, y + 3, x + 9, y + 5, COLOR_ACCENT);
            graphics.fill(x + 9, y + 2, x + 10, y + 3, COLOR_ACCENT);
            graphics.fill(x + 7, y + 5, x + 8, y + 6, COLOR_ACCENT);
            graphics.fill(x + 9, y + 5, x + 10, y + 6, COLOR_ACCENT);
        } else {
            // Low wave
            graphics.fill(x + 7, y + 2, x + 8, y + 6, color);
            // High wave when >= 50%
            if (vol >= 50) {
                graphics.fill(x + 9, y + 1, x + 10, y + 7, color);
            }
        }
    }

    private void selectPlaylist(PlaylistItem item) {
        selectedPlaylistId = item.id();
        selectedPlaylistName = item.name();
        trackScroll = 0;
        poller.requestTracks(item.id(), false);
    }

    private void selectAlbum(AlbumItem item) {
        selectedAlbumName = item.name();
        trackScroll = 0;
        poller.requestAlbumTracks(item.name(), false);
    }

    private List<AlbumItem> filterAlbums(List<AlbumItem> all) {
        if (searchQuery.isBlank()) {
            return all;
        }
        String q = searchQuery.toLowerCase(Locale.ROOT);
        List<AlbumItem> matched = new ArrayList<>();
        for (AlbumItem a : all) {
            if (a.name().toLowerCase(Locale.ROOT).contains(q)
                || a.artist().toLowerCase(Locale.ROOT).contains(q)
                || a.name().equals(selectedAlbumName)) {
                matched.add(a);
            }
        }
        return matched.isEmpty() ? all : matched;
    }

    private List<PlaylistItem> filterPlaylists(List<PlaylistItem> all) {
        if (searchQuery.isBlank()) {
            return all;
        }
        // Only filter playlists if current playlist has no matching tracks or user searches playlist name
        String q = searchQuery.toLowerCase(Locale.ROOT);
        List<PlaylistItem> matched = new ArrayList<>();
        for (PlaylistItem p : all) {
            if (p.name().toLowerCase(Locale.ROOT).contains(q) || p.id().equals(selectedPlaylistId)) {
                matched.add(p);
            }
        }
        return matched.isEmpty() ? all : matched;
    }

    private List<LibraryTrackItem> filterTracks(List<LibraryTrackItem> all) {
        if (searchQuery.isBlank()) {
            return all;
        }
        String q = searchQuery.toLowerCase(Locale.ROOT);
        List<LibraryTrackItem> matched = new ArrayList<>();
        for (LibraryTrackItem t : all) {
            if (t.title().toLowerCase(Locale.ROOT).contains(q)
                || t.artist().toLowerCase(Locale.ROOT).contains(q)
                || t.album().toLowerCase(Locale.ROOT).contains(q)) {
                matched.add(t);
            }
        }
        return matched;
    }

    private String trimToWidth(String text, int maxW) {
        if (text == null || text.isEmpty() || this.font.width(text) <= maxW) {
            return text == null ? "" : text;
        }
        String ellipsis = "...";
        int avail = Math.max(0, maxW - this.font.width(ellipsis));
        return this.font.plainSubstrByWidth(text, avail) + ellipsis;
    }

    private void drawCenteredText(GuiGraphics graphics, String text, int x, int y, int w, int color) {
        int tw = this.font.width(text);
        graphics.drawString(this.font, text, x + Math.max(0, (w - tw) / 2), y, color, false);
    }

    private static void playClick() {
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
    }

    private static boolean isInside(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }
}
