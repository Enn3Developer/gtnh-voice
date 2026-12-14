package com.enn3developer.gtnhvoice.client.api;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import com.enn3developer.gtnhvoice.api.client.IAddonActivation;
import com.enn3developer.gtnhvoice.api.client.IAddonSourceBuilder;
import com.enn3developer.gtnhvoice.api.client.IAudioRegistrationBuilder;
import com.enn3developer.gtnhvoice.api.client.ICaptureRegistrationBuilder;
import com.enn3developer.gtnhvoice.api.client.ISourceMetadata;
import com.enn3developer.gtnhvoice.api.client.IVoiceAddon;
import com.enn3developer.gtnhvoice.api.server.ActivationIds;
import com.enn3developer.gtnhvoice.client.VoiceClientManager;
import com.enn3developer.gtnhvoice.client.playback.PlaybackManager;
import com.enn3developer.gtnhvoice.client.source.VoiceSourceManager;

final class VoiceAddon implements IVoiceAddon {

    private final ClientApiBackend backend;
    private final String name;
    private final @Nullable String description;
    private final ConcurrentMap<String, IAddonActivation> activations = new ConcurrentHashMap<>();

    VoiceAddon(ClientApiBackend backend, String name, @Nullable String description) {
        this.backend = backend;
        this.name = name;
        this.description = description;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public Optional<String> description() {
        return Optional.ofNullable(description);
    }

    @Override
    public IAudioRegistrationBuilder audio() {
        return new AudioRegistrationBuilder(backend, name);
    }

    @Override
    public ICaptureRegistrationBuilder capture() {
        return new CaptureRegistrationBuilder(backend, name);
    }

    @Override
    public IAddonSourceBuilder source() {
        return new AddonSourceBuilder(name);
    }

    @Override
    public IAddonActivation activation(@NotNull String name) {
        UUID id = ActivationIds.of(this.name, name);
        return activations.computeIfAbsent(name, n -> new AddonActivation(id, backend.keyedActivations()));
    }

    @Override
    public boolean runOnAudioThread(@NotNull Runnable command) {
        Objects.requireNonNull(command, "command");
        PlaybackManager playback = livePlaybackManager();
        return playback != null && playback.runOnAudioThread(command);
    }

    @Override
    public Optional<ISourceMetadata> sourceMetadata(@NotNull UUID sourceId) {
        Objects.requireNonNull(sourceId, "sourceId");
        PlaybackManager playback = livePlaybackManager();
        return playback == null ? Optional.empty() : playback.sourceMetadataFor(sourceId);
    }

    static @Nullable PlaybackManager livePlaybackManager() {
        VoiceSourceManager sourceManager = VoiceClientManager.getInstance()
            .getVoiceSourceManager();
        return sourceManager == null ? null : sourceManager.getPlaybackManager();
    }
}
