package com.enn3developer.gtnhvoice.client;

import java.util.Arrays;
import java.util.UUID;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** Copy-on-write stack of keyed addon activation IDs (most recently keyed wins). */
public final class KeyedActivations {

    private static final UUID[] NONE = new UUID[0];

    private volatile UUID[] keyed = NONE;

    public synchronized void key(@NotNull UUID activationId) {
        UUID[] current = keyed;
        if (indexOf(current, activationId) >= 0) return;

        UUID[] next = Arrays.copyOf(current, current.length + 1);
        next[current.length] = activationId;
        keyed = next;
    }

    public synchronized void unkey(@NotNull UUID activationId) {
        UUID[] current = keyed;
        int index = indexOf(current, activationId);
        if (index < 0) return;

        UUID[] next = new UUID[current.length - 1];
        System.arraycopy(current, 0, next, 0, index);
        System.arraycopy(current, index + 1, next, index, next.length - index);
        keyed = next;
    }

    public synchronized void clear() {
        keyed = NONE;
    }

    public boolean isKeyed(@NotNull UUID activationId) {
        return indexOf(keyed, activationId) >= 0;
    }

    public @Nullable UUID winner() {
        UUID[] current = keyed;
        return current.length == 0 ? null : current[current.length - 1];
    }

    private static int indexOf(UUID[] ids, UUID activationId) {
        for (int i = 0; i < ids.length; i++) {
            if (ids[i].equals(activationId)) return i;
        }
        return -1;
    }
}
