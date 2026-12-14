package com.enn3developer.gtnhvoice.client.playback;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

import com.enn3developer.gtnhvoice.GtnhVoice;
import com.enn3developer.gtnhvoice.core.api.util.LogThrottle;

/** Runs playback-thread commands and lifecycle callbacks with throttled failure isolation. */
final class IsolatedRunner {

    private static final long ERROR_LOG_INTERVAL_MILLIS = 1_000L;

    private final AtomicLong lastErrorLogMillis = new AtomicLong();
    private final Runnable postFailureHook;

    IsolatedRunner(Runnable postFailureHook) {
        this.postFailureHook = Objects.requireNonNull(postFailureHook, "postFailureHook");
    }

    void run(Runnable task, String what) {
        try {
            task.run();
        } catch (Throwable t) {
            if (LogThrottle.shouldLog(lastErrorLogMillis, ERROR_LOG_INTERVAL_MILLIS)) {
                GtnhVoice.LOG.error("[Playback] {} threw on the playback thread", what, t);
            }
            postFailureHook.run();
        }
    }
}
