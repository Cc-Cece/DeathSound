package dev.deathsound;

/**
 * Pure dance kinematics and timing utilities for {@code /ds test [player] dance}.
 *
 * <p>All methods are stateless and side-effect free so bounce height, rotation angle,
 * head-nod pitch, sneak cadence, duration conversion, and overlap extension can be unit-tested
 * without a running Paper server.
 */
public final class DanceMotion {

    public static final double TICKS_PER_SECOND = 20.0;
    public static final int BOUNCE_PERIOD_TICKS = 10;
    public static final double MAX_BOUNCE_HEIGHT = 0.40;
    public static final float YAW_DEGREES_PER_TICK = 12.0f;
    public static final int NOD_PERIOD_TICKS = 10;
    public static final float NOD_AMPLITUDE_DEGREES = 25.0f;
    public static final int SNEAK_TOGGLE_TICKS = 5;

    private DanceMotion() {
    }

    /**
     * Converts a duration in seconds into server ticks (20 TPS).
     * Returns {@code 0} for non-positive or non-finite values; very small positive values clamp to {@code 1}.
     */
    public static long secondsToTicks(double durationSeconds) {
        if (!Double.isFinite(durationSeconds) || durationSeconds <= 0.0) {
            return 0L;
        }
        return Math.max(1L, Math.round(durationSeconds * TICKS_PER_SECOND));
    }

    /**
     * Computes the non-negative vertical bounce offset (blocks) at {@code elapsedTicks}.
     * Uses a half-sine arc over {@link #BOUNCE_PERIOD_TICKS} so feet touch {@code 0.0}
     * at the start of every beat and peak at {@link #MAX_BOUNCE_HEIGHT} mid-beat.
     */
    public static double bounceOffset(long elapsedTicks) {
        long clampedTick = Math.max(0L, elapsedTicks);
        double phase = (clampedTick % BOUNCE_PERIOD_TICKS) / (double) BOUNCE_PERIOD_TICKS;
        double offset = Math.sin(Math.PI * phase) * MAX_BOUNCE_HEIGHT;
        return offset <= 0.0 ? 0.0 : offset;
    }

    /**
     * Computes the continuous spin yaw (degrees, normalized to {@code [-180, 180)}) at {@code elapsedTicks}.
     */
    public static float rotationYaw(float baseYaw, long elapsedTicks) {
        long clampedTick = Math.max(0L, elapsedTicks);
        float safeBase = Float.isFinite(baseYaw) ? baseYaw : 0.0f;
        double raw = safeBase + (double) clampedTick * YAW_DEGREES_PER_TICK;
        return normalizeYaw((float) (raw % 360.0));
    }

    /**
     * Computes the nodding head pitch (degrees, clamped to {@code [-90, 90]}) at {@code elapsedTicks}.
     */
    public static float nodPitch(float basePitch, long elapsedTicks) {
        long clampedTick = Math.max(0L, elapsedTicks);
        float safeBase = Float.isFinite(basePitch) ? basePitch : 0.0f;
        double phase = (clampedTick % NOD_PERIOD_TICKS) / (double) NOD_PERIOD_TICKS;
        float delta = (float) (Math.sin(2.0 * Math.PI * phase) * NOD_AMPLITUDE_DEGREES);
        return clampPitch(safeBase + delta);
    }

    /**
     * Returns whether a dancing player should be sneaking on {@code elapsedTicks},
     * toggling every {@link #SNEAK_TOGGLE_TICKS} ticks.
     */
    public static boolean shouldSneak(long elapsedTicks) {
        long clampedTick = Math.max(0L, elapsedTicks);
        return ((clampedTick / SNEAK_TOGGLE_TICKS) % 2L) == 1L;
    }

    /**
     * Computes the complete pose (vertical bounce offset, yaw, pitch, and sneak state)
     * at {@code elapsedTicks} relative to an entity's original anchor orientation.
     */
    public static DancePose poseAt(float baseYaw, float basePitch, long elapsedTicks) {
        return new DancePose(
                bounceOffset(elapsedTicks),
                rotationYaw(baseYaw, elapsedTicks),
                nodPitch(basePitch, elapsedTicks),
                shouldSneak(elapsedTicks)
        );
    }

    /**
     * Normalizes an arbitrary yaw angle in degrees to Minecraft's canonical {@code [-180, 180)} range.
     */
    public static float normalizeYaw(float yaw) {
        if (!Float.isFinite(yaw)) {
            return 0.0f;
        }
        float normalized = yaw % 360.0f;
        if (normalized >= 180.0f) {
            normalized -= 360.0f;
        }
        if (normalized < -180.0f) {
            normalized += 360.0f;
        }
        return normalized == 0.0f ? 0.0f : normalized;
    }

    /**
     * Clamps a pitch angle in degrees into Minecraft's valid {@code [-90, 90]} range.
     */
    public static float clampPitch(float pitch) {
        if (!Float.isFinite(pitch)) {
            return 0.0f;
        }
        float clamped = Math.max(-90.0f, Math.min(90.0f, pitch));
        return clamped == 0.0f ? 0.0f : clamped;
    }

    /**
     * Extends an active dancer's {@code existingEndTick} when another dance trigger overlaps.
     * Never shortens an existing longer end tick.
     */
    public static long extendEndTick(long existingEndTick, long currentTick, long durationTicks) {
        if (durationTicks <= 0L) {
            return existingEndTick;
        }
        long proposed = currentTick > Long.MAX_VALUE - durationTicks
                ? Long.MAX_VALUE
                : currentTick + durationTicks;
        return Math.max(existingEndTick, proposed);
    }

    public record DancePose(double yOffset, float yaw, float pitch, boolean sneaking) {
    }
}
