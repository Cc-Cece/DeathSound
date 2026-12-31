package dev.deathsound;

import java.util.Locale;

/**
 * A death-cause matching rule that maps a death cause and/or killer entity type to a sound key.
 *
 * @param cause      Uppercase DamageCause name (or {@code null} to match any cause)
 * @param killerType Uppercase EntityType name (or {@code null} to match any or no killer)
 * @param sound      Custom/vanilla sound key to play when matched
 * @param priority   Rule priority; higher priority wins
 */
public record DeathRule(String cause, String killerType, String sound, int priority) {

    public static DeathRule of(String rawCause, String rawKillerType, String rawSound, int priority) {
        return new DeathRule(
                normalizeFilter(rawCause),
                normalizeFilter(rawKillerType),
                rawSound == null ? "" : rawSound.trim(),
                priority
        );
    }

    public boolean hasValidSound() {
        return sound != null && !sound.isBlank();
    }

    public int specificity() {
        int score = 0;
        if (cause != null) {
            score++;
        }
        if (killerType != null) {
            score++;
        }
        return score;
    }

    public boolean matches(String actualCause, String actualKillerType) {
        if (cause != null) {
            if (actualCause == null || !cause.equalsIgnoreCase(actualCause.trim())) {
                return false;
            }
        }
        if (killerType != null) {
            if (actualKillerType == null || !killerType.equalsIgnoreCase(actualKillerType.trim())) {
                return false;
            }
        }
        return true;
    }

    private static String normalizeFilter(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || "*".equals(trimmed)) {
            return null;
        }
        return trimmed.toUpperCase(Locale.ROOT);
    }
}
