package dev.deathsound;

import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.event.player.PlayerRespawnEvent;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import java.util.random.RandomGenerator;

/**
 * Handles death playback, resource pack distribution/status tracking,
 * and optional stop-on-respawn.
 */
public final class DeathSoundListener implements Listener {

    private final DeathSoundPlugin plugin;
    private final CooldownTracker cooldownTracker;
    private final ResourcePackTracker resourcePackTracker;
    private final Supplier<RandomGenerator> randomSupplier;
    private final Map<UUID, ActiveSound> activeSounds = new ConcurrentHashMap<>();

    public DeathSoundListener(
            DeathSoundPlugin plugin,
            CooldownTracker cooldownTracker,
            ResourcePackTracker resourcePackTracker
    ) {
        this(plugin, cooldownTracker, resourcePackTracker, ThreadLocalRandom::current);
    }

    DeathSoundListener(
            DeathSoundPlugin plugin,
            CooldownTracker cooldownTracker,
            ResourcePackTracker resourcePackTracker,
            Supplier<RandomGenerator> randomSupplier
    ) {
        this.plugin = plugin;
        this.cooldownTracker = cooldownTracker;
        this.resourcePackTracker = resourcePackTracker;
        this.randomSupplier = Objects.requireNonNull(randomSupplier, "randomSupplier");
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onPlayerJoin(PlayerJoinEvent event) {
        DeathSoundConfig config = plugin.pluginConfig();
        if (!config.hasResourcePackUrl()) {
            return;
        }
        Player player = event.getPlayer();
        Component prompt = config.resourcePackPrompt().isBlank()
                ? null
                : Component.text(config.resourcePackPrompt());
        try {
            player.setResourcePack(
                    config.resourcePackUuid(),
                    config.resourcePackUrl(),
                    config.resourcePackSha1(),
                    prompt,
                    config.resourcePackRequired()
            );
        } catch (IllegalArgumentException ex) {
            plugin.getLogger().warning("向玩家 " + player.getName() + " 下发资源包失败: " + ex.getMessage());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onResourcePackStatus(PlayerResourcePackStatusEvent event) {
        DeathSoundConfig config = plugin.pluginConfig();
        resourcePackTracker.onStatus(
                event.getPlayer().getUniqueId(),
                event.getID(),
                config.resourcePackUuid(),
                event.getStatus()
        );
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        resourcePackTracker.remove(uuid);
        activeSounds.remove(uuid);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerDeath(PlayerDeathEvent event) {
        DeathSoundConfig config = plugin.pluginConfig();
        if (!config.enabled()) {
            return;
        }

        Player victim = event.getPlayer();
        EntityDamageEvent lastDamage = victim.getLastDamageCause();
        String cause = lastDamage != null ? lastDamage.getCause().name() : null;
        String killerType = resolveKillerType(victim, lastDamage);

        // Decide whether and what to play BEFORE acquiring cooldown so chance misses do not consume cooldown.
        long nowMs = System.currentTimeMillis();
        Optional<String> selectedSound = DeathSoundSelector.selectSoundWithCooldown(
                config.rules(),
                config.pool(),
                config.defaultSound(),
                cause,
                killerType,
                config.chance(),
                randomSupplier.get(),
                cooldownTracker,
                victim.getUniqueId(),
                nowMs,
                config.cooldownMs()
        );
        if (selectedSound.isEmpty()) {
            return;
        }
        String matchedSoundKey = selectedSound.get();
        playDeathBroadcast(victim, victim.getLocation(), config, matchedSoundKey);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerRespawn(PlayerRespawnEvent event) {
        DeathSoundConfig config = plugin.pluginConfig();
        Player player = event.getPlayer();
        ActiveSound active = activeSounds.remove(player.getUniqueId());
        if (!config.stopOnRespawn() || active == null) {
            return;
        }
        stopActiveSound(player, active);
    }

    private static void stopActiveSound(Player player, ActiveSound active) {
        if (active.customSoundKey() != null) {
            player.stopSound(active.customSoundKey(), active.category());
        } else if (active.vanillaSound() != null) {
            player.stopSound(active.vanillaSound(), active.category());
        }
    }

    /**
     * Simulates a full death broadcast for {@code /ds test [player] [dance]} at the target's
     * current location using {@code default-sound}: the target receives fixed-location stereo
     * victim playback, and nearby players within {@code radius} receive entity-bound mono
     * attenuated playback. Does not consume cooldown or roll probability.
     */
    public BroadcastOutcome playTestSound(Player target) {
        DeathSoundConfig config = plugin.pluginConfig();
        return playDeathBroadcast(target, target.getLocation(), config, config.defaultSound());
    }

    private BroadcastOutcome playDeathBroadcast(
            Player victim,
            Location deathLocation,
            DeathSoundConfig config,
            String baseSoundKey
    ) {
        float victimVolume = AttenuationCalculator.calculateVolume(
                0.0,
                config.radius(),
                config.volume(),
                config.minVolume(),
                config.attenuationEnabled()
        );
        if (victimVolume <= 0.0f) {
            return new BroadcastOutcome(new PlayOutcome(PlayMode.SILENT_ZERO_VOLUME, ""), 0, 0);
        }

        UUID victimId = victim.getUniqueId();
        PlayOutcome targetOutcome = playForListener(
                victim,
                deathLocation,
                config,
                baseSoundKey,
                victimVolume,
                PlaybackMode.forDeathListener(victimId, victimId)
        );

        int nearbyListeners = 0;
        World world = deathLocation != null ? deathLocation.getWorld() : null;
        if (world != null && config.radius() > 0.0) {
            for (Player nearby : world.getPlayers()) {
                UUID nearbyId = nearby.getUniqueId();
                if (nearbyId.equals(victimId)) {
                    continue;
                }
                double distance = nearby.getLocation().distance(deathLocation);
                float volume = AttenuationCalculator.calculateVolume(
                        distance,
                        config.radius(),
                        config.volume(),
                        config.minVolume(),
                        config.attenuationEnabled()
                );
                if (volume > 0.0f) {
                    PlayOutcome nearbyOutcome = playForListener(
                            nearby,
                            deathLocation,
                            config,
                            baseSoundKey,
                            volume,
                            PlaybackMode.forDeathListener(victimId, nearbyId)
                    );
                    if (nearbyOutcome.heard()) {
                        nearbyListeners++;
                    }
                }
            }
        }

        int totalListeners = (targetOutcome.heard() ? 1 : 0) + nearbyListeners;
        return new BroadcastOutcome(targetOutcome, totalListeners, nearbyListeners);
    }

    public void clearRuntimeState() {
        activeSounds.clear();
        resourcePackTracker.clear();
        cooldownTracker.clearAll();
    }

    private PlayOutcome playForListener(
            Player listener,
            Location fixedLocation,
            DeathSoundConfig config,
            String baseSoundKey,
            float volume,
            PlaybackMode playbackMode
    ) {
        SoundCategory category = config.soundCategory();
        float pitch = config.pitch();
        boolean fixed = playbackMode.isFixedLocation();
        Location playLocation = fixedLocation != null ? fixedLocation : listener.getLocation();

        if (resourcePackTracker.hasResourcePack(listener.getUniqueId())) {
            String resolvedKey = playbackMode.resolveSoundKey(baseSoundKey, config.victimSoundSuffix());
            if (!resolvedKey.isEmpty()) {
                if (fixed) {
                    listener.playSound(playLocation, resolvedKey, category, volume, pitch);
                } else {
                    listener.playSound(listener, resolvedKey, category, volume, pitch);
                }
                activeSounds.put(listener.getUniqueId(), ActiveSound.custom(resolvedKey, category));
                return new PlayOutcome(PlayMode.CUSTOM, resolvedKey);
            }
            return new PlayOutcome(PlayMode.SILENT_NO_SOUND, "");
        }

        Sound fallback = config.fallbackSound();
        if (fallback != null) {
            if (fixed) {
                listener.playSound(playLocation, fallback, category, volume, pitch);
            } else {
                listener.playSound(listener, fallback, category, volume, pitch);
            }
            activeSounds.put(listener.getUniqueId(), ActiveSound.vanilla(fallback, category));
            return new PlayOutcome(PlayMode.FALLBACK, config.fallbackSoundLabel());
        }
        return new PlayOutcome(PlayMode.SILENT_NO_FALLBACK, "");
    }

    private static String resolveKillerType(Player victim, EntityDamageEvent lastDamage) {
        if (lastDamage instanceof EntityDamageByEntityEvent damageByEntity) {
            Entity damager = damageByEntity.getDamager();
            if (damager instanceof Projectile projectile && projectile.getShooter() instanceof Entity shooter) {
                return shooter.getType().name();
            }
            if (damager instanceof TNTPrimed tnt && tnt.getSource() != null) {
                return tnt.getSource().getType().name();
            }
            return damager.getType().name();
        }
        if (victim.getKiller() != null) {
            return EntityType.PLAYER.name();
        }
        return null;
    }

    private record ActiveSound(String customSoundKey, Sound vanillaSound, SoundCategory category) {
        static ActiveSound custom(String key, SoundCategory category) {
            return new ActiveSound(key, null, category);
        }

        static ActiveSound vanilla(Sound sound, SoundCategory category) {
            return new ActiveSound(null, sound, category);
        }
    }

    public enum PlayMode {
        CUSTOM,
        FALLBACK,
        SILENT_NO_FALLBACK,
        SILENT_NO_SOUND,
        SILENT_ZERO_VOLUME
    }

    public record PlayOutcome(PlayMode mode, String soundLabel) {
        public boolean heard() {
            return mode == PlayMode.CUSTOM || mode == PlayMode.FALLBACK;
        }
    }

    public record BroadcastOutcome(
            PlayOutcome targetOutcome,
            int totalListeners,
            int nearbyListeners
    ) {
    }
}
