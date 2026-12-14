package com.enn3developer.gtnhvoice.server.group;

import org.jetbrains.annotations.NotNull;

import com.enn3developer.gtnhvoice.api.server.SourceState;
import com.enn3developer.gtnhvoice.api.server.group.IGroup;
import com.enn3developer.gtnhvoice.api.server.group.RoutingContext;

/** Built-in admin announcement group: broadcasts flat audio to every connected voice session. */
public final class GlobalGroup implements IGroup {

    public static final String NAME = "global";

    @Override
    public @NotNull String getName() {
        return NAME;
    }

    @Override
    public int priority() {
        return Integer.MAX_VALUE;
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
            .send(SourceState.FLAT);
    }
}
