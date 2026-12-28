package com.applemusichud;

public interface LibraryArtworkSink {
    void submitPending(String artKey, byte[] pngBytes);

    void markMissing(String artKey);

    void markRequested(String artKey);
}
