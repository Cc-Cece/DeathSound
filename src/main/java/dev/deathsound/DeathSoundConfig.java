package dev.deathsound;

import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.configuration.file.FileConfiguration;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Strongly typed configuration model loaded from {@code config.yml}.
 */
public final class DeathSoundConfig {

    public static final String DEFAULT_SOUND_KEY = "deathsound:death.default";
    public static final String DEFAULT_FALLBACK_SOUND = "BLOCK_BELL_USE";
    public static final String DEFAULT_PROMPT = "本服务器启用了 DeathSound 死亡音效资源包，请接受以获得完整音效体验。";
    public static final double DEFAULT_CHANCE = 1.0;
    public static final boolean DEFAULT_VICTIM_REPLAY_ON_RESPAWN = true;
    public static final long DEFAULT_VICTIM_REPLAY_DELAY_TICKS = 5L;
    public static final double DEFAULT_VICTIM_SOUND_DURATION_SECONDS = 14.0;

    private final boolean enabled;
    private final String defaultSound;
    private final double chance;
    private final List<SoundPoolEntry> pool;
    private final String fallbackSoundRaw;
    private final Sound fallbackSound;
    private final String fallbackSoundLabel;
    private final SoundCategory soundCategory;
    private final double radius;
    private final float volume;
    private final float pitch;
    private final boolean attenuationEnabled;
    private final float minVolume;
    private final double cooldownSeconds;
    private final long cooldownMs;
    private final boolean stopOnRespawn;
    private final boolean victimReplayOnRespawn;
    private final long victimReplayDelayTicks;
    private final double victimSoundDurationSeconds;
    private final long victimSoundDurationMs;
    private final String resourcePackUrl;
    private final byte[] resourcePackSha1;
    private final UUID resourcePackUuid;
    private final boolean resourcePackRequired;
    private final String resourcePackPrompt;
    private final List<DeathRule> rules;

    private DeathSoundConfig(
            boolean enabled,
            String defaultSound,
            double chance,
            List<SoundPoolEntry> pool,
            String fallbackSoundRaw,
            Sound fallbackSound,
            String fallbackSoundLabel,
            SoundCategory soundCategory,
            double radius,
            float volume,
            float pitch,
            boolean attenuationEnabled,
            float minVolume,
            double cooldownSeconds,
            boolean stopOnRespawn,
            boolean victimReplayOnRespawn,
            long victimReplayDelayTicks,
            double victimSoundDurationSeconds,
            String resourcePackUrl,
            byte[] resourcePackSha1,
            UUID resourcePackUuid,
            boolean resourcePackRequired,
            String resourcePackPrompt,
            List<DeathRule> rules
    ) {
        this.enabled = enabled;
        this.defaultSound = defaultSound;
        this.chance = chance;
        this.pool = Collections.unmodifiableList(pool);
        this.fallbackSoundRaw = fallbackSoundRaw;
        this.fallbackSound = fallbackSound;
        this.fallbackSoundLabel = fallbackSoundLabel;
        this.soundCategory = soundCategory;
        this.radius = radius;
        this.volume = volume;
        this.pitch = pitch;
        this.attenuationEnabled = attenuationEnabled;
        this.minVolume = minVolume;
        this.cooldownSeconds = cooldownSeconds;
        this.cooldownMs = Math.max(0L, Math.round(cooldownSeconds * 1000.0));
        this.stopOnRespawn = stopOnRespawn;
        this.victimReplayOnRespawn = victimReplayOnRespawn;
        this.victimReplayDelayTicks = Math.max(0L, victimReplayDelayTicks);
        this.victimSoundDurationSeconds = Math.max(0.0, victimSoundDurationSeconds);
        this.victimSoundDurationMs = Math.max(0L, Math.round(this.victimSoundDurationSeconds * 1000.0));
        this.resourcePackUrl = resourcePackUrl;
        this.resourcePackSha1 = resourcePackSha1;
        this.resourcePackUuid = resourcePackUuid;
        this.resourcePackRequired = resourcePackRequired;
        this.resourcePackPrompt = resourcePackPrompt;
        this.rules = Collections.unmodifiableList(rules);
    }

