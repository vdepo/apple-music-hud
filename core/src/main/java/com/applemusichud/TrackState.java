package com.applemusichud;

public record TrackState(
    boolean hasTrack,
    boolean playing,
    String trackId,
    String title,
    String artist,
    double durationSeconds,
    double positionSeconds,
    long capturedAtNanos
) {
    public static final TrackState EMPTY = new TrackState(false, false, "", "", "", 0.0, 0.0, 0L);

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
        return new TrackState(
            true,
            playing,
            trackId,
            title,
            artist,
            durationSeconds,
            newPositionSeconds,
            System.nanoTime()
        );
    }

    public TrackState withToggledPlaying() {
        if (!hasTrack) {
            return this;
        }
        return new TrackState(
            true,
            !playing,
            trackId,
            title,
            artist,
            durationSeconds,
            currentPositionSeconds(),
            System.nanoTime()
        );
    }
}
