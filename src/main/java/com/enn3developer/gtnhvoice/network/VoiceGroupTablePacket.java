package com.enn3developer.gtnhvoice.network;

import java.util.LinkedHashMap;
import java.util.Map;

import cpw.mods.fml.common.network.ByteBufUtils;
import cpw.mods.fml.common.network.simpleimpl.IMessage;
import io.netty.buffer.ByteBuf;

/** S-&gt;C full-replace sync of the wire group ID to {@link GroupNames} table. */
public class VoiceGroupTablePacket implements IMessage {

    private static final int MIN_ENTRY_BYTES = 5;

    private byte protocolVersion;
    private Map<Short, GroupNames> groupTable = new LinkedHashMap<>();

    public VoiceGroupTablePacket() {}

    public VoiceGroupTablePacket(byte protocolVersion, Map<Short, GroupNames> groupTable) {
        this.protocolVersion = protocolVersion;
        this.groupTable = groupTable;
    }

    public byte getProtocolVersion() {
        return protocolVersion;
    }

    public Map<Short, GroupNames> getGroupTable() {
        return groupTable;
    }

    @Override
    public void fromBytes(ByteBuf buf) {
        protocolVersion = buf.readByte();
        int count = buf.readShort();
        if (count < 0 || count > buf.readableBytes() / MIN_ENTRY_BYTES) {
            throw new IllegalArgumentException("Invalid group table count: " + count);
        }
        Map<Short, GroupNames> table = new LinkedHashMap<>(count);
        for (int i = 0; i < count; i++) {
            short id = buf.readShort();
            String name = ByteBufUtils.readUTF8String(buf);
            String displayName = ByteBufUtils.readUTF8String(buf);
            String displayComponentJson = ByteBufUtils.readUTF8String(buf);
            GroupNames names = new GroupNames(
                name,
                displayName,
                displayComponentJson.isEmpty() ? null : displayComponentJson);
            if (table.putIfAbsent(id, names) != null) {
                throw new IllegalArgumentException("Duplicate group id in table: " + id);
            }
        }
        groupTable = table;
    }

    @Override
    public void toBytes(ByteBuf buf) {
        buf.writeByte(protocolVersion);
        buf.writeShort(groupTable.size());
        for (Map.Entry<Short, GroupNames> entry : groupTable.entrySet()) {
            GroupNames names = entry.getValue();
            buf.writeShort(entry.getKey());
            ByteBufUtils.writeUTF8String(buf, names.name());
            ByteBufUtils.writeUTF8String(buf, names.displayName());
            String json = names.displayComponentJson();
            ByteBufUtils.writeUTF8String(buf, json == null ? "" : json);
        }
    }
}
