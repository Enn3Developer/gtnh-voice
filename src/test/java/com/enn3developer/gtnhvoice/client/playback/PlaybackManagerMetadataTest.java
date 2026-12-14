package com.enn3developer.gtnhvoice.client.playback;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

/**
 * Exercises {@link PlaybackManager#sourceMetadata} against the documented contract. State is seeded directly
 * through the package-private {@code *View()} accessors rather than {@code createSource}, whose
 * {@code isPlaying()} guard would demand a live playback thread (and thus an AL device) - the same seeding
 * trick {@link PlaybackLifecycleListenerTest} uses on {@code PlaybackThread.sourceChannels}.
 */
class PlaybackManagerMetadataTest {

    private static final UUID SOURCE_A = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID SOURCE_B = UUID.fromString("00000000-0000-0000-0000-00000000000b");

    private static PlaybackManager managerWithSource(UUID sourceId, double x, double y, double z,
        boolean positional) {
        PlaybackManager manager = new PlaybackManager();
        PlaybackManager.SourceState state = new PlaybackManager.SourceState(50, 1f);
        state.x = x;
        state.y = y;
        state.z = z;
        state.positional = positional;
        manager.sourcesView()
            .put(sourceId, state);
        return manager;
    }

    @Test
    void knownSourceReturnsLatestPositionAndMode() {
        PlaybackManager manager = managerWithSource(SOURCE_A, 1.5, 64.0, -7.25, false);

        Optional<SourceMetadata> metadata = manager.sourceMetadata(SOURCE_A);

        assertTrue(metadata.isPresent());
        assertEquals(1.5, metadata.get().x());
        assertEquals(64.0, metadata.get().y());
        assertEquals(-7.25, metadata.get().z());
        assertFalse(metadata.get().positional());
    }

    @Test
    void wholesalePositionReplacementIsReflectedOnNextQuery() {
        PlaybackManager manager = managerWithSource(SOURCE_A, 0, 0, 0, true);

        manager.updateSourcePosition(SOURCE_A, 10, 20, 30);

        SourceMetadata metadata = manager.sourceMetadata(SOURCE_A)
            .orElseThrow(AssertionError::new);
        assertEquals(10, metadata.x());
        assertEquals(20, metadata.y());
        assertEquals(30, metadata.z());
    }

    @Test
    void unknownSourceIsEmpty() {
        PlaybackManager manager = managerWithSource(SOURCE_A, 1, 2, 3, true);

        assertFalse(manager.sourceMetadata(SOURCE_B).isPresent());
    }

    @Test
    void removedSourceIsEmptyAgain() {
        PlaybackManager manager = managerWithSource(SOURCE_A, 1, 2, 3, true);

        manager.sourcesView()
            .remove(SOURCE_A);

        assertFalse(manager.sourceMetadata(SOURCE_A).isPresent());
    }

    @Test
    void returnedSnapshotIsDetachedFromLaterUpdates() {
        PlaybackManager manager = managerWithSource(SOURCE_A, 1, 2, 3, true);

        SourceMetadata before = manager.sourceMetadata(SOURCE_A)
            .orElseThrow(AssertionError::new);
        manager.updateSourcePosition(SOURCE_A, 99, 98, 97);
        manager.setPositional(SOURCE_A, false);

        assertEquals(1, before.x());
        assertEquals(2, before.y());
        assertEquals(3, before.z());
        assertTrue(before.positional());
    }
}
