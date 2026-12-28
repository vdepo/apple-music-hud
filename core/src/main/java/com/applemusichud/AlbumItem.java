package com.applemusichud;

import java.util.Objects;

public final class AlbumItem {
    private final String name;
    private final String artist;

    public AlbumItem(String name, String artist) {
        this.name = name;
        this.artist = artist;
    }

    public String name() {
        return name;
    }

    public String artist() {
        return artist;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof AlbumItem)) return false;
        AlbumItem that = (AlbumItem) o;
        return Objects.equals(name, that.name) && Objects.equals(artist, that.artist);
    }

    @Override
    public int hashCode() {
        return Objects.hash(name, artist);
    }
}