    public static DeathSoundConfig load(FileConfiguration cfg, Logger logger) {
        boolean enabled = cfg.getBoolean("enabled", true);

        String defaultSound = cfg.getString("default-sound", DEFAULT_SOUND_KEY);
        if (defaultSound == null || defaultSound.isBlank()) {
            defaultSound = DEFAULT_SOUND_KEY;
        } else {
            defaultSound = defaultSound.trim();
        }

        double chance = loadChance(cfg, logger);
        List<SoundPoolEntry> pool = loadPool(cfg, logger);

        String fallbackRaw = cfg.getString("fallback-sound", DEFAULT_FALLBACK_SOUND);
        fallbackRaw = fallbackRaw == null ? "" : fallbackRaw.trim();
        Sound fallbackSound = resolveVanillaSound(fallbackRaw, logger);
        String fallbackSoundLabel = resolveVanillaSoundLabel(fallbackSound, fallbackRaw);

        SoundCategory soundCategory = resolveSoundCategory(cfg.getString("sound-category", "MASTER"), logger);

        double radius = Math.max(0.0, cfg.getDouble("radius", 32.0));
        float volume = (float) Math.max(0.0, cfg.getDouble("volume", 1.0));
        float pitch = (float) Math.max(0.5, Math.min(2.0, cfg.getDouble("pitch", 1.0)));

        boolean attenuationEnabled = cfg.getBoolean("attenuation.enabled", true);
        float minVolume = (float) Math.max(0.0, Math.min(volume, cfg.getDouble("attenuation.min-volume", 0.05)));

        double cooldownSeconds = Math.max(0.0, cfg.getDouble("cooldown-seconds", 10.0));
        boolean stopOnRespawn = cfg.getBoolean("stop-on-respawn", false);
        boolean victimReplayOnRespawn = cfg.getBoolean("victim-replay-on-respawn", DEFAULT_VICTIM_REPLAY_ON_RESPAWN);
        long victimReplayDelayTicks = loadVictimReplayDelayTicks(cfg, logger);
        double victimSoundDurationSeconds = loadVictimSoundDurationSeconds(cfg, logger);

        String rpUrl = cfg.getString("resource-pack.url", "");
        rpUrl = rpUrl == null ? "" : rpUrl.trim();
        UUID rpUuid = ResourcePackTracker.packUuidForUrl(rpUrl);

        String rpSha1Raw = cfg.getString("resource-pack.sha1", "");
        byte[] rpSha1 = null;
        if (rpSha1Raw != null && !rpSha1Raw.isBlank()) {
            try {
                rpSha1 = ResourcePackTracker.parseSha1Hex(rpSha1Raw);
            } catch (IllegalArgumentException ex) {
                logger.warning("resource-pack.sha1 配置无效，将忽略 SHA-1 校验: " + ex.getMessage());
            }
        }

        boolean rpRequired = cfg.getBoolean("resource-pack.required", false);
        String rpPrompt = cfg.getString("resource-pack.prompt", DEFAULT_PROMPT);
        rpPrompt = rpPrompt == null ? "" : rpPrompt.trim();

        List<DeathRule> rules = loadRules(cfg, logger);

        return new DeathSoundConfig(
                enabled,
                defaultSound,
                chance,
                pool,
                fallbackRaw,
                fallbackSound,
                fallbackSoundLabel,
                soundCategory,
                radius,
                volume,
                pitch,
                attenuationEnabled,
                minVolume,
                cooldownSeconds,
                stopOnRespawn,
                victimReplayOnRespawn,
                victimReplayDelayTicks,
                victimSoundDurationSeconds,
                rpUrl,
                rpSha1,
                rpUuid,
                rpRequired,
                rpPrompt,
                rules
        );
    }

