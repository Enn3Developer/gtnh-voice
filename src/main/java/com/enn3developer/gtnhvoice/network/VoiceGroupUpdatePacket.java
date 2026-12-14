package com.enn3developer.gtnhvoice.network;

import org.jetbrains.annotations.Nullable;

import cpw.mods.fml.common.network.ByteBufUtils;
import cpw.mods.fml.common.network.simpleimpl.IMessage;
import io.netty.buffer.ByteBuf;

/** S-&gt;C update of the receiving player's current top-priority voice group display name. */
public class VoiceGroupUpdatePacket implements IMessage {

    private byte protocolVersion;
    private String groupDisplayName;
    private String groupDisplayComponentJson;

    public VoiceGroupUpdatePacket() {}

    public VoiceGroupUpdatePacket(byte protocolVersion, String groupDisplayName) {
        this(protocolVersion, groupDisplayName, null);
    }

    public VoiceGroupUpdatePacket(byte protocolVersion, String groupDisplayName,
        @Nullable String groupDisplayComponentJson) {
        this.protocolVersion = protocolVersion;
        this.groupDisplayName = groupDisplayName;
        this.groupDisplayComponentJson = groupDisplayComponentJson;
    }

    public byte getProtocolVersion() {
        return protocolVersion;
    }

    public String getGroupDisplayName() {
        return groupDisplayName;
    }

    public @Nullable String getGroupDisplayComponentJson() {
        return groupDisplayComponentJson;
    }

    @Override
    public void fromBytes(ByteBuf buf) {
        protocolVersion = buf.readByte();
        groupDisplayName = ByteBufUtils.readUTF8String(buf);
        String json = ByteBufUtils.readUTF8String(buf);
        groupDisplayComponentJson = json.isEmpty() ? null : json;
    }

    @Override
    public void toBytes(ByteBuf buf) {
        buf.writeByte(protocolVersion);
        ByteBufUtils.writeUTF8String(buf, groupDisplayName);
        ByteBufUtils.writeUTF8String(buf, groupDisplayComponentJson == null ? "" : groupDisplayComponentJson);
    }
}
