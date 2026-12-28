package com.applemusichud;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.util.concurrent.atomic.AtomicReference;

public final class ArtworkTextureManager implements ArtworkSink {
    private static final Logger LOGGER = LoggerFactory.getLogger(AppleMusicHudMod.MOD_ID);
    private static final ResourceLocation ARTWORK_ID = new ResourceLocation(AppleMusicHudMod.MOD_ID, "artwork");

    private static final class PendingArtwork {
        private final String trackId;
        private final NativeImage image;
        private final boolean clear;
        PendingArtwork(String trackId, NativeImage image, boolean clear) { this.trackId = trackId; this.image = image; this.clear = clear; }
        String trackId() { return trackId; }
        NativeImage image() { return image; }
        boolean clear() { return clear; }
    }

    private final AtomicReference<PendingArtwork> pending = new AtomicReference<>();
    private DynamicTexture currentTexture;
    private boolean hasArtwork;

    @Override
    public void submitPendingArtwork(String trackId, byte[] pngBytes) {
        if (pngBytes == null || pngBytes.length == 0) {
            clearArtwork(trackId);
            return;
        }
        try {
            submitPendingArtwork(trackId, NativeImage.read(new ByteArrayInputStream(pngBytes)));
        } catch (Exception e) {
            LOGGER.debug("Failed to decode artwork PNG", e);
            clearArtwork(trackId);
        }
    }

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

    public ResourceLocation getOrUpdateArtwork(Minecraft client) {
        PendingArtwork next = pending.getAndSet(null);
        if (next != null) {
            if (next.clear() || next.image() == null) {
                hasArtwork = false;
            } else {
                DynamicTexture newTex = new DynamicTexture(next.image());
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
