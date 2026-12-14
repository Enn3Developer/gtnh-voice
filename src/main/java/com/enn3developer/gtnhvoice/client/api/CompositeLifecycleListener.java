package com.enn3developer.gtnhvoice.client.api;

import java.util.List;
import java.util.UUID;

import com.enn3developer.gtnhvoice.api.client.IAudioLifecycleListener;

final class CompositeLifecycleListener implements IAudioLifecycleListener {

    private final List<IAudioLifecycleListener> parts;

    CompositeLifecycleListener(List<IAudioLifecycleListener> parts) {
        this.parts = parts;
    }

    @Override
    public void contextCreated(long deviceHandle) {
        for (IAudioLifecycleListener part : parts) part.contextCreated(deviceHandle);
    }

    @Override
    public void contextDestroying() {
        for (IAudioLifecycleListener part : parts) part.contextDestroying();
    }

    @Override
    public void sourceCreated(UUID sourceId, int sourceHandle) {
        for (IAudioLifecycleListener part : parts) part.sourceCreated(sourceId, sourceHandle);
    }

    @Override
    public void sourceDestroying(UUID sourceId, int sourceHandle) {
        for (IAudioLifecycleListener part : parts) part.sourceDestroying(sourceId, sourceHandle);
    }

    @Override
    public void audioTick() {
        for (IAudioLifecycleListener part : parts) part.audioTick();
    }
}
