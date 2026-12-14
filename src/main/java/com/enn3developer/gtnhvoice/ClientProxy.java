package com.enn3developer.gtnhvoice;

import com.enn3developer.gtnhvoice.client.ActivationGate;
import com.enn3developer.gtnhvoice.client.ClientConnectionEventHandler;
import com.enn3developer.gtnhvoice.client.MicMuteKeyHandler;
import com.enn3developer.gtnhvoice.client.VoiceClientManager;
import com.enn3developer.gtnhvoice.client.VoiceListenerTickHandler;
import com.enn3developer.gtnhvoice.client.api.ClientApiBackend;
import com.enn3developer.gtnhvoice.client.audio.AudioDeviceController;
import com.enn3developer.gtnhvoice.client.capture.CaptureManager;
import com.enn3developer.gtnhvoice.client.gui.VoiceSettingsKeyHandler;
import com.enn3developer.gtnhvoice.client.hud.VoiceHudRenderer;

import cpw.mods.fml.common.event.FMLPreInitializationEvent;

public class ClientProxy extends CommonProxy {

    private final CaptureManager captureManager = new CaptureManager();
    private final ActivationGate activationGate = new ActivationGate(
        ClientApiBackend.getInstance()
            .keyedActivations(),
        captureManager::isMuted);
    private final ClientConnectionEventHandler clientConnectionEventHandler = new ClientConnectionEventHandler();
    private final VoiceListenerTickHandler voiceListenerTickHandler = new VoiceListenerTickHandler();
    private final VoiceHudRenderer voiceHudRenderer = new VoiceHudRenderer();
    private final AudioDeviceController audioDeviceController = AudioDeviceController.getInstance();
    private final VoiceSettingsKeyHandler voiceSettingsKeyHandler = new VoiceSettingsKeyHandler();
    private final MicMuteKeyHandler micMuteKeyHandler = new MicMuteKeyHandler();

    @Override
    public void preInit(FMLPreInitializationEvent event) {
        super.preInit(event);

        activationGate.register();
        clientConnectionEventHandler.register();
        voiceListenerTickHandler.register();
        voiceHudRenderer.register();
        voiceSettingsKeyHandler.register();
        micMuteKeyHandler.register();

        VoiceClientManager.getInstance()
            .bindCaptureManager(captureManager);
        VoiceClientManager.getInstance()
            .bindActivationGate(activationGate);
        micMuteKeyHandler.bindCaptureManager(captureManager);

        ClientApiBackend.getInstance()
            .initSessionBridging();

        audioDeviceController.bindCaptureManager(captureManager);
        captureManager.setInputDevice(Config.getInputDeviceOrNull());
    }
}
