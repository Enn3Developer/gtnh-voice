package com.enn3developer.gtnhvoice.client.playback;

import java.util.Map;
import java.util.UUID;

import me.eigenraven.lwjgl3ify.api.Lwjgl3Aware;

/** Isolated dispatch funnel for {@link PlaybackLifecycleListener} events on the playback thread. */
@Lwjgl3Aware
final class LifecycleEventDispatcher {

    private final PlaybackManager manager;
    private final IsolatedRunner isolatedRunner;

    LifecycleEventDispatcher(PlaybackManager manager, IsolatedRunner isolatedRunner) {
        this.manager = manager;
        this.isolatedRunner = isolatedRunner;
    }

    void fireContextCreated(long deviceHandle) {
        for (PlaybackLifecycleListener listener : manager.lifecycleListenersView()) {
            isolatedRunner.run(() -> listener.contextCreated(deviceHandle), "Lifecycle listener contextCreated");
        }
    }

    void fireContextDestroying() {
        for (PlaybackLifecycleListener listener : manager.lifecycleListenersView()) {
            isolatedRunner.run(listener::contextDestroying, "Lifecycle listener contextDestroying");
        }
    }

    void fireSourceCreated(UUID sourceId, int sourceHandle) {
        for (PlaybackLifecycleListener listener : manager.lifecycleListenersView()) {
            isolatedRunner
                .run(() -> listener.sourceCreated(sourceId, sourceHandle), "Lifecycle listener sourceCreated");
        }
    }

    void fireSourceDestroying(UUID sourceId, int sourceHandle) {
        for (PlaybackLifecycleListener listener : manager.lifecycleListenersView()) {
            isolatedRunner
                .run(() -> listener.sourceDestroying(sourceId, sourceHandle), "Lifecycle listener sourceDestroying");
        }
    }

    void fireContextTeardown(Map<UUID, SourceChannelPool.SourceChannel> channels) {
        for (Map.Entry<UUID, SourceChannelPool.SourceChannel> entry : channels.entrySet()) {
            fireSourceDestroying(entry.getKey(), entry.getValue().alSource);
        }
        fireContextDestroying();
    }

    void fireAudioTick() {
        for (PlaybackLifecycleListener listener : manager.lifecycleListenersView()) {
            isolatedRunner.run(listener::audioTick, "Lifecycle listener audioTick");
        }
    }
}
