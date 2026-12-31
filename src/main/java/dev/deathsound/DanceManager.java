package dev.deathsound;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityMountEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.world.EntitiesUnloadEvent;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Orchestrates forced dancing for players and living mobs triggered via
 * {@code /ds test [player] dance} or {@code /ds test dance}.
 *
 * <p>Guarantees:
 * <ul>
 *   <li>Captures each entity's original anchor location/orientation, AI, gravity,
 *       invulnerability, and player sneak state on initial entry.</li>
 *   <li>Overlapping triggers only extend duration and never overwrite original saved state.</li>
 *   <li>Restores full original state on normal completion, player quit, chunk entity unload,
 *       entity death, or plugin disable.</li>
 * </ul>
 */
public final class DanceManager implements Listener {

    private static final Vector ZERO_VELOCITY = new Vector(0.0, 0.0, 0.0);

    private final DeathSoundPlugin plugin;
    private final Map<UUID, ActiveDancer> activeDancers = new LinkedHashMap<>();
    private BukkitTask tickTask;
    private long currentTick;

    public DanceManager(DeathSoundPlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * Triggers or extends forced dancing around {@code target}'s current location
     * according to {@code config}'s {@code dance.*} settings.
     */
    public DanceTriggerResult triggerDance(Player target, DeathSoundConfig config) {
        long durationTicks = DanceMotion.secondsToTicks(config.danceDurationSeconds());
        if (durationTicks <= 0L) {
            return new DanceTriggerResult(0, 0, 0, config.danceDurationSeconds(), 0L);
        }

        Location center = target.getLocation().clone();
        World world = center.getWorld();
        if (world == null) {
            return new DanceTriggerResult(0, 0, 0, config.danceDurationSeconds(), 0L);
        }

        double radius = config.danceRadius();
        boolean invulnerable = config.danceInvulnerable();

        Map<UUID, LivingEntity> candidates = new LinkedHashMap<>();
        if (DanceEligibility.isEligible(target)) {
            candidates.put(target.getUniqueId(), target);
        }

        if (radius > 0.0) {
            double verticalSearchRadius = radius + DanceMotion.MAX_BOUNCE_HEIGHT;
            for (Entity entity : world.getNearbyEntities(center, radius, verticalSearchRadius, radius)) {
                if (!(entity instanceof LivingEntity living)) {
                    continue;
                }
                if (!DanceEligibility.isEligible(living)) {
                    continue;
                }
                ActiveDancer existing = activeDancers.get(living.getUniqueId());
                Location distanceRef = (existing != null && world.equals(existing.anchorLocation.getWorld()))
                        ? existing.anchorLocation
                        : living.getLocation();
                if (DanceEligibility.isWithinRadius(distanceRef.distanceSquared(center), radius)) {
                    candidates.put(living.getUniqueId(), living);
                }
            }
        }

        int playerCount = 0;
        int mobCount = 0;
        int extendedCount = 0;

        for (LivingEntity living : candidates.values()) {
            UUID id = living.getUniqueId();
            boolean isPlayer = living instanceof Player;
            if (isPlayer) {
                playerCount++;
            } else {
                mobCount++;
            }

            ActiveDancer existing = activeDancers.get(id);
            if (existing != null) {
                // Overlap: only extend duration; never overwrite original saved state.
                existing.endTick = DanceMotion.extendEndTick(existing.endTick, currentTick, durationTicks);
                if (invulnerable && !existing.invulnerableActive) {
                    existing.invulnerableActive = true;
                    living.setInvulnerable(true);
                }
                extendedCount++;
                continue;
            }

            Location anchor = living.getLocation().clone();
            boolean hadAi = !isPlayer && living.hasAI();
            boolean hadGravity = living.hasGravity();
            boolean wasInvulnerable = living.isMarkedInvulnerable();
            boolean wasSneaking = isPlayer && ((Player) living).isSneaking();

            applyInitialFreeze(living, isPlayer, invulnerable);

            ActiveDancer dancer = new ActiveDancer(
                    id,
                    living,
                    anchor,
                    isPlayer,
                    hadAi,
                    hadGravity,
                    wasInvulnerable,
                    invulnerable,
                    wasSneaking,
                    currentTick,
                    DanceMotion.extendEndTick(currentTick, currentTick, durationTicks)
            );
            activeDancers.put(id, dancer);
        }

        ensureTickTaskRunning();
        return new DanceTriggerResult(
                playerCount,
                mobCount,
                extendedCount,
                config.danceDurationSeconds(),
                durationTicks
        );
    }

    /**
     * Immediately cancels the animation task and restores every active dancer's original state.
     * Called during {@link DeathSoundPlugin#onDisable()}.
     */
    public void restoreAll() {
        stopTickTask();
        if (activeDancers.isEmpty()) {
            return;
        }
        List<ActiveDancer> snapshot = new ArrayList<>(activeDancers.values());
        activeDancers.clear();
        for (ActiveDancer dancer : snapshot) {
            restoreDancer(dancer, true);
        }
    }

    public boolean isDancing(UUID entityId) {
        return entityId != null && activeDancers.containsKey(entityId);
    }

    public int activeDancerCount() {
        return activeDancers.size();
    }

    private void ensureTickTaskRunning() {
        if (tickTask == null && !activeDancers.isEmpty()) {
            tickTask = plugin.getServer().getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
        }
    }

    private void stopTickTask() {
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
    }

    private void tick() {
        if (activeDancers.isEmpty()) {
            stopTickTask();
            return;
        }

        currentTick++;
        Iterator<Map.Entry<UUID, ActiveDancer>> iterator = activeDancers.entrySet().iterator();
        while (iterator.hasNext()) {
            ActiveDancer dancer = iterator.next().getValue();
            LivingEntity entity = dancer.entity;

            if (!isStillActive(entity)) {
                iterator.remove();
                restoreDancer(dancer, false);
                continue;
            }

            if (currentTick >= dancer.endTick) {
                iterator.remove();
                restoreDancer(dancer, true);
                continue;
            }

            applyDanceFrame(dancer, currentTick - dancer.startTick);
        }

        if (activeDancers.isEmpty()) {
            stopTickTask();
        }
    }

    private void applyInitialFreeze(LivingEntity living, boolean isPlayer, boolean invulnerable) {
        if (!isPlayer) {
            living.setAI(false);
            if (living instanceof Mob mob) {
                mob.setTarget(null);
                mob.getPathfinder().stopPathfinding();
            }
        }
        living.setGravity(false);
        living.setVelocity(ZERO_VELOCITY);
        living.setFallDistance(0.0f);
        if (invulnerable) {
            living.setInvulnerable(true);
        }
    }

    private void applyDanceFrame(ActiveDancer dancer, long elapsedTicks) {
        LivingEntity entity = dancer.entity;
        Location anchor = dancer.anchorLocation;
        World world = anchor.getWorld();
        if (world == null) {
            return;
        }

        DanceMotion.DancePose pose = DanceMotion.poseAt(anchor.getYaw(), anchor.getPitch(), elapsedTicks);
        Location frameLocation = new Location(
                world,
                anchor.getX(),
                anchor.getY() + pose.yOffset(),
                anchor.getZ(),
                pose.yaw(),
                pose.pitch()
        );

        entity.setVelocity(ZERO_VELOCITY);
        entity.setFallDistance(0.0f);
        if (!dancer.isPlayer && entity instanceof Mob mob && mob.getTarget() != null) {
            mob.setTarget(null);
        }

        entity.teleport(frameLocation, PlayerTeleportEvent.TeleportCause.PLUGIN);
        if (!dancer.isPlayer) {
            entity.setRotation(pose.yaw(), pose.pitch());
        } else if (entity instanceof Player player) {
            player.setSneaking(pose.sneaking());
        }
    }

    private void restoreDancer(ActiveDancer dancer, boolean teleportToAnchor) {
        LivingEntity entity = dancer.entity;
        if (entity == null) {
            return;
        }
        try {
            if (!dancer.isPlayer) {
                entity.setAI(dancer.hadAi);
            }
            entity.setGravity(dancer.hadGravity);
            entity.setInvulnerable(dancer.wasInvulnerable);
            entity.setFallDistance(0.0f);
            entity.setVelocity(ZERO_VELOCITY);

            if (dancer.isPlayer && entity instanceof Player player) {
                player.setSneaking(dancer.wasSneaking);
            }

            if (teleportToAnchor && entity.isValid() && !entity.isDead()) {
                Location anchor = dancer.anchorLocation;
                if (anchor.getWorld() != null) {
                    entity.teleport(anchor, PlayerTeleportEvent.TeleportCause.PLUGIN);
                    if (!dancer.isPlayer) {
                        entity.setRotation(anchor.getYaw(), anchor.getPitch());
                    }
                    entity.setFallDistance(0.0f);
                    entity.setVelocity(ZERO_VELOCITY);
                }
            }
        } catch (RuntimeException ex) {
            plugin.getLogger().log(Level.WARNING, "恢复跳舞实体状态时发生异常 (" + dancer.entityId + ")", ex);
        }
    }

    private static boolean isStillActive(LivingEntity entity) {
        if (entity == null || !entity.isValid() || entity.isDead() || entity.getHealth() <= 0.0) {
            return false;
        }
        if (entity instanceof Player player && !player.isOnline()) {
            return false;
        }
        return true;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityDamage(EntityDamageEvent event) {
        ActiveDancer dancer = activeDancers.get(event.getEntity().getUniqueId());
        if (dancer != null && dancer.invulnerableActive
                && event.getCause() != EntityDamageEvent.DamageCause.KILL) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityTarget(EntityTargetEvent event) {
        if (activeDancers.containsKey(event.getEntity().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityMount(EntityMountEvent event) {
        if (activeDancers.containsKey(event.getEntity().getUniqueId())
                || activeDancers.containsKey(event.getMount().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        ActiveDancer dancer = activeDancers.remove(event.getPlayer().getUniqueId());
        if (dancer != null) {
            restoreDancer(dancer, true);
            if (activeDancers.isEmpty()) {
                stopTickTask();
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onEntityDeath(EntityDeathEvent event) {
        ActiveDancer dancer = activeDancers.remove(event.getEntity().getUniqueId());
        if (dancer != null) {
            restoreDancer(dancer, false);
            if (activeDancers.isEmpty()) {
                stopTickTask();
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onEntitiesUnload(EntitiesUnloadEvent event) {
        if (activeDancers.isEmpty()) {
            return;
        }
        for (Entity entity : event.getEntities()) {
            ActiveDancer dancer = activeDancers.remove(entity.getUniqueId());
            if (dancer != null) {
                // Restore flags without teleporting during chunk unload.
                restoreDancer(dancer, false);
            }
        }
        if (activeDancers.isEmpty()) {
            stopTickTask();
        }
    }

    private static final class ActiveDancer {
        final UUID entityId;
        final LivingEntity entity;
        final Location anchorLocation;
        final boolean isPlayer;
        final boolean hadAi;
        final boolean hadGravity;
        final boolean wasInvulnerable;
        final boolean wasSneaking;
        final long startTick;
        boolean invulnerableActive;
        long endTick;

        ActiveDancer(
                UUID entityId,
                LivingEntity entity,
                Location anchorLocation,
                boolean isPlayer,
                boolean hadAi,
                boolean hadGravity,
                boolean wasInvulnerable,
                boolean invulnerableActive,
                boolean wasSneaking,
                long startTick,
                long endTick
        ) {
            this.entityId = entityId;
            this.entity = entity;
            this.anchorLocation = anchorLocation;
            this.isPlayer = isPlayer;
            this.hadAi = hadAi;
            this.hadGravity = hadGravity;
            this.wasInvulnerable = wasInvulnerable;
            this.invulnerableActive = invulnerableActive;
            this.wasSneaking = wasSneaking;
            this.startTick = startTick;
            this.endTick = endTick;
        }
    }

    public record DanceTriggerResult(
            int playerCount,
            int mobCount,
            int extendedCount,
            double durationSeconds,
            long durationTicks
    ) {
        public int totalAffected() {
            return playerCount + mobCount;
        }
    }
}
