package dev.deathsound;

import net.kyori.adventure.key.Key;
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
 * Handles death playback, resource pack distribution/status tracking, and optional stop-on-respawn.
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

        Location deathLocation = victim.getLocation();
        World world = deathLocation.getWorld();
        UUID victimId = victim.getUniqueId();

        // Always play to the victim at distance 0 (base volume) using non-positional playback
        // so death/respawn entity lifecycle does not interrupt the sound.
        float victimVolume = AttenuationCalculator.calculateVolume(
                0.0,
                config.radius(),
                config.volume(),
                config.minVolume(),
                config.attenuationEnabled()
        );
        if (victimVolume > 0.0f) {
            playForListener(
                    victim,
                    config,
                    matchedSoundKey,
                    victimVolume,
                    PlaybackMode.forDeathListener(victimId, victimId)
            );
        }

        if (world == null || config.radius() <= 0.0) {
            return;
        }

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
                playForListener(
                        nearby,
                        config,
                        matchedSoundKey,
                        volume,
                        PlaybackMode.forDeathListener(victimId, nearbyId)
                );
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerRespawn(PlayerRespawnEvent event) {
        DeathSoundConfig config = plugin.pluginConfig();
        Player player = event.getPlayer();
        ActiveSound active = activeSounds.remove(player.getUniqueId());
        if (!config.stopOnRespawn() || active == null) {
            return;
        }
        if (active.customSoundKey() != null) {
            player.stopSound(active.customSoundKey(), active.category());
        } else if (active.vanillaSound() != null) {
            player.stopSound(active.vanillaSound(), active.category());
        }
    }

    /**
     * Plays the configured default sound (or fallback if the target lacks the resource pack)
     * for {@code /ds test [player]}.
     */
    public PlayOutcome playTestSound(Player target) {
        DeathSoundConfig config = plugin.pluginConfig();
        float volume = Math.max(0.0f, config.volume());
        if (volume <= 0.0f) {
            return new PlayOutcome(PlayMode.SILENT_ZERO_VOLUME, "");
        }
        return playForListener(target, config, config.defaultSound(), volume, PlaybackMode.forTest());
    }

    public void clearRuntimeState() {
        activeSounds.clear();
        resourcePackTracker.clear();
        cooldownTracker.clearAll();
    }

    private PlayOutcome playForListener(
            Player listener,
            DeathSoundConfig config,
            String customSoundKey,
            float volume,
            PlaybackMode playbackMode
    ) {
        SoundCategory category = config.soundCategory();
        float pitch = config.pitch();
        boolean nonPositional = playbackMode.isNonPositional();

        if (resourcePackTracker.hasResourcePack(listener.getUniqueId())) {
            if (customSoundKey != null && !customSoundKey.isBlank()) {
                String trimmedKey = customSoundKey.trim();
                if (nonPositional) {
                    Optional<Key> adventureKey = PlaybackMode.parseSoundKey(trimmedKey, plugin.getLogger());
                    if (adventureKey.isEmpty()) {
                        return new PlayOutcome(PlayMode.SILENT_NO_SOUND, "");
                    }
                    listener.playSound(
                            net.kyori.adventure.sound.Sound.sound(adventureKey.get(), category, volume, pitch),
                            net.kyori.adventure.sound.Sound.Emitter.self()
                    );
                } else {
                    listener.playSound(listener, trimmedKey, category, volume, pitch);
                }
                activeSounds.put(listener.getUniqueId(), ActiveSound.custom(trimmedKey, category));
                return new PlayOutcome(PlayMode.CUSTOM, trimmedKey);
            }
            return new PlayOutcome(PlayMode.SILENT_NO_SOUND, "");
        }

        Sound fallback = config.fallbackSound();
        if (fallback != null) {
            if (nonPositional) {
                listener.playSound(
                        net.kyori.adventure.sound.Sound.sound(fallback, category, volume, pitch),
                        net.kyori.adventure.sound.Sound.Emitter.self()
                );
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
    }
}
