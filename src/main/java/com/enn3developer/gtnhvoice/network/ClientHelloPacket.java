package com.enn3developer.gtnhvoice.network;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import io.netty.buffer.ByteBuf;

/** C-&gt;S handshake initiation carrying protocol version, mod version, and ephemeral X25519 public key. */
public class ClientHelloPacket implements IMessage {

    private byte protocolVersion;
    private String modVersion;
    private byte[] publicKey;

    public ClientHelloPacket() {}

    public ClientHelloPacket(byte protocolVersion, String modVersion, byte[] publicKey) {
        this.protocolVersion = protocolVersion;
        this.modVersion = modVersion;
        this.publicKey = publicKey;
    }

    public byte getProtocolVersion() {
        return protocolVersion;
    }

    public String getModVersion() {
        return modVersion;
    }

    public byte[] getPublicKey() {
        return publicKey;
    }

    @Override
    public void fromBytes(ByteBuf buf) {
        byte[] body = new byte[buf.readableBytes()];
        buf.readBytes(body);
        HelloCodec.ClientHello decoded = HelloCodec.decodeClientHello(body);
        protocolVersion = decoded.protocolVersion;
        modVersion = decoded.modVersion;
        publicKey = decoded.publicKey;
    }

    @Override
    public void toBytes(ByteBuf buf) {
        buf.writeBytes(HelloCodec.encodeClientHello(protocolVersion, modVersion, publicKey));
    }
}