    private static double loadChance(FileConfiguration cfg, Logger logger) {
        if (!cfg.contains("chance")) {
            return DEFAULT_CHANCE;
        }
        Object rawObj = cfg.get("chance");
        if (rawObj == null) {
            return DEFAULT_CHANCE;
        }
        double raw;
        if (rawObj instanceof Number number) {
            raw = number.doubleValue();
        } else {
            try {
                raw = Double.parseDouble(String.valueOf(rawObj).trim());
            } catch (NumberFormatException ex) {
                logger.warning("chance 配置 '" + rawObj + "' 不是有效数字，已回退为默认值 " + DEFAULT_CHANCE + "。");
                return DEFAULT_CHANCE;
            }
        }
        if (Double.isNaN(raw)) {
            logger.warning("chance 配置为 NaN，已回退为默认值 " + DEFAULT_CHANCE + "。");
            return DEFAULT_CHANCE;
        }
        double clamped = DeathSoundSelector.clampChance(raw);
        if (raw < 0.0 || raw > 1.0) {
            logger.warning("chance 配置值 " + raw + " 超出 [0.0, 1.0] 范围，已钳制为 " + clamped + "。");
        }
        return clamped;
    }

    private static long loadVictimReplayDelayTicks(FileConfiguration cfg, Logger logger) {
        if (!cfg.contains("victim-replay-delay-ticks")) {
            return DEFAULT_VICTIM_REPLAY_DELAY_TICKS;
        }
        Object rawObj = cfg.get("victim-replay-delay-ticks");
        if (rawObj == null) {
            return DEFAULT_VICTIM_REPLAY_DELAY_TICKS;
        }
        long raw;
        if (rawObj instanceof Number number) {
            double asDouble = number.doubleValue();
            if (!Double.isFinite(asDouble)) {
                logger.warning("victim-replay-delay-ticks 配置 '" + rawObj
                        + "' 无效，已回退为默认值 " + DEFAULT_VICTIM_REPLAY_DELAY_TICKS + "。");
                return DEFAULT_VICTIM_REPLAY_DELAY_TICKS;
            }
            raw = number.longValue();
        } else {
            try {
                raw = Long.parseLong(String.valueOf(rawObj).trim());
            } catch (NumberFormatException ex) {
                logger.warning("victim-replay-delay-ticks 配置 '" + rawObj
                        + "' 不是有效整数，已回退为默认值 " + DEFAULT_VICTIM_REPLAY_DELAY_TICKS + "。");
                return DEFAULT_VICTIM_REPLAY_DELAY_TICKS;
            }
        }
        if (raw < 0L) {
            logger.warning("victim-replay-delay-ticks 配置值 " + raw + " 小于 0，已钳制为 0。");
            return 0L;
        }
        return raw;
    }

    private static double loadVictimSoundDurationSeconds(FileConfiguration cfg, Logger logger) {
        if (!cfg.contains("victim-sound-duration-seconds")) {
            return DEFAULT_VICTIM_SOUND_DURATION_SECONDS;
        }
        Object rawObj = cfg.get("victim-sound-duration-seconds");
        if (rawObj == null) {
            return DEFAULT_VICTIM_SOUND_DURATION_SECONDS;
        }
        Double parsed = parseDouble(rawObj);
        if (parsed == null || !Double.isFinite(parsed)) {
            logger.warning("victim-sound-duration-seconds 配置 '" + rawObj
                    + "' 不是有效数字，已回退为默认值 " + DEFAULT_VICTIM_SOUND_DURATION_SECONDS + "。");
            return DEFAULT_VICTIM_SOUND_DURATION_SECONDS;
        }
        if (parsed < 0.0) {
            logger.warning("victim-sound-duration-seconds 配置值 " + parsed + " 小于 0，已钳制为 0.0。");
            return 0.0;
        }
        return parsed;
    }

