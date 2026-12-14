package com.enn3developer.gtnhvoice.client.api;

import java.util.concurrent.atomic.AtomicBoolean;

import com.enn3developer.gtnhvoice.api.client.IRegistration;

final class Registration implements IRegistration {

    private final AtomicBoolean unregistered = new AtomicBoolean();
    private final FilterGate gate;
    private final Runnable removal;

    Registration(FilterGate gate, Runnable removal) {
        this.gate = gate;
        this.removal = removal;
    }

    @Override
    public void unregister() {
        if (!unregistered.compareAndSet(false, true)) return;
        removal.run();
    }

    @Override
    public void setFilterEnabled(boolean enabled) {
        if (unregistered.get()) return;
        gate.setEnabled(enabled);
    }

    @Override
    public boolean isFilterEnabled() {
        return !unregistered.get() && gate.isEnabled();
    }
}
