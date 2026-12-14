package com.enn3developer.gtnhvoice.client.api;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import org.jetbrains.annotations.Nullable;

import com.enn3developer.gtnhvoice.api.client.IAddonBuilder;
import com.enn3developer.gtnhvoice.api.client.IAudioLifecycleListener;
import com.enn3developer.gtnhvoice.api.client.ICapturePcmFilter;
import com.enn3developer.gtnhvoice.api.client.IPlaybackFrameFilter;
import com.enn3developer.gtnhvoice.api.client.IVoiceAddon;
import com.enn3developer.gtnhvoice.client.KeyedActivations;
import com.enn3developer.gtnhvoice.client.VoiceClientManager;
import com.enn3developer.gtnhvoice.client.playback.PlaybackManager;
import com.enn3developer.gtnhvoice.client.source.VoiceSourceManager;

/** Singleton storage and session-bridging backend for the public client addon API. */
public final class ClientApiBackend {

    private static final ClientApiBackend INSTANCE = new ClientApiBackend();

    private final List<AudioRegistrationBundle> audioBundles = new CopyOnWriteArrayList<>();
    private final List<CaptureRegistrationBundle> captureBundles = new CopyOnWriteArrayList<>();
    private final ConcurrentMap<String, IVoiceAddon> addons = new ConcurrentHashMap<>();
    private final KeyedActivations keyedActivations = new KeyedActivations();

    private final AtomicBoolean bridgingInitialized = new AtomicBoolean();
    private volatile @Nullable AddonSessionBridge bridge;

    ClientApiBackend() {}

    public static ClientApiBackend getInstance() {
        return INSTANCE;
    }

    public KeyedActivations keyedActivations() {
        return keyedActivations;
    }

    public IAddonBuilder newAddonBuilder(String name) {
        return new AddonBuilder(this, validateAddonName(name));
    }

    IVoiceAddon registerAddon(String name, @Nullable String description) {
        IVoiceAddon addon = new VoiceAddon(this, name, description);
        if (addons.putIfAbsent(name, addon) != null) {
            throw new IllegalStateException("addon '" + name + "' is already registered");
        }
        return addon;
    }

    public void initSessionBridging() {
        if (!bridgingInitialized.compareAndSet(false, true)) return;

        AddonSessionBridge newBridge = new AddonSessionBridge(this, new VoiceClientCaptureTarget());
        bridge = newBridge;
        VoiceClientManager manager = VoiceClientManager.getInstance();
        manager.attachAddonSessionBridge(() -> bridgeSessionStarted(newBridge), newBridge::onSessionStopping);
        manager.attachCaptureSessionResetHook(this::resetCaptureChains);
    }

    void resetCaptureChains() {
        for (CaptureRegistrationBundle bundle : captureBundles) {
            for (ChainCaptureFilter chainFilter : bundle.chainFilters()) {
                chainFilter.reset();
            }
        }
    }

    private static void bridgeSessionStarted(AddonSessionBridge bridge) {
        VoiceSourceManager sourceManager = VoiceClientManager.getInstance()
            .getVoiceSourceManager();
        if (sourceManager == null) return;
        bridge.onSessionStarted(new PlaybackManagerSessionTarget(sourceManager.getPlaybackManager()));
    }

    void bridgeForTests(AddonSessionBridge bridge) {
        this.bridge = bridge;
    }

    void addAudioBundle(AudioRegistrationBundle bundle) {
        audioBundles.add(Objects.requireNonNull(bundle, "bundle"));
        AddonSessionBridge liveBridge = bridge;
        if (liveBridge != null) liveBridge.onAudioBundleAdded(bundle);
    }

    void removeAudioBundle(AudioRegistrationBundle bundle) {
        audioBundles.remove(bundle);
        AddonSessionBridge liveBridge = bridge;
        if (liveBridge != null) liveBridge.onAudioBundleRemoved(bundle);
    }

    void addCaptureBundle(CaptureRegistrationBundle bundle) {
        captureBundles.add(Objects.requireNonNull(bundle, "bundle"));
        AddonSessionBridge liveBridge = bridge;
        if (liveBridge != null) liveBridge.onCaptureBundleAdded(bundle);
    }

    void removeCaptureBundle(CaptureRegistrationBundle bundle) {
        captureBundles.remove(bundle);
        AddonSessionBridge liveBridge = bridge;
        if (liveBridge != null) liveBridge.onCaptureBundleRemoved(bundle);
    }

    List<AudioRegistrationBundle> audioBundlesView() {
        return Collections.unmodifiableList(audioBundles);
    }

    List<CaptureRegistrationBundle> captureBundlesView() {
        return Collections.unmodifiableList(captureBundles);
    }

    int effectiveAuxiliarySends() {
        int max = 0;
        for (AudioRegistrationBundle bundle : audioBundles) {
            max = Math.max(max, bundle.auxiliarySends());
        }
        return max;
    }

    public List<IVoiceAddon> addonsView() {
        List<IVoiceAddon> view = new ArrayList<>(addons.values());
        view.sort(Comparator.comparing(IVoiceAddon::name, String.CASE_INSENSITIVE_ORDER));
        return view;
    }

    static String validateAddonName(String addonName) {
        Objects.requireNonNull(addonName, "addonName");
        if (addonName.trim()
            .isEmpty()) throw new IllegalArgumentException("addonName must not be blank");
        return addonName;
    }

    private static final class PlaybackManagerSessionTarget implements AddonSessionBridge.PlaybackSessionTarget {

        private final PlaybackManager playback;

        PlaybackManagerSessionTarget(PlaybackManager playback) {
            this.playback = playback;
        }

        @Override
        public Object attachListener(String addonName, IAudioLifecycleListener listener) {
            return playback.attachAddonListener(addonName, listener);
        }

        @Override
        public void detachListener(Object handle) {
            playback.detachAddonListener(handle);
        }

        @Override
        public Object attachPlaybackFilter(String addonName, IPlaybackFrameFilter filter) {
            return playback.attachAddonPlaybackFilter(addonName, filter);
        }

        @Override
        public void detachPlaybackFilter(Object handle) {
            playback.detachAddonPlaybackFilter(handle);
        }

        @Override
        public void updateAuxiliarySends(int effective) {
            playback.updateAuxiliarySends(effective);
        }
    }

    private static final class VoiceClientCaptureTarget implements AddonSessionBridge.CaptureTarget {

        @Override
        public Object attachCaptureFilter(String addonName, ICapturePcmFilter filter) {
            return VoiceClientManager.getInstance()
                .attachAddonCaptureFilter(addonName, filter);
        }

        @Override
        public void detachCaptureFilter(Object handle) {
            VoiceClientManager.getInstance()
                .detachAddonCaptureFilter(handle);
        }
    }
}
