package com.applemusichud;

public record LibraryTrackItem(String id, String title, String artist, String album, double durationSeconds) {
    public String artKey() {
        return (album != null && !album.isEmpty()) ? ("alb:" + album) : ("trk:" + id);
    }
}
