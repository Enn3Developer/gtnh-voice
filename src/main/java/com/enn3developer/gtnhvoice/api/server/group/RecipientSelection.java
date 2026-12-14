package com.enn3developer.gtnhvoice.api.server.group;

import java.util.UUID;
import java.util.function.Predicate;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import com.enn3developer.gtnhvoice.api.server.IVoiceSession;
import com.enn3developer.gtnhvoice.api.server.PlayerSnapshot;
import com.enn3developer.gtnhvoice.api.server.SourceState;

/**
 * Fluent recipient selection for one routed audio frame, created only by
 * {@link RoutingContext#getAllSessions()}/{@link RoutingContext#getSessionsForGroup()}. Filters compose into a
 * single predicate and the session source is iterated exactly once, inside {@link #send} - no intermediate lists,
 * since this runs per audio frame on the UDP/Netty thread (see {@link IGroup#route} for the threading contract).
 * <p>
 * Single-use, and enforced: chain filters, terminate with {@link #send}, and never let the selection escape the
 * {@link IGroup#route} call it was created in - it captures the per-frame context. Any filter or {@link #send}
 * after the terminal {@link #send} throws {@link IllegalStateException}, so an accidental double-send fails
 * loudly instead of silently duplicating every frame on the wire.
 */
public final class RecipientSelection {

    private final RoutingContext context;
    private final boolean groupOnly;
    private boolean excludeSelf;
    private boolean excludeNoAddress;
    private boolean matchNone;
    private boolean hasDimensionFilter;
    private int requiredDimension;
    private boolean hasCutoff;
    private double cutoffX;
    private double cutoffY;
    private double cutoffZ;
    private double cutoffRadiusSq;
    private Predicate<IVoiceSession> customPredicate;
    private PlayerSnapshot cachedSpeakerPos;
    private boolean speakerPosResolved;
    private boolean consumed;

    RecipientSelection(@NotNull RoutingContext context) {
        this(context, false);
    }

    RecipientSelection(@NotNull RoutingContext context, boolean groupOnly) {
        this.context = context;
        this.groupOnly = groupOnly;
    }

    /** Drops the speaker themselves. Works whether or not the speaker has a position snapshot. */
    public RecipientSelection excludeSelf() {
        requireNotConsumed();
        this.excludeSelf = true;
        return this;
    }

    /** Drops sessions with no UDP address yet. Works whether or not the speaker has a position snapshot. */
    public RecipientSelection excludeNoAddress() {
        requireNotConsumed();
        this.excludeNoAddress = true;
        return this;
    }

    /**
     * Drops recipients without a position snapshot or in a different dimension than the speaker. When the
     * speaker has no snapshot, EVERYONE is dropped - positional routing is meaningless without one.
     */
    public RecipientSelection sameDimension() {
        requireNotConsumed();
        PlayerSnapshot speakerPos = speakerSnapshot();
        if (speakerPos == null) {
            this.matchNone = true;
            return this;
        }
        this.hasDimensionFilter = true;
        this.requiredDimension = speakerPos.getDimensionId();
        return this;
    }

    /**
     * Drops recipients without a position snapshot, in a different dimension than the speaker, or farther than
     * {@code cutoff} blocks from the speaker (exactly-at-cutoff is kept). Dimension-aware by definition, like
     * every distance filter: cross-dimension Euclidean distance selects nothing legitimate. When the speaker has
     * no snapshot, EVERYONE is dropped - positional routing is meaningless without one.
     */
    public RecipientSelection cutoffDistance(double cutoff) {
        requireNotConsumed();
        PlayerSnapshot speakerPos = speakerSnapshot();
        if (speakerPos == null) {
            this.matchNone = true;
            return this;
        }
        double radiusSq = cutoff * cutoff;
        this.hasDimensionFilter = true;
        this.requiredDimension = speakerPos.getDimensionId();
        if (!this.hasCutoff || radiusSq < this.cutoffRadiusSq) {
            this.hasCutoff = true;
            this.cutoffX = speakerPos.getX();
            this.cutoffY = speakerPos.getY();
            this.cutoffZ = speakerPos.getZ();
            this.cutoffRadiusSq = radiusSq;
        }
        return this;
    }

    /**
     * Escape hatch for custom rules: keeps only sessions matching {@code recipientFilter}. The predicate runs on
     * the UDP/Netty thread and must obey the {@link IGroup#route} contract - read-only, non-blocking, no world
     * state. Works whether or not the speaker has a position snapshot.
     */
    public RecipientSelection filter(@NotNull Predicate<IVoiceSession> recipientFilter) {
        requireNotConsumed();
        this.customPredicate = this.customPredicate == null ? recipientFilter : this.customPredicate.and(recipientFilter);
        return this;
    }

    /**
     * Terminal: sends the context's audio frame to each remaining session via {@link RoutingContext#sendTo},
     * stamped with {@code sourceState} (see {@link SourceState}) and the speaker's coordinates. Speaker
     * coordinates come from the speaker's position snapshot, or (0, 0, 0) when absent - send() itself never
     * drops recipients over a missing speaker snapshot. Consumes the selection: a second send() (or any further
     * filter) throws {@link IllegalStateException}.
     */
    public void send(byte sourceState) {
        requireNotConsumed();
        consumed = true;
        if (matchNone) return;

        PlayerSnapshot speakerPos = speakerSnapshot();
        double x = speakerPos == null ? 0 : speakerPos.getX();
        double y = speakerPos == null ? 0 : speakerPos.getY();
        double z = speakerPos == null ? 0 : speakerPos.getZ();
        UUID speakerUuid = excludeSelf ? context.getSpeakerSession()
            .getPlayerUuid() : null;
        java.util.Map<UUID, PlayerSnapshot> positions = hasDimensionFilter ? context.getPositionSnapshot() : null;

        for (IVoiceSession session : context.getSessionsByPlayerUuid()
            .values()) {
            UUID recipientUuid = session.getPlayerUuid();
            if (excludeSelf && recipientUuid.equals(speakerUuid)) continue;
            if (excludeNoAddress && !session.hasUdpAddress()) continue;
            if (groupOnly && !context.isCurrentGroupMember(recipientUuid)) continue;
            if (hasDimensionFilter) {
                PlayerSnapshot recipientPos = positions.get(recipientUuid);
                if (recipientPos == null || recipientPos.getDimensionId() != requiredDimension) continue;
                if (hasCutoff) {
                    double dx = recipientPos.getX() - cutoffX;
                    double dy = recipientPos.getY() - cutoffY;
                    double dz = recipientPos.getZ() - cutoffZ;
                    if (dx * dx + dy * dy + dz * dz > cutoffRadiusSq) continue;
                }
            }
            if (customPredicate != null && !customPredicate.test(session)) continue;

            context.sendTo(session, sourceState, x, y, z);
        }
    }

    private void requireNotConsumed() {
        if (consumed) throw new IllegalStateException(
            "RecipientSelection is single-use and was already sent - build a fresh one from the RoutingContext");
    }

    private @Nullable PlayerSnapshot speakerSnapshot() {
        if (!speakerPosResolved) {
            cachedSpeakerPos = context.getPositionSnapshot()
                .get(
                    context.getSpeakerSession()
                        .getPlayerUuid());
            speakerPosResolved = true;
        }
        return cachedSpeakerPos;
    }
}
