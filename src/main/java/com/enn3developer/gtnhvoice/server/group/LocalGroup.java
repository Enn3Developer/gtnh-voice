package com.enn3developer.gtnhvoice.server.group;

import org.jetbrains.annotations.NotNull;

import com.enn3developer.gtnhvoice.Config;
import com.enn3developer.gtnhvoice.api.server.SourceState;
import com.enn3developer.gtnhvoice.api.server.group.IGroup;
import com.enn3developer.gtnhvoice.api.server.group.RoutingContext;

/** Default implicit proximity group: same-dimension, distance-cutoff, positional audio. */
public final class LocalGroup implements IGroup {

    public static final String NAME = "local";

    @Override
    public @NotNull String getName() {
        return NAME;
    }

    @Override
    public int priority() {
        return Integer.MIN_VALUE;
    }

    @Override
    public @NotNull String getDisplayName() {
        return NAME;
    }

    @Override
    public void route(@NotNull RoutingContext context) {
        context.getAllSessions()
            .excludeSelf()
            .excludeNoAddress()
            .cutoffDistance(Config.proximityRange())
            .send(SourceState.POSITIONAL);
    }
}
