package com.applemusichud;

public interface ArtworkSink {
    void submitPendingArtwork(String trackKey, byte[] pngBytes);

    void clearArtwork(String trackKey);
}
