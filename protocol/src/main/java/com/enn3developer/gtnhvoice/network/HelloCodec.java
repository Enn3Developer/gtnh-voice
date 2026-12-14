package com.enn3developer.gtnhvoice.network;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInput;
import java.io.DataInputStream;
import java.io.DataOutput;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Netty-free wire codec for ClientHello and ServerHello control-channel bodies. */
public final class HelloCodec {

    public static final int MAX_UTF8_STRING_LENGTH = 8 * 1024;

    private HelloCodec() {}

    public static final class ClientHello {

        public final byte protocolVersion;
        public final String modVersion;
        public final byte[] publicKey;

        public ClientHello(byte protocolVersion, String modVersion, byte[] publicKey) {
            this.protocolVersion = protocolVersion;
            this.modVersion = modVersion;
            this.publicKey = publicKey;
        }
    }

    public static byte[] encodeClientHello(byte protocolVersion, String modVersion, byte[] publicKey) {
        ByteArrayOutputStream bos = new ByteArrayOutputStream(64);
        DataOutputStream out = new DataOutputStream(bos);
        try {
            out.writeByte(protocolVersion);
            writeUtf8String(out, modVersion);
            if (publicKey != null) out.write(publicKey);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bos.toByteArray();
    }

    public static ClientHello decodeClientHello(byte[] body) {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(body));
        try {
            byte protocolVersion = in.readByte();
            String modVersion = readUtf8String(in);
            byte[] publicKey = null;
            if (in.available() >= VoiceProtocol.X25519_PUBLIC_KEY_LENGTH) {
                publicKey = new byte[VoiceProtocol.X25519_PUBLIC_KEY_LENGTH];
                in.readFully(publicKey);
            }
            return new ClientHello(protocolVersion, modVersion, publicKey);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static final class ServerHello {

        public final byte protocolVersion;
        public final UUID sessionId;
        public final byte[] publicKey;
        public final String udpHost;
        public final int udpPort;
        public final int distance;
        public final byte opusMode;
        public final int frameSize;
        public final int sampleRate;
        public final int capabilityFlags;

        public ServerHello(byte protocolVersion, UUID sessionId, byte[] publicKey, String udpHost, int udpPort,
            int distance, byte opusMode, int frameSize, int sampleRate, int capabilityFlags) {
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
    }

    public static byte[] encodeServerHello(byte protocolVersion, UUID sessionId, byte[] publicKey, String udpHost,
        int udpPort, int distance, byte opusMode, int frameSize, int sampleRate, int capabilityFlags) {
        if (publicKey == null || publicKey.length != VoiceProtocol.X25519_PUBLIC_KEY_LENGTH) {
            throw new IllegalArgumentException(
                "ServerHello public key must be " + VoiceProtocol.X25519_PUBLIC_KEY_LENGTH + " bytes");
        }
        ByteArrayOutputStream bos = new ByteArrayOutputStream(96);
        DataOutputStream out = new DataOutputStream(bos);
        try {
            out.writeByte(protocolVersion);
            out.writeLong(sessionId.getMostSignificantBits());
            out.writeLong(sessionId.getLeastSignificantBits());
            out.write(publicKey);
            writeUtf8String(out, udpHost);
            out.writeInt(udpPort);
            out.writeInt(distance);
            out.writeByte(opusMode);
            out.writeInt(frameSize);
            out.writeInt(sampleRate);
            out.writeInt(capabilityFlags);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bos.toByteArray();
    }

    public static ServerHello decodeServerHello(byte[] body) {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(body));
        try {
            byte protocolVersion = in.readByte();
            UUID sessionId = new UUID(in.readLong(), in.readLong());
            byte[] publicKey = new byte[VoiceProtocol.X25519_PUBLIC_KEY_LENGTH];
            in.readFully(publicKey);
            String udpHost = readUtf8String(in);
            int udpPort = in.readInt();
            int distance = in.readInt();
            byte opusMode = in.readByte();
            int frameSize = in.readInt();
            int sampleRate = in.readInt();
            int capabilityFlags = in.readInt();
            return new ServerHello(protocolVersion, sessionId, publicKey, udpHost, udpPort, distance, opusMode,
                frameSize, sampleRate, capabilityFlags);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static void writeUtf8String(DataOutput out, String value) throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        writeVarInt(out, bytes.length);
        out.write(bytes);
    }

    public static String readUtf8String(DataInput in) throws IOException {
        int length = readVarInt(in);
        if (length < 0 || length > MAX_UTF8_STRING_LENGTH) {
            throw new IOException("UTF-8 string length out of range (max: " + MAX_UTF8_STRING_LENGTH
                + ", value: " + length + ")");
        }
        byte[] bytes = new byte[length];
        in.readFully(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    public static void writeVarInt(DataOutput out, int value) throws IOException {
        while ((value & ~0x7F) != 0) {
            out.writeByte((value & 0x7F) | 0x80);
            value >>>= 7;
        }
        out.writeByte(value);
    }

    public static int readVarInt(DataInput in) throws IOException {
        int value = 0;
        int position = 0;
        int b;
        do {
            b = in.readUnsignedByte();
            value |= (b & 0x7F) << position;
            position += 7;
            if (position > 35) throw new IOException("VarInt too big");
        } while ((b & 0x80) != 0);
        return value;
    }
}
