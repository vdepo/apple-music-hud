package com.applemusichud;

import java.util.Objects;

public final class TrackState {
    private final boolean hasTrack;
    private final boolean playing;
    private final String trackId;
    private final String title;
    private final String artist;
    private final double durationSeconds;
    private final double positionSeconds;
    private final long capturedAtNanos;

    public static final TrackState EMPTY = new TrackState(false, false, "", "", "", 0.0, 0.0, 0L);

    public TrackState(
        boolean hasTrack,
        boolean playing,
        String trackId,
        String title,
        String artist,
        double durationSeconds,
        double positionSeconds,
        long capturedAtNanos
    ) {
        this.hasTrack = hasTrack;
        this.playing = playing;
        this.trackId = trackId;
        this.title = title;
        this.artist = artist;
        this.durationSeconds = durationSeconds;
        this.positionSeconds = positionSeconds;
        this.capturedAtNanos = capturedAtNanos;
    }

    public boolean hasTrack() { return hasTrack; }
    public boolean playing() { return playing; }
    public String trackId() { return trackId; }
    public String title() { return title; }
    public String artist() { return artist; }
    public double durationSeconds() { return durationSeconds; }
    public double positionSeconds() { return positionSeconds; }
    public long capturedAtNanos() { return capturedAtNanos; }

    public double currentPositionSeconds() {
        if (!hasTrack || durationSeconds <= 0.0) {
            return 0.0;
        }
        if (!playing) {
            return Math.max(0.0, Math.min(durationSeconds, positionSeconds));
        }
        double elapsed = (System.nanoTime() - capturedAtNanos) / 1_000_000_000.0;
        return Math.max(0.0, Math.min(durationSeconds, positionSeconds + Math.max(0.0, elapsed)));
    }

    public float progress() {
        if (!hasTrack || durationSeconds <= 0.0) {
            return 0.0f;
        }
        return (float) (currentPositionSeconds() / durationSeconds);
    }

    public TrackState withPosition(double newPositionSeconds) {
        if (!hasTrack) {
            return this;
        }
        return new TrackState(true, playing, trackId, title, artist, durationSeconds, newPositionSeconds, System.nanoTime());
    }

    public TrackState withToggledPlaying() {
        if (!hasTrack) {
            return this;
        }
        return new TrackState(true, !playing, trackId, title, artist, durationSeconds, currentPositionSeconds(), System.nanoTime());
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof TrackState)) return false;
        TrackState that = (TrackState) o;
        return hasTrack == that.hasTrack && playing == that.playing
            && Double.compare(that.durationSeconds, durationSeconds) == 0
            && Double.compare(that.positionSeconds, positionSeconds) == 0
            && capturedAtNanos == that.capturedAtNanos
            && Objects.equals(trackId, that.trackId)
            && Objects.equals(title, that.title)
            && Objects.equals(artist, that.artist);
    }

    @Override
    public int hashCode() {
        return Objects.hash(hasTrack, playing, trackId, title, artist, durationSeconds, positionSeconds, capturedAtNanos);
    }
}
