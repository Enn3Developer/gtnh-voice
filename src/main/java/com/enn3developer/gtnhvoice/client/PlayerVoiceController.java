package com.enn3developer.gtnhvoice.client;

import java.util.UUID;

import org.jetbrains.annotations.Nullable;

import com.enn3developer.gtnhvoice.client.playback.PlaybackManager;
import com.enn3developer.gtnhvoice.client.source.VoiceSourceManager;

/** Persists and live-applies per-player volume/mute settings for the Players GUI. */
public final class PlayerVoiceController {

    private static final PlayerVoiceController INSTANCE = new PlayerVoiceController();

    public static PlayerVoiceController getInstance() {
        return INSTANCE;
    }

    private PlayerVoiceController() {}

    public float getVolume(UUID uuid) {
        return PlayerVoiceSettings.getInstance()
            .getVolume(uuid);
    }

    public boolean isMuted(UUID uuid) {
        return PlayerVoiceSettings.getInstance()
            .isMuted(uuid);
    }

    public void setVolume(UUID uuid, float volume) {
        PlayerVoiceSettings.getInstance()
            .setVolume(uuid, volume);

        PlaybackManager playbackManager = currentPlaybackManager();
        if (playbackManager != null) {
            playbackManager.setGain(
                uuid,
                PlayerVoiceSettings.getInstance()
                    .getVolume(uuid));
        }
    }

    public void setMuted(UUID uuid, boolean value) {
        PlayerVoiceSettings.getInstance()
            .setMuted(uuid, value);
    }

    private @Nullable PlaybackManager currentPlaybackManager() {
        VoiceSourceManager sourceManager = VoiceClientManager.getInstance()
            .getVoiceSourceManager();
        return sourceManager == null ? null : sourceManager.getPlaybackManager();
    }
}
