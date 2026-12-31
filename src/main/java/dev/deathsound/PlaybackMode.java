package dev.deathsound;

import java.util.Objects;
import java.util.UUID;

/**
 * Pure playback routing policy and victim stereo sound-key derivation.
 *
 * <ul>
 *   <li>{@link #FIXED_LOCATION}: Plays at a fixed Bukkit {@code Location}
 *       ({@code ClientboundSoundPacket}, not bound to an entity) using the stereo victim
 *       sound key ({@code selectedKey + victimSoundSuffix}). Used for the dying victim and
 *       {@code /ds test}. Stereo audio is not distance-attenuated by the client and keeps
 *       playing across the death screen and respawn teleport.</li>
 *   <li>{@link #ENTITY_ATTENUATED}: Plays bound to the listener's own living entity using the
 *       mono base sound key with plugin-computed linear distance attenuation. Used for nearby
 *       players within radius.</li>
 * </ul>
 */
public enum PlaybackMode {
    FIXED_LOCATION,
    ENTITY_ATTENUATED;

    /**
     * Returns {@code true} when playback should use the Bukkit {@code Location} overload
     * ({@code ClientboundSoundPacket}, not entity-bound).
     */
    public boolean isFixedLocation() {
        return this == FIXED_LOCATION;
    }

    /**
     * Returns {@code true} when playback should derive the stereo victim sound key
     * by appending {@code victim-sound-suffix}.
     */
    public boolean usesVictimSoundKey() {
        return this == FIXED_LOCATION;
    }

    /**
     * Resolves the playback mode for a listener of a player death event.
     * The dying player uses {@link #FIXED_LOCATION}; nearby players use {@link #ENTITY_ATTENUATED}.
     */
    public static PlaybackMode forDeathListener(UUID victimId, UUID listenerId) {
        Objects.requireNonNull(victimId, "victimId");
        Objects.requireNonNull(listenerId, "listenerId");
        return victimId.equals(listenerId) ? FIXED_LOCATION : ENTITY_ATTENUATED;
    }

    /**
     * Resolves the playback mode for {@code /ds test [player]}, simulating victim fixed-location
     * stereo playback at the target's current coordinates.
     */
    public static PlaybackMode forTest() {
        return FIXED_LOCATION;
    }

    /**
     * Resolves the sound key to play for this playback mode.
     * Returns an empty string when {@code baseSoundKey} is null or blank.
     */
    public String resolveSoundKey(String baseSoundKey, String victimSoundSuffix) {
        if (baseSoundKey == null || baseSoundKey.isBlank()) {
            return "";
        }
        if (usesVictimSoundKey()) {
            return deriveVictimSoundKey(baseSoundKey, victimSoundSuffix);
        }
        return baseSoundKey.trim();
    }

    /**
     * Derives the stereo victim sound key by appending {@code victimSoundSuffix} to
     * {@code baseSoundKey} (e.g. {@code "deathsound:death.default"} + {@code ".victim"}
     * -&gt; {@code "deathsound:death.default.victim"}).
     *
     * <p>Returns an empty string when {@code baseSoundKey} is null or blank. If the suffix is
     * null/blank, or if {@code baseSoundKey} already ends with the suffix, returns the trimmed
     * base key unchanged.
     */
    public static String deriveVictimSoundKey(String baseSoundKey, String victimSoundSuffix) {
        if (baseSoundKey == null || baseSoundKey.isBlank()) {
            return "";
        }
        String trimmedKey = baseSoundKey.trim();
        if (victimSoundSuffix == null || victimSoundSuffix.isBlank()) {
            return trimmedKey;
        }
        String trimmedSuffix = victimSoundSuffix.trim();
        if (trimmedKey.endsWith(trimmedSuffix)) {
            return trimmedKey;
        }
        return trimmedKey + trimmedSuffix;
    }
}
