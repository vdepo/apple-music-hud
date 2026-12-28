package com.applemusichud;

import java.util.Objects;

public final class LibraryTrackItem {
    private final String id;
    private final String title;
    private final String artist;
    private final String album;
    private final double durationSeconds;

    public LibraryTrackItem(String id, String title, String artist, String album, double durationSeconds) {
        this.id = id;
        this.title = title;
        this.artist = artist;
        this.album = album;
        this.durationSeconds = durationSeconds;
    }

    public String id() {
        return id;
    }

    public String title() {
        return title;
    }

    public String artist() {
        return artist;
    }

    public String album() {
        return album;
    }

    public double durationSeconds() {
        return durationSeconds;
    }

    public String artKey() {
        return (album != null && !album.isEmpty()) ? ("alb:" + album) : ("trk:" + id);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof LibraryTrackItem)) return false;
        LibraryTrackItem that = (LibraryTrackItem) o;
        return Double.compare(that.durationSeconds, durationSeconds) == 0
            && Objects.equals(id, that.id)
            && Objects.equals(title, that.title)
            && Objects.equals(artist, that.artist)
            && Objects.equals(album, that.album);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, title, artist, album, durationSeconds);
    }
}
