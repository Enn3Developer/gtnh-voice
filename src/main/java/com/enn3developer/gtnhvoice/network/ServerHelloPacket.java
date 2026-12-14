package com.enn3developer.gtnhvoice.network;

import java.util.UUID;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import io.netty.buffer.ByteBuf;

/** S-&gt;C handshake reply carrying the server's ephemeral X25519 key, session ID, and UDP config. */
public class ServerHelloPacket implements IMessage {

    private byte protocolVersion;
    private UUID sessionId;
    private byte[] publicKey;
    private String udpHost;
    private int udpPort;
    private int distance;
    private byte opusMode;
    private int frameSize;
    private int sampleRate;
    private int capabilityFlags;

    public ServerHelloPacket() {}

    public ServerHelloPacket(byte protocolVersion, UUID sessionId, byte[] publicKey, String udpHost, int udpPort,
        int distance, byte opusMode, int frameSize, int sampleRate, int capabilityFlags) {
        if (publicKey == null || publicKey.length != VoiceProtocol.X25519_PUBLIC_KEY_LENGTH) {
            throw new IllegalArgumentException(
                "ServerHello public key must be " + VoiceProtocol.X25519_PUBLIC_KEY_LENGTH + " bytes");
        }
        this.protocolVersion = protocolVersion;
        this.sessionId = sessionId;
        this.publicKey = publicKey;
        this.udpHost = udpHost;
        this.udpPort = udpPort;
        this.distance = distance;
        this.opusMode = opusMode;
        this.frameSize = frameSize;
        this.sampleRate = sampleRate;
        this.capabilityFlags = capabilityFlags;
    }

    public byte getProtocolVersion() {
        return protocolVersion;
    }

    public UUID getSessionId() {
        return sessionId;
    }

    public byte[] getPublicKey() {
        return publicKey;
    }

    public String getUdpHost() {
        return udpHost;
    }

    public int getUdpPort() {
        return udpPort;
    }

    public int getDistance() {
        return distance;
    }

    public byte getOpusMode() {
        return opusMode;
    }

    public int getFrameSize() {
        return frameSize;
    }

    public int getSampleRate() {
        return sampleRate;
    }

    public int getCapabilityFlags() {
        return capabilityFlags;
    }

    @Override
    public void fromBytes(ByteBuf buf) {
        byte[] body = new byte[buf.readableBytes()];
        buf.readBytes(body);
        HelloCodec.ServerHello decoded = HelloCodec.decodeServerHello(body);
        protocolVersion = decoded.protocolVersion;
        sessionId = decoded.sessionId;
        publicKey = decoded.publicKey;
        udpHost = decoded.udpHost;
        udpPort = decoded.udpPort;
        distance = decoded.distance;
        opusMode = decoded.opusMode;
        frameSize = decoded.frameSize;
        sampleRate = decoded.sampleRate;
        capabilityFlags = decoded.capabilityFlags;
    }

    @Override
    public void toBytes(ByteBuf buf) {
        buf.writeBytes(
            HelloCodec.encodeServerHello(
                protocolVersion,
                sessionId,
                publicKey,
                udpHost,
                udpPort,
                distance,
                opusMode,
                frameSize,
                sampleRate,
                capabilityFlags));
    }
}
