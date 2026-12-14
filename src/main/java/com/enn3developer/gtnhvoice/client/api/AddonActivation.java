package com.enn3developer.gtnhvoice.client.api;

import java.util.UUID;

import com.enn3developer.gtnhvoice.api.client.IAddonActivation;
import com.enn3developer.gtnhvoice.client.KeyedActivations;
import com.enn3developer.gtnhvoice.client.VoiceClientManager;

final class AddonActivation implements IAddonActivation {

    private final UUID id;
    private final KeyedActivations keyedActivations;

    AddonActivation(UUID id, KeyedActivations keyedActivations) {
        this.id = id;
        this.keyedActivations = keyedActivations;
    }

    @Override
    public UUID id() {
        return id;
    }

    @Override
    public void setKeyed(boolean keyed) {
        if (keyed) {
            keyedActivations.key(id);
        } else {
            keyedActivations.unkey(id);
        }
    }

    @Override
    public boolean isKeyed() {
        return keyedActivations.isKeyed(id);
    }

    @Override
    public boolean isTransmitting() {
        return isKeyed() && VoiceClientManager.getInstance()
            .isTransmittingAs(id);
    }
}
