package com.enn3developer.gtnhvoice.server.group;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;

import net.minecraft.util.IChatComponent;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import com.enn3developer.gtnhvoice.GtnhVoice;
import com.enn3developer.gtnhvoice.api.server.group.IGroup;
import com.enn3developer.gtnhvoice.api.server.group.IGroupManager;
import com.enn3developer.gtnhvoice.core.api.util.LogThrottle;
import com.enn3developer.gtnhvoice.network.GroupNames;

/**
 * {@link IGroupManager} implementation maintaining priority-sorted immutable per-player group snapshots,
 * reverse membership lookup, and session-scoped wire IDs (0 = local, 1 = global, 2+ = registered).
 */
public final class GroupManager implements IGroupManager {

    public static final short LOCAL_GROUP_ID = 0;
    public static final short GLOBAL_GROUP_ID = 1;
    private static final short FIRST_REGISTERED_GROUP_ID = 2;

    private static final long DISPLAY_COMPONENT_WARN_THROTTLE_MILLIS = 5000;
    private static final AtomicLong lastDisplayComponentWarnMillis = new AtomicLong();

    public static final Comparator<IGroup> ROUTING_ORDER = Comparator.comparingInt(IGroup::priority)
        .reversed()
        .thenComparing(IGroup::getName);

    private final IGroup localGroup = new LocalGroup();
    private final IGroup globalGroup = new GlobalGroup();
    private final List<IGroup> localOnly;

    private final Map<UUID, List<IGroup>> groupsByPlayer = new ConcurrentHashMap<>();
    private final Map<String, Set<UUID>> membersByGroupName = new ConcurrentHashMap<>();
    private final Map<String, IGroup> registeredGroups = new ConcurrentHashMap<>();
    private final Map<String, Short> groupIdsByName = new ConcurrentHashMap<>();
    private short nextGroupId = FIRST_REGISTERED_GROUP_ID;
    private final BiConsumer<UUID, List<IGroup>> membershipListener;
    private final Runnable groupTableListener;

    public GroupManager(@NotNull BiConsumer<UUID, List<IGroup>> membershipListener,
        @NotNull Runnable groupTableListener) {
        this.membershipListener = membershipListener;
        this.groupTableListener = groupTableListener;
        this.localOnly = Collections.singletonList(localGroup);
        groupIdsByName.put(localGroup.getName(), LOCAL_GROUP_ID);
        groupIdsByName.put(globalGroup.getName(), GLOBAL_GROUP_ID);
    }

    @Override
    public @NotNull List<IGroup> groupsOf(@NotNull UUID playerUuid) {
        return groupsByPlayer.getOrDefault(playerUuid, localOnly);
    }

    @Override
    public @Nullable IGroup byName(@NotNull String name) {
        if (name.equals(localGroup.getName())) return localGroup;
        if (name.equals(globalGroup.getName())) return globalGroup;
        return registeredGroups.get(name);
    }

    @Override
    public void registerGroup(@NotNull IGroup group) {
        String name = group.getName();
        if (name.equals(localGroup.getName()) || name.equals(globalGroup.getName())) {
            throw new IllegalArgumentException("Group name '" + name + "' is reserved for a built-in group");
        }
        if (registeredGroups.putIfAbsent(name, group) != null) {
            throw new IllegalArgumentException("A group named '" + name + "' is already registered");
        }
        groupIdsByName.put(name, nextGroupId++);
        groupTableListener.run();
    }

    @Override
    public void join(@NotNull UUID playerUuid, @NotNull IGroup group) {
        rejectLocal(group, "join");
        List<IGroup> current = groupsOf(playerUuid);
        if (current.contains(group)) return;

        List<IGroup> updated = new ArrayList<>(current.size() + 1);
        updated.addAll(current);
        updated.remove(localGroup);
        updated.add(group);
        publishMembership(playerUuid, updated);
        membersFor(group).add(playerUuid);
        membershipListener.accept(playerUuid, groupsOf(playerUuid));
    }

    @Override
    public void leave(@NotNull UUID playerUuid, @NotNull IGroup group) {
        rejectLocal(group, "leave");
        List<IGroup> current = groupsOf(playerUuid);
        if (!current.contains(group)) return;

        List<IGroup> updated = new ArrayList<>(current);
        updated.remove(group);
        updated.remove(localGroup);
        publishMembership(playerUuid, updated);
        membersFor(group).remove(playerUuid);
        membershipListener.accept(playerUuid, groupsOf(playerUuid));
    }

    @Override
    public @NotNull Set<UUID> membersOf(@NotNull IGroup group) {
        Set<UUID> members = membersByGroupName.get(group.getName());
        return members == null ? Collections.emptySet() : Collections.unmodifiableSet(members);
    }

