package dev.deathsound;

/**
 * Weighted sound entry in the random death sound pool.
 *
 * @param sound  Custom or vanilla sound key (e.g. {@code deathsound:death.default})
 * @param weight Selection weight; must be finite and strictly greater than {@code 0}
 */
public record SoundPoolEntry(String sound, double weight) {

    public static SoundPoolEntry of(String rawSound, double weight) {
        return new SoundPoolEntry(rawSound == null ? "" : rawSound.trim(), weight);
    }

    public boolean isValid() {
        return sound != null && !sound.isBlank() && Double.isFinite(weight) && weight > 0.0;
    }
}
