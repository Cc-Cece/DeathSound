package dev.deathsound;

import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;

/**
 * Pure safety-exclusion and radius checks for forced dancing.
 *
 * <p>Excludes:
 * <ul>
 *   <li>Non-living, dead, or invalid entities (and offline players)</li>
 *   <li>Armor stands ({@link EntityType#ARMOR_STAND})</li>
 *   <li>Ender dragons ({@link EntityType#ENDER_DRAGON}, unsafe to teleport)</li>
 *   <li>Entities currently riding a vehicle or carrying passengers</li>
 *   <li>NPC entities carrying {@code "NPC"} metadata</li>
 * </ul>
 */
public final class DanceEligibility {

    public static final String NPC_METADATA_KEY = "NPC";

    private DanceEligibility() {
    }

    /**
     * Pure eligibility check for unit testing and runtime filtering.
     */
    public static boolean isEligibleEntity(
            boolean isLiving,
            boolean isValid,
            boolean isDead,
            EntityType entityType,
            boolean insideVehicle,
            boolean hasPassengers,
            boolean hasNpcMetadata
    ) {
        if (!isLiving || !isValid || isDead || entityType == null) {
            return false;
        }
        if (entityType == EntityType.ARMOR_STAND || entityType == EntityType.ENDER_DRAGON) {
            return false;
        }
        if (insideVehicle || hasPassengers) {
            return false;
        }
        return !hasNpcMetadata;
    }

    /**
     * Evaluates whether a live Bukkit entity is safe and eligible to dance.
     */
    public static boolean isEligible(Entity entity) {
        if (!(entity instanceof LivingEntity living)) {
            return false;
        }
        if (living instanceof Player player && !player.isOnline()) {
            return false;
        }
        boolean dead = living.isDead() || living.getHealth() <= 0.0;
        return isEligibleEntity(
                true,
                living.isValid(),
                dead,
                living.getType(),
                living.isInsideVehicle(),
                !living.getPassengers().isEmpty(),
                living.hasMetadata(NPC_METADATA_KEY)
        );
    }

    /**
     * Returns {@code true} when {@code distanceSquared} lies within {@code radius} (inclusive).
     */
    public static boolean isWithinRadius(double distanceSquared, double radius) {
        if (!Double.isFinite(distanceSquared) || !Double.isFinite(radius)
                || distanceSquared < 0.0 || radius < 0.0) {
            return false;
        }
        return distanceSquared <= radius * radius;
    }
}
