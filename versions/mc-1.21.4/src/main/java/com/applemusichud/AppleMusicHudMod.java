package com.applemusichud;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

public final class AppleMusicHudMod implements ClientModInitializer {
    public static final String MOD_ID = ModConstants.MOD_ID;
    private static final String KEY_CATEGORY = "key.category.applemusichud.controls";

    private ArtworkTextureManager artworkManager;
    private LibraryArtworkCache libraryArtworkCache;
    private MusicPoller poller;
    private MusicHudRenderer hudRenderer;

    private KeyMapping playPauseKey;
    private KeyMapping nextKey;
    private KeyMapping previousKey;
    private KeyMapping toggleHudKey;

    @Override
    public void onInitializeClient() {
        artworkManager = new ArtworkTextureManager();
        libraryArtworkCache = new LibraryArtworkCache();
        java.nio.file.Path configDir = FabricLoader.getInstance().getConfigDir();
        poller = new MusicPoller(configDir, artworkManager, libraryArtworkCache);
        hudRenderer = new MusicHudRenderer(poller, artworkManager, HudConfig.load(configDir));

        playPauseKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
            "key.applemusichud.play_pause",
            InputConstants.Type.KEYSYM,
            InputConstants.UNKNOWN.getValue(),
            KEY_CATEGORY
        ));
        nextKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
            "key.applemusichud.next",
            InputConstants.Type.KEYSYM,
            InputConstants.UNKNOWN.getValue(),
            KEY_CATEGORY
        ));
        previousKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
            "key.applemusichud.previous",
            InputConstants.Type.KEYSYM,
            InputConstants.UNKNOWN.getValue(),
            KEY_CATEGORY
        ));
        toggleHudKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
            "key.applemusichud.toggle_hud",
            InputConstants.Type.KEYSYM,
            InputConstants.UNKNOWN.getValue(),
            KEY_CATEGORY
        ));

        poller.start();

        HudRenderCallback.EVENT.register((graphics, deltaTracker) -> {
            Minecraft client = Minecraft.getInstance();
            if (client.screen != null) {
                return;
            }
            hudRenderer.render(graphics, client, false, -1, -1);
        });

        ScreenEvents.AFTER_INIT.register((client, screen, scaledWidth, scaledHeight) -> {
            ScreenEvents.afterRender(screen).register((s, graphics, mouseX, mouseY, tickDelta) ->
                hudRenderer.render(graphics, client, true, mouseX, mouseY)
            );
            ScreenMouseEvents.allowMouseClick(screen).register((s, mouseX, mouseY, button) ->
                !hudRenderer.handleMouseClick(client, mouseX, mouseY, button)
            );
        });

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            poller.setWindowActive(client.isWindowActive());
            while (playPauseKey.consumeClick()) {
                poller.playPause();
            }
            while (nextKey.consumeClick()) {
                poller.nextTrack();
            }
            while (previousKey.consumeClick()) {
                poller.previousTrack();
            }
            while (toggleHudKey.consumeClick()) {
                if (client.screen instanceof MusicLibraryScreen) {
                    hudRenderer.setHidden(true);
                    client.setScreen(null);
                } else if (hudRenderer.isHidden()) {
                    hudRenderer.setHidden(false);
                } else if (poller.supportsLibrary()) {
                    client.setScreen(new MusicLibraryScreen(poller, artworkManager, libraryArtworkCache, hudRenderer, toggleHudKey));
                } else {
                    hudRenderer.setHidden(true);
                }
            }
        });

        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            poller.shutdown();
            artworkManager.close(client);
            libraryArtworkCache.close(client);
        });
    }
}
