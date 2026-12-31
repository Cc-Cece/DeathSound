package dev.deathsound;

/**
 * Pure distance-based linear volume attenuation calculator.
 */
public final class AttenuationCalculator {

    private AttenuationCalculator() {
    }

    /**
     * Calculates playback volume for a listener at {@code distance} blocks from the death location.
     *
     * @param distance   Euclidean distance between listener and death point (blocks)
     * @param radius     Maximum audible radius (blocks); listeners beyond this distance get 0
     * @param baseVolume Volume at distance 0
     * @param minVolume  Minimum volume at the edge of the radius when attenuation is enabled
     * @param attenuate  Whether linear distance attenuation is enabled
     * @return Computed volume, or {@code 0.0f} if out of range or disabled
     */
    public static float calculateVolume(
            double distance,
            double radius,
            float baseVolume,
            float minVolume,
            boolean attenuate
    ) {
        if (!Double.isFinite(distance) || !Double.isFinite(radius)
                || !Float.isFinite(baseVolume) || !Float.isFinite(minVolume)) {
            return 0.0f;
        }
        if (baseVolume <= 0.0f || radius < 0.0) {
            return 0.0f;
        }

        double clampedDistance = Math.max(0.0, distance);
        if (radius == 0.0) {
            return clampedDistance == 0.0 ? baseVolume : 0.0f;
        }
        if (clampedDistance > radius) {
            return 0.0f;
        }
        if (!attenuate) {
            return baseVolume;
        }

        float effectiveMin = Math.max(0.0f, Math.min(minVolume, baseVolume));
        double ratio = clampedDistance / radius;
        float volume = (float) (baseVolume - ratio * (baseVolume - effectiveMin));
        return Math.max(0.0f, volume);
    }
}
