package com.enn3developer.gtnhvoice.server;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

import org.jetbrains.annotations.NotNull;

import com.enn3developer.gtnhvoice.GtnhVoice;
import com.enn3developer.gtnhvoice.api.server.IListenerRegistration;
import com.enn3developer.gtnhvoice.api.server.IVoiceSession;
import com.enn3developer.gtnhvoice.api.server.IVoiceSessionListener;
import com.enn3developer.gtnhvoice.api.server.SessionEndReason;
import com.enn3developer.gtnhvoice.core.api.util.LogThrottle;

/**
 * Delivers ordered {@link IVoiceSessionListener} lifecycle events on the server thread
 * and maintains an immutable snapshot of live sessions.
 */
public final class SessionLifecycle {

    private static final long FAILURE_LOG_INTERVAL_MILLIS = 5000L;

    private final Consumer<Runnable> serverThread;
    private final Consumer<UUID> membershipWipe;

    private final Queue<Transition> transitions = new ConcurrentLinkedQueue<>();
    private final List<Registration> registrations = new CopyOnWriteArrayList<>();
    private final Map<UUID, VoiceServerSession> live = new LinkedHashMap<>();
    private volatile Map<UUID, IVoiceSession> liveView = Collections.emptyMap();
    private final AtomicLong lastFailureLogMillis = new AtomicLong();

    SessionLifecycle(@NotNull Consumer<Runnable> serverThread, @NotNull Consumer<UUID> membershipWipe) {
        this.serverThread = Objects.requireNonNull(serverThread, "serverThread");
        this.membershipWipe = Objects.requireNonNull(membershipWipe, "membershipWipe");
    }

    void started(@NotNull VoiceServerSession session) {
        transitions.add(new Transition(session, null));
        serverThread.accept(this::drain);
    }

    void ended(@NotNull VoiceServerSession session, @NotNull SessionEndReason reason) {
        if (reason != SessionEndReason.LOGOUT && reason != SessionEndReason.TIMED_OUT) {
            throw new IllegalArgumentException("only LOGOUT and TIMED_OUT are reported, got " + reason);
        }
        transitions.add(new Transition(session, reason));
        serverThread.accept(this::drain);
    }

    public @NotNull IListenerRegistration register(@NotNull IVoiceSessionListener listener) {
        Registration registration = new Registration(Objects.requireNonNull(listener, "listener"));
        registrations.add(registration);
        serverThread.accept(this::drain);
        return registration;
    }

    public @NotNull Optional<IVoiceSession> sessionOf(@NotNull UUID playerUuid) {
        return Optional.ofNullable(liveView.get(Objects.requireNonNull(playerUuid, "playerUuid")));
    }

    public @NotNull Collection<IVoiceSession> sessions() {
        return liveView.values();
    }

    void drain() {
        activateNewListeners();

        Transition transition;
        while ((transition = transitions.poll()) != null) {
            if (transition.reason == null) {
                start(transition.session);
            } else {
                endReported(transition.session, transition.reason);
            }
        }
    }

    void serverStopped() {
        transitions.clear();
        if (live.isEmpty()) return;

        List<VoiceServerSession> ended = new ArrayList<>(live.values());
        live.clear();
        liveView = Collections.emptyMap();
        for (VoiceServerSession session : ended) {
            for (Registration registration : registrations) {
                if (registration.receives()) notifyEnded(registration, session, SessionEndReason.SERVER_STOPPED);
            }
        }
    }

    private void activateNewListeners() {
        for (Registration registration : registrations) {
            if (registration.active || registration.removed) continue;

            registration.active = true;
            for (VoiceServerSession session : live.values()) {
                if (registration.receives()) notifyStarted(registration, session);
            }
        }
    }

    private void start(VoiceServerSession session) {
        UUID playerUuid = session.getPlayerUuid();
        VoiceServerSession previous = live.get(playerUuid);
        if (previous != null) end(previous, SessionEndReason.REPLACED);

        live.put(playerUuid, session);
        publishLiveView();
        for (Registration registration : registrations) {
            if (registration.receives()) notifyStarted(registration, session);
        }
    }

    private void endReported(VoiceServerSession session, SessionEndReason reason) {
        if (live.get(session.getPlayerUuid()) != session) return;

        membershipWipe.accept(session.getPlayerUuid());
        end(session, reason);
    }

    private void end(VoiceServerSession session, SessionEndReason reason) {
        live.remove(session.getPlayerUuid());
        publishLiveView();
        for (Registration registration : registrations) {
            if (registration.receives()) notifyEnded(registration, session, reason);
        }
    }

    private void publishLiveView() {
        liveView = Collections.unmodifiableMap(new LinkedHashMap<UUID, IVoiceSession>(live));
    }

    private void notifyStarted(Registration registration, VoiceServerSession session) {
        try {
            registration.listener.sessionStarted(session);
        } catch (Throwable t) {
            logFailure(registration, "sessionStarted", session, t);
        }
    }

    private void notifyEnded(Registration registration, VoiceServerSession session, SessionEndReason reason) {
        try {
            registration.listener.sessionEnded(session, reason);
        } catch (Throwable t) {
            logFailure(registration, "sessionEnded", session, t);
        }
    }

    private void logFailure(Registration registration, String callback, VoiceServerSession session, Throwable t) {
        if (!LogThrottle.shouldLog(lastFailureLogMillis, FAILURE_LOG_INTERVAL_MILLIS)) return;
        GtnhVoice.LOG.error(
            "Voice session listener {} threw from {} for {}; skipped",
            registration.listener.getClass()
                .getName(),
            callback,
            session.getPlayerName(),
            t);
    }

    private static final class Transition {

        final VoiceServerSession session;
        final SessionEndReason reason;

        Transition(VoiceServerSession session, SessionEndReason reason) {
            this.session = session;
            this.reason = reason;
        }
    }

    private final class Registration implements IListenerRegistration {

        final IVoiceSessionListener listener;
        boolean active;
        volatile boolean removed;

        Registration(IVoiceSessionListener listener) {
            this.listener = listener;
        }

        boolean receives() {
            return active && !removed;
        }

        @Override
        public void unregister() {
            removed = true;
            registrations.remove(this);
        }
    }
}
