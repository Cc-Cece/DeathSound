package dev.deathsound;

import net.kyori.adventure.key.InvalidKeyException;
import net.kyori.adventure.key.Key;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Pure playback routing policy distinguishing non-positional playback from positional
 * entity-bound attenuated playback.
 */
public enum PlaybackMode {
    /**
     * Non-positional playback via Adventure {@code Sound.Emitter.self()}, so audio plays
     * to completion without being cut off by player death/respawn entity lifecycle changes.
     */
    NON_POSITIONAL,

    /**
     * Entity-bound playback on the listener with distance-attenuated volume calculated from
     * the death location.
     */
    POSITIONAL_ATTENUATED;

    /**
     * Returns {@code true} when playback should use non-positional {@code Sound.Emitter.self()}.
     */
    public boolean isNonPositional() {
        return this == NON_POSITIONAL;
    }

    /**
     * Resolves the playback mode for a listener of a player death event.
     * The dying player receives non-positional playback so death/respawn does not interrupt audio;
     * nearby players receive entity-bound playback with distance-attenuated volume.
     */
    public static PlaybackMode forDeathListener(UUID victimId, UUID listenerId) {
        Objects.requireNonNull(victimId, "victimId");
        Objects.requireNonNull(listenerId, "listenerId");
        return victimId.equals(listenerId) ? NON_POSITIONAL : POSITIONAL_ATTENUATED;
    }

    /**
     * Resolves the playback mode for {@code /ds test [player]}, simulating the victim's
     * non-positional full playback.
     */
    public static PlaybackMode forTest() {
        return NON_POSITIONAL;
    }

    /**
     * Safely parses a custom sound key into an Adventure {@link Key}.
     * Returns empty (and logs a warning when malformed) instead of throwing into event handlers.
     */
    public static Optional<Key> parseSoundKey(String rawSoundKey, Logger logger) {
        if (rawSoundKey == null || rawSoundKey.isBlank()) {
            return Optional.empty();
        }
        String trimmed = rawSoundKey.trim();
        try {
            return Optional.of(Key.key(trimmed));
        } catch (InvalidKeyException | IllegalArgumentException ex) {
            if (logger != null) {
                logger.warning("无效的自定义音效键 '" + trimmed + "'，已跳过播放: " + ex.getMessage());
            }
            return Optional.empty();
        }
    }
}
