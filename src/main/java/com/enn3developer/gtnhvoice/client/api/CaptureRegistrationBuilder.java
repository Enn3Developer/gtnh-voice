package com.enn3developer.gtnhvoice.client.api;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

import org.jetbrains.annotations.NotNull;

import com.enn3developer.gtnhvoice.api.client.ICapturePcmFilter;
import com.enn3developer.gtnhvoice.api.client.ICaptureRegistrationBuilder;
import com.enn3developer.gtnhvoice.api.client.IPcmChain;
import com.enn3developer.gtnhvoice.api.client.IRegistration;

final class CaptureRegistrationBuilder implements ICaptureRegistrationBuilder {

    private final ClientApiBackend backend;
    private final String addonName;
    private final List<ICapturePcmFilter> filters = new ArrayList<>();
    private final List<ChainCaptureFilter> chainFilters = new ArrayList<>();
    private boolean initiallyEnabled = true;
    private boolean consumed;

    CaptureRegistrationBuilder(ClientApiBackend backend, String addonName) {
        this.backend = backend;
        this.addonName = addonName;
    }

    @Override
    public ICaptureRegistrationBuilder filter(@NotNull ICapturePcmFilter filter) {
        requireNotConsumed();
        filters.add(Objects.requireNonNull(filter, "filter"));
        return this;
    }

    @Override
    public ICaptureRegistrationBuilder chain(@NotNull Consumer<IPcmChain> spec) {
        requireNotConsumed();
        Objects.requireNonNull(spec, "spec");
        PcmChainRecorder recorder = PcmChainRecorder.forCapture();
        spec.accept(recorder);
        ChainCaptureFilter chainFilter = new ChainCaptureFilter(recorder.compile());
        filters.add(chainFilter);
        chainFilters.add(chainFilter);
        return this;
    }

    @Override
    public ICaptureRegistrationBuilder initiallyEnabled(boolean enabled) {
        requireNotConsumed();
        initiallyEnabled = enabled;
        return this;
    }

    @Override
    public IRegistration done() {
        requireNotConsumed();
        if (filters.isEmpty()) {
            throw new IllegalStateException("empty registration for '" + addonName + "': add a filter before done()");
        }
        consumed = true;

        FilterGate gate = new FilterGate(initiallyEnabled);
        CaptureRegistrationBundle bundle = new CaptureRegistrationBundle(
            addonName,
            List.copyOf(filters),
            List.copyOf(chainFilters),
            gate);
        backend.addCaptureBundle(bundle);
        return new Registration(gate, () -> backend.removeCaptureBundle(bundle));
    }

    private void requireNotConsumed() {
        if (consumed) {
            throw new IllegalStateException(
                "registration builder for '" + addonName + "' is single-use and was already done() - open a new one");
        }
    }
}
