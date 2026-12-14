package com.enn3developer.gtnhvoice.client.source;

import java.util.HashMap;
import java.util.Map;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import com.enn3developer.gtnhvoice.network.GroupNames;
import com.enn3developer.gtnhvoice.server.group.LocalGroup;

/** Client-side wire group ID to localized {@link GroupNames} lookup table. */
public final class GroupTable {

    public static final GroupNames LOCAL = new GroupNames(LocalGroup.NAME, LocalGroup.NAME);

    private volatile Map<Short, Entry> entriesById = Map.of();

    public void replace(@NotNull Map<Short, GroupNames> table) {
        Map<Short, Entry> entries = new HashMap<>(table.size());
        for (Map.Entry<Short, GroupNames> group : table.entrySet()) {
            GroupNames names = group.getValue();
            entries.put(
                group.getKey(),
                new Entry(names, GroupDisplayName.of(names.displayName(), names.displayComponentJson())));
        }
        entriesById = Map.copyOf(entries);
    }

    public void clear() {
        entriesById = Map.of();
    }

    public @Nullable GroupNames lookup(short groupId) {
        Entry entry = entriesById.get(groupId);
        return entry == null ? null : entry.names();
    }

    public @NotNull GroupNames resolve(short groupId) {
        GroupNames names = lookup(groupId);
        return names == null ? LOCAL : names;
    }

    @Override
    public String toString() {
        return entriesById.toString();
    }

    private static final class Entry {

        private final GroupNames sent;
        private final GroupDisplayName displayName;
        private volatile GroupNames cachedLocalized;

        Entry(GroupNames sent, GroupDisplayName displayName) {
            this.sent = sent;
            this.displayName = displayName;
        }

        GroupNames names() {
            if (sent.displayComponentJson() == null) return sent;
            String text = displayName.text();
            GroupNames cached = cachedLocalized;
            if (cached != null && cached.displayName()
                .equals(text)) return cached;
            GroupNames updated = new GroupNames(sent.name(), text);
            cachedLocalized = updated;
            return updated;
        }

        @Override
        public String toString() {
            return sent.name() + "=" + displayName.text();
        }
    }
}
