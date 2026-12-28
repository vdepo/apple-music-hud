package com.applemusichud;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import java.util.concurrent.atomic.AtomicReference;

public final class ArtworkTextureManager {
    private static final Identifier ARTWORK_ID = Identifier.fromNamespaceAndPath(AppleMusicHudMod.MOD_ID, "artwork");

    private record PendingArtwork(String trackId, NativeImage image, boolean clear) {}

    private final AtomicReference<PendingArtwork> pending = new AtomicReference<>();
    private DynamicTexture currentTexture;
    private boolean hasArtwork;

    public void submitPendingArtwork(String trackId, NativeImage image) {
        PendingArtwork prev = pending.getAndSet(new PendingArtwork(trackId, image, false));
        if (prev != null && prev.image() != null) {
            prev.image().close();
        }
    }

    public void clearArtwork(String trackId) {
        PendingArtwork prev = pending.getAndSet(new PendingArtwork(trackId, null, true));
        if (prev != null && prev.image() != null) {
            prev.image().close();
        }
    }

    public Identifier getOrUpdateArtwork(Minecraft client) {
        PendingArtwork next = pending.getAndSet(null);
        if (next != null) {
            if (next.clear() || next.image() == null) {
                hasArtwork = false;
            } else {
                DynamicTexture newTex = new DynamicTexture(() -> "applemusichud_artwork", next.image());
                client.getTextureManager().register(ARTWORK_ID, newTex);
                if (currentTexture != null && currentTexture != newTex) {
                    currentTexture.close();
                }
                currentTexture = newTex;
                hasArtwork = true;
            }
        }
        return hasArtwork ? ARTWORK_ID : null;
    }

    public void close(Minecraft client) {
        PendingArtwork prev = pending.getAndSet(null);
        if (prev != null && prev.image() != null) {
            prev.image().close();
        }
        if (currentTexture != null) {
            client.getTextureManager().release(ARTWORK_ID);
            currentTexture = null;
        }
        hasArtwork = false;
    }
}