    private static List<SoundPoolEntry> loadPool(FileConfiguration cfg, Logger logger) {
        if (!cfg.contains("pool")) {
            return List.of();
        }
        if (!cfg.isList("pool")) {
            Object raw = cfg.get("pool");
            if (raw != null) {
                logger.warning("pool 配置格式无效（应为列表），将回退使用 default-sound。");
            }
            return List.of();
        }
        List<?> rawList = cfg.getList("pool");
        if (rawList == null || rawList.isEmpty()) {
            return List.of();
        }

        List<SoundPoolEntry> parsed = new ArrayList<>(rawList.size());
        int index = 0;
        for (Object item : rawList) {
            index++;
            if (!(item instanceof Map<?, ?> map)) {
                logger.warning("pool 第 " + index + " 项格式无效（应包含 sound 与 weight），已忽略。");
                continue;
            }

            String sound = readString(map, "sound");
            if (sound == null || sound.isBlank()) {
                logger.warning("pool 第 " + index + " 项 sound 为空，已忽略。");
                continue;
            }

            double weight;
            if (!map.containsKey("weight")) {
                weight = 1.0;
            } else {
                Object rawWeight = map.get("weight");
                Double parsedWeight = parseDouble(rawWeight);
                if (parsedWeight == null || !Double.isFinite(parsedWeight) || parsedWeight <= 0.0) {
                    logger.warning("pool 第 " + index + " 项（sound=" + sound.trim()
                            + "）的 weight=" + rawWeight + " 无效（必须大于 0），已忽略。");
                    continue;
                }
                weight = parsedWeight;
            }

            parsed.add(SoundPoolEntry.of(sound, weight));
        }

        if (parsed.isEmpty()) {
            logger.warning("pool 中没有有效条目，将回退使用 default-sound。");
        }
        return parsed;
    }

