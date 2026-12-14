package com.enn3developer.gtnhvoice.client.playback;

import java.util.Objects;
import java.util.UUID;

import org.jetbrains.annotations.NotNull;

import com.enn3developer.gtnhvoice.api.client.IPlaybackFrame;
import com.enn3developer.gtnhvoice.network.GroupNames;

/** Immutable per-frame playback metadata passed to playback filters. */
public record PlaybackFrame(@NotNull UUID sourceId, @NotNull String groupName, @NotNull String groupDisplayName,
    boolean positional, double x, double y, double z) implements IPlaybackFrame {

    public PlaybackFrame {
        Objects.requireNonNull(sourceId, "sourceId");
        Objects.requireNonNull(groupName, "groupName");
        Objects.requireNonNull(groupDisplayName, "groupDisplayName");
        if (!positional) {
            x = Double.NaN;
            y = Double.NaN;
            z = Double.NaN;
        }
    }

    public PlaybackFrame(@NotNull UUID sourceId, @NotNull String groupName, @NotNull String groupDisplayName,
        boolean positional) {
        this(sourceId, groupName, groupDisplayName, positional, Double.NaN, Double.NaN, Double.NaN);
    }

    public static PlaybackFrame of(@NotNull UUID sourceId, @NotNull GroupNames names, boolean positional, double x,
        double y, double z) {
        return new PlaybackFrame(sourceId, names.name(), names.displayName(), positional, x, y, z);
    }

    public static PlaybackFrame of(@NotNull UUID sourceId, @NotNull GroupNames names, boolean positional) {
        return of(sourceId, names, positional, Double.NaN, Double.NaN, Double.NaN);
    }
}
