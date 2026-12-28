package com.applemusichud;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Lock-free LRU cache of small (48x48) album/track cover textures for MusicLibraryScreen.
 * Registers DynamicTexture strictly on the render thread (100% VulkanMod-safe).
 */
public final class LibraryArtworkCache implements LibraryArtworkSink {
    private static final Logger LOGGER = LoggerFactory.getLogger(AppleMusicHudMod.MOD_ID);
    private static final int MAX_TEXTURES = 64;

    private static final class PendingEntry {
        private final String artKey;
        private final NativeImage image;
        PendingEntry(String artKey, NativeImage image) { this.artKey = artKey; this.image = image; }
        String artKey() { return artKey; }
        NativeImage image() { return image; }
    }

    private static final class TextureEntry {
        private final ResourceLocation id;
        private final DynamicTexture texture;
        TextureEntry(ResourceLocation id, DynamicTexture texture) { this.id = id; this.texture = texture; }
        ResourceLocation id() { return id; }
        DynamicTexture texture() { return texture; }
    }

    private final ConcurrentLinkedQueue<PendingEntry> pendingQueue = new ConcurrentLinkedQueue<>();
    private final Set<String> missingKeys = ConcurrentHashMap.newKeySet();
    private final Set<String> requestedKeys = ConcurrentHashMap.newKeySet();
    private final LinkedHashMap<String, TextureEntry> lru = new LinkedHashMap<>(MAX_TEXTURES + 4, 0.75f, true);
    private int textureCounter;

    @Override
    public void submitPending(String artKey, byte[] pngBytes) {
        if (artKey == null || pngBytes == null || pngBytes.length == 0) {
            markMissing(artKey);
            return;
        }
        try {
            submitPending(artKey, NativeImage.read(new ByteArrayInputStream(pngBytes)));
        } catch (Exception e) {
            LOGGER.debug("Failed to decode library artwork PNG for {}", artKey, e);
            markMissing(artKey);
        }
    }

    public void submitPending(String artKey, NativeImage image) {
        if (artKey == null || image == null) {
            if (image != null) {
                image.close();
            }
            return;
        }
        missingKeys.remove(artKey);
        pendingQueue.add(new PendingEntry(artKey, image));
    }

    public void markMissing(String artKey) {
        if (artKey != null) {
            missingKeys.add(artKey);
        }
    }

    public boolean needsFetch(String artKey) {
        if (artKey == null || artKey.isEmpty()) {
            return false;
        }
        if (missingKeys.contains(artKey) || requestedKeys.contains(artKey)) {
            return false;
        }
        return !lru.containsKey(artKey);
    }

    public void markRequested(String artKey) {
        if (artKey != null) {
            requestedKeys.add(artKey);
        }
    }

    public void clearRequestedOnRefresh() {
        requestedKeys.clear();
        missingKeys.clear();
    }

    public ResourceLocation getTexture(Minecraft client, String artKey) {
        drainPending(client);
        if (artKey == null) {
            return null;
        }
        TextureEntry entry = lru.get(artKey);
        return entry != null ? entry.id() : null;
    }

    private void drainPending(Minecraft client) {
        int processed = 0;
        PendingEntry next;
        while (processed < 4 && (next = pendingQueue.poll()) != null) {
            processed++;
            TextureEntry existing = lru.remove(next.artKey());
            if (existing != null) {
                client.getTextureManager().release(existing.id());
                existing.texture().close();
            }

            if (lru.size() >= MAX_TEXTURES) {
                Iterator<Map.Entry<String, TextureEntry>> it = lru.entrySet().iterator();
                if (it.hasNext()) {
                    Map.Entry<String, TextureEntry> oldest = it.next();
                    it.remove();
                    requestedKeys.remove(oldest.getKey());
                    client.getTextureManager().release(oldest.getValue().id());
                    oldest.getValue().texture().close();
                }
            }

            ResourceLocation id = new ResourceLocation(
                AppleMusicHudMod.MOD_ID,
                "lib_art_" + (++textureCounter)
            );
            DynamicTexture texture = new DynamicTexture(next.image());
            client.getTextureManager().register(id, texture);
            lru.put(next.artKey(), new TextureEntry(id, texture));
        }
    }

    public void close(Minecraft client) {
        PendingEntry next;
        while ((next = pendingQueue.poll()) != null) {
            next.image().close();
        }
        for (TextureEntry entry : lru.values()) {
            client.getTextureManager().release(entry.id());
            entry.texture().close();
        }
        lru.clear();
        requestedKeys.clear();
        missingKeys.clear();
    }
}