    private static Double parseDouble(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        try {
            return Double.parseDouble(String.valueOf(value).trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static List<DeathRule> loadRules(FileConfiguration cfg, Logger logger) {
        List<Map<?, ?>> rawList = cfg.getMapList("rules");
        if (rawList.isEmpty()) {
            return List.of();
        }
        List<DeathRule> parsed = new ArrayList<>(rawList.size());
        int index = 0;
        for (Map<?, ?> map : rawList) {
            index++;
            String cause = readString(map, "cause");
            String killerType = readString(map, "killer-type");
            String sound = readString(map, "sound");
            int priority = readInt(map, "priority", 0);

            if (sound == null || sound.isBlank()) {
                logger.warning("rules 第 " + index + " 条规则缺少有效 sound 字段，已忽略。");
                continue;
            }
            parsed.add(DeathRule.of(cause, killerType, sound, priority));
        }
        return parsed;
    }

    private static String readString(Map<?, ?> map, String key) {
        Object value = map.get(key);
        return value == null ? null : String.valueOf(value);
    }

    private static int readInt(Map<?, ?> map, String key, int defaultValue) {
        Object value = map.get(key);
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value != null) {
            try {
                return Integer.parseInt(String.valueOf(value).trim());
            } catch (NumberFormatException ignored) {
                return defaultValue;
            }
        }
        return defaultValue;
    }

    private static SoundCategory resolveSoundCategory(String raw, Logger logger) {
        if (raw == null || raw.isBlank()) {
            return SoundCategory.MASTER;
        }
        try {
            return SoundCategory.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            logger.warning("无效的 sound-category '" + raw + "'，已回退为 MASTER。");
            return SoundCategory.MASTER;
        }
    }

    private static Sound resolveVanillaSound(String raw, Logger logger) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        Registry<Sound> soundRegistry = RegistryAccess.registryAccess().getRegistry(RegistryKey.SOUND_EVENT);

        // 1. Try direct NamespacedKey lookup (e.g. "block.bell.use" or "minecraft:block.bell.use")
        NamespacedKey directKey = NamespacedKey.fromString(raw.toLowerCase(Locale.ROOT));
        if (directKey != null) {
            Sound found = soundRegistry.get(directKey);
            if (found != null) {
                return found;
            }
        }

        // 2. Try Bukkit Sound constant name (e.g. "BLOCK_BELL_USE", "BLOCK_NOTE_BLOCK_BASS")
        if (!raw.contains(":") && !raw.contains(".")) {
            String fieldName = raw.toUpperCase(Locale.ROOT);
            try {
                Field field = Sound.class.getField(fieldName);
                if (Modifier.isStatic(field.getModifiers()) && Sound.class.isAssignableFrom(field.getType())) {
                    Object value = field.get(null);
                    if (value instanceof Sound sound) {
                        return sound;
                    }
                }
            } catch (NoSuchFieldException | IllegalAccessException ignored) {
                // Fall through to dotted key attempt.
            }

            // 3. Fallback: convert underscores to dots and look up in registry
            NamespacedKey dottedKey = NamespacedKey.fromString(raw.toLowerCase(Locale.ROOT).replace('_', '.'));
            if (dottedKey != null) {
                Sound found = soundRegistry.get(dottedKey);
                if (found != null) {
                    return found;
                }
            }
        }

        logger.warning("无法识别的原版兜底音效 '" + raw + "'，无资源包玩家将不会听到兜底音效。");
        return null;
    }

    private static String resolveVanillaSoundLabel(Sound sound, String fallbackRaw) {
        if (sound == null) {
            return "";
        }
        Registry<Sound> soundRegistry = RegistryAccess.registryAccess().getRegistry(RegistryKey.SOUND_EVENT);
        NamespacedKey key = soundRegistry.getKey(sound);
        return key != null ? key.asString() : fallbackRaw;
    }

    public boolean enabled() {
        return enabled;
    }

    public String defaultSound() {
        return defaultSound;
    }

    public double chance() {
        return chance;
    }

    public List<SoundPoolEntry> pool() {
        return pool;
    }

    public String fallbackSoundRaw() {
        return fallbackSoundRaw;
    }

    public Sound fallbackSound() {
        return fallbackSound;
    }

    public String fallbackSoundLabel() {
        return fallbackSoundLabel;
    }

    public SoundCategory soundCategory() {
        return soundCategory;
    }

    public double radius() {
        return radius;
    }

    public float volume() {
        return volume;
    }

    public float pitch() {
        return pitch;
    }

    public boolean attenuationEnabled() {
        return attenuationEnabled;
    }

    public float minVolume() {
        return minVolume;
    }

    public double cooldownSeconds() {
        return cooldownSeconds;
    }

    public long cooldownMs() {
        return cooldownMs;
    }

    public boolean stopOnRespawn() {
        return stopOnRespawn;
    }

    public boolean victimReplayOnRespawn() {
        return victimReplayOnRespawn;
    }

    public long victimReplayDelayTicks() {
        return victimReplayDelayTicks;
    }

    public double victimSoundDurationSeconds() {
        return victimSoundDurationSeconds;
    }

    public long victimSoundDurationMs() {
        return victimSoundDurationMs;
    }

    public String resourcePackUrl() {
        return resourcePackUrl;
    }

    public boolean hasResourcePackUrl() {
        return !resourcePackUrl.isEmpty();
    }

    public byte[] resourcePackSha1() {
        return resourcePackSha1 == null ? null : resourcePackSha1.clone();
    }

    public UUID resourcePackUuid() {
        return resourcePackUuid;
    }

    public boolean resourcePackRequired() {
        return resourcePackRequired;
    }

    public String resourcePackPrompt() {
        return resourcePackPrompt;
    }

    public List<DeathRule> rules() {
        return rules;
    }
}
