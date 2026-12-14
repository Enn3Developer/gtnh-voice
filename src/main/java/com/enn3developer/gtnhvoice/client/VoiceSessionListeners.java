package com.enn3developer.gtnhvoice.client;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

import com.enn3developer.gtnhvoice.GtnhVoice;
import com.enn3developer.gtnhvoice.core.api.util.LogThrottle;

/** Registry and paired started/stopping dispatcher for {@link VoiceSessionListener}s. */
final class VoiceSessionListeners {

    private static final long LISTENER_ERROR_LOG_INTERVAL_MILLIS = 1_000L;

    private final List<VoiceSessionListener> listeners = new CopyOnWriteArrayList<>();
    private final AtomicLong lastListenerErrorLogMillis = new AtomicLong();
    private boolean sessionEventActive;

    void add(VoiceSessionListener listener) {
        listeners.add(Objects.requireNonNull(listener, "listener"));
    }

    void remove(VoiceSessionListener listener) {
        listeners.remove(listener);
    }

    void fireSessionStarted() {
        if (sessionEventActive) {
            GtnhVoice.LOG.warn("[Voice] sessionStarted fired twice without a sessionStopping in between; ignored");
            return;
        }
        sessionEventActive = true;

        for (VoiceSessionListener listener : listeners) {
            dispatch(listener, "sessionStarted", listener::sessionStarted);
        }
    }

    void fireSessionStopping() {
        if (!sessionEventActive) return;
        sessionEventActive = false;

        for (VoiceSessionListener listener : listeners) {
            dispatch(listener, "sessionStopping", listener::sessionStopping);
        }
    }

    private void dispatch(VoiceSessionListener listener, String event, Runnable callback) {
        try {
            callback.run();
        } catch (Throwable t) {
            if (!LogThrottle.shouldLog(lastListenerErrorLogMillis, LISTENER_ERROR_LOG_INTERVAL_MILLIS)) return;
            GtnhVoice.LOG.error("[Voice] Session listener {} threw from {}; skipped", listener, event, t);
        }
    }
}