    /** Zero-allocation membership check for the server UDP routing hot path. */
    public boolean isMember(@NotNull UUID playerUuid, @NotNull IGroup group) {
        Set<UUID> members = membersByGroupName.get(group.getName());
        return members != null && members.contains(playerUuid);
    }

    private void publishMembership(@NotNull UUID playerUuid, @NotNull List<IGroup> explicitGroups) {
        if (explicitGroups.isEmpty()) {
            groupsByPlayer.remove(playerUuid);
            return;
        }
        explicitGroups.sort(ROUTING_ORDER);
        explicitGroups.add(localGroup);
        groupsByPlayer.put(playerUuid, Collections.unmodifiableList(explicitGroups));
    }

    private Set<UUID> membersFor(@NotNull IGroup group) {
        return membersByGroupName.computeIfAbsent(group.getName(), name -> ConcurrentHashMap.newKeySet());
    }

    private static void rejectLocal(@NotNull IGroup group, String verb) {
        if (LocalGroup.NAME.equals(group.getName())) {
            throw new IllegalArgumentException("Cannot " + verb + " the built-in local group: it is implicit");
        }
    }

    public short groupIdOf(@NotNull IGroup group) {
        Short id = groupIdsByName.get(group.getName());
        return id == null ? LOCAL_GROUP_ID : id;
    }

    public Map<Short, GroupNames> groupTableView() {
        Map<Short, GroupNames> table = new TreeMap<>();
        table.put(LOCAL_GROUP_ID, namesOf(localGroup));
        table.put(GLOBAL_GROUP_ID, namesOf(globalGroup));
        for (Map.Entry<String, IGroup> entry : registeredGroups.entrySet()) {
            Short id = groupIdsByName.get(entry.getKey());
            if (id != null) table.put(id, namesOf(entry.getValue()));
        }
        return table;
    }

    public static GroupNames namesOf(@NotNull IGroup group) {
        return new GroupNames(group.getName(), group.getDisplayName(), displayComponentJson(group));
    }

    private static @Nullable String displayComponentJson(@NotNull IGroup group) {
        try {
            IChatComponent component = group.getDisplayComponent();
            if (component == null) return null;

            String json = IChatComponent.Serializer.func_150696_a(component);
            if (json.getBytes(StandardCharsets.UTF_8).length <= GroupNames.MAX_DISPLAY_COMPONENT_JSON_BYTES) {
                return json;
            }
            warnDisplayComponentLeftOut(
                group,
                "its JSON is longer than " + GroupNames.MAX_DISPLAY_COMPONENT_JSON_BYTES + " bytes",
                null);
        } catch (RuntimeException e) {
            warnDisplayComponentLeftOut(group, "it failed", e);
        }
        return null;
    }

    private static void warnDisplayComponentLeftOut(@NotNull IGroup group, @NotNull String why,
        @Nullable RuntimeException cause) {
        if (!LogThrottle.shouldLog(lastDisplayComponentWarnMillis, DISPLAY_COMPONENT_WARN_THROTTLE_MILLIS)) return;
        GtnhVoice.LOG.warn(
            "Leaving out the display component of voice group '{}' because {}; its clients show '{}' instead",
            group.getName(),
            why,
            group.getDisplayName(),
            cause);
    }

    public void onPlayerRemoved(@NotNull UUID playerUuid) {
        List<IGroup> memberships = groupsByPlayer.remove(playerUuid);
        for (Set<UUID> members : membersByGroupName.values()) {
            members.remove(playerUuid);
        }
        if (memberships != null) {
            for (IGroup group : memberships) {
                group.onPlayerRemoved(playerUuid);
            }
        }
        localGroup.onPlayerRemoved(playerUuid);
        globalGroup.onPlayerRemoved(playerUuid);
        for (IGroup group : registeredGroups.values()) {
            if (memberships != null && memberships.contains(group)) continue;
            group.onPlayerRemoved(playerUuid);
        }
    }

    public void clear() {
        for (List<IGroup> memberships : groupsByPlayer.values()) {
            for (IGroup group : memberships) {
                group.clear();
            }
        }
        groupsByPlayer.clear();
        membersByGroupName.clear();
        for (IGroup group : registeredGroups.values()) {
            group.clear();
        }
        registeredGroups.clear();
        groupIdsByName.keySet()
            .removeIf(name -> !name.equals(localGroup.getName()) && !name.equals(globalGroup.getName()));
        nextGroupId = FIRST_REGISTERED_GROUP_ID;
        localGroup.clear();
        globalGroup.clear();
    }
}
