package com.enn3developer.gtnhvoice.client.api;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import org.jetbrains.annotations.Nullable;

import com.enn3developer.gtnhvoice.api.client.IAudioLifecycleListener;
import com.enn3developer.gtnhvoice.api.client.ICapturePcmFilter;
import com.enn3developer.gtnhvoice.api.client.IPlaybackFrameFilter;

/**
 * Bridges durable {@link ClientApiBackend} addon bundles onto each per-session
 * {@link PlaybackSessionTarget} and the singleton {@link CaptureTarget}.
 */
final class AddonSessionBridge {

    interface PlaybackSessionTarget {

        Object attachListener(String addonName, IAudioLifecycleListener listener);

        void detachListener(Object handle);

        Object attachPlaybackFilter(String addonName, IPlaybackFrameFilter filter);

        void detachPlaybackFilter(Object handle);

        void updateAuxiliarySends(int effective);
    }

    interface CaptureTarget {

        Object attachCaptureFilter(String addonName, ICapturePcmFilter filter);

        void detachCaptureFilter(Object handle);
    }

    private static final class BundleWiring {

        @Nullable
        final Object listenerHandle;
        @Nullable
        final Object cleanupHandle;
        final List<Object> filterHandles;

        BundleWiring(@Nullable Object listenerHandle, @Nullable Object cleanupHandle, List<Object> filterHandles) {
            this.listenerHandle = listenerHandle;
            this.cleanupHandle = cleanupHandle;
            this.filterHandles = filterHandles;
        }
    }

    private final ClientApiBackend backend;
    private final CaptureTarget captureTarget;
    private final Map<AudioRegistrationBundle, BundleWiring> sessionWiring = new IdentityHashMap<>();
    private final Map<CaptureRegistrationBundle, List<Object>> captureWiring = new IdentityHashMap<>();

    @Nullable
    private PlaybackSessionTarget liveSession;

    AddonSessionBridge(ClientApiBackend backend, CaptureTarget captureTarget) {
        this.backend = backend;
        this.captureTarget = captureTarget;
    }

    synchronized void onSessionStarted(PlaybackSessionTarget target) {
        liveSession = target;
        target.updateAuxiliarySends(backend.effectiveAuxiliarySends());
        for (AudioRegistrationBundle bundle : backend.audioBundlesView()) {
            wireAudioBundle(bundle);
        }
    }

    synchronized void onSessionStopping() {
        liveSession = null;
        sessionWiring.clear();
    }

    synchronized void onAudioBundleAdded(AudioRegistrationBundle bundle) {
        if (liveSession == null) return;
        wireAudioBundle(bundle);
        liveSession.updateAuxiliarySends(backend.effectiveAuxiliarySends());
    }

    synchronized void onAudioBundleRemoved(AudioRegistrationBundle bundle) {
        BundleWiring wiring = sessionWiring.remove(bundle);
        if (wiring == null) return;

        if (wiring.listenerHandle != null) liveSession.detachListener(wiring.listenerHandle);
        if (wiring.cleanupHandle != null) liveSession.detachListener(wiring.cleanupHandle);
        for (Object handle : wiring.filterHandles) {
            liveSession.detachPlaybackFilter(handle);
        }
        liveSession.updateAuxiliarySends(backend.effectiveAuxiliarySends());
    }

    synchronized void onCaptureBundleAdded(CaptureRegistrationBundle bundle) {
        List<Object> handles = new ArrayList<>();
        for (ICapturePcmFilter filter : bundle.captureFilters()) {
            handles.add(
                captureTarget.attachCaptureFilter(
                    bundle.addonName(),
                    bundle.gate()
                        .wrap(filter)));
        }
        captureWiring.put(bundle, handles);
    }

    synchronized void onCaptureBundleRemoved(CaptureRegistrationBundle bundle) {
        List<Object> handles = captureWiring.remove(bundle);
        if (handles == null) return;

        for (Object handle : handles) {
            captureTarget.detachCaptureFilter(handle);
        }
    }

    private void wireAudioBundle(AudioRegistrationBundle bundle) {
        if (sessionWiring.containsKey(bundle)) return;

        Object listenerHandle = bundle.listener() == null ? null
            : liveSession.attachListener(bundle.addonName(), bundle.listener());
        Object cleanupHandle = bundle.chainFilters()
            .isEmpty() ? null
                : liveSession.attachListener(
                    bundle.addonName(),
                    new ChainPlaybackCleanupListener(bundle.chainFilters()));
        List<Object> filterHandles = new ArrayList<>();
        for (IPlaybackFrameFilter filter : bundle.playbackFilters()) {
            filterHandles.add(
                liveSession.attachPlaybackFilter(
                    bundle.addonName(),
                    bundle.gate()
                        .wrap(filter)));
        }
        sessionWiring.put(bundle, new BundleWiring(listenerHandle, cleanupHandle, filterHandles));
    }
}
