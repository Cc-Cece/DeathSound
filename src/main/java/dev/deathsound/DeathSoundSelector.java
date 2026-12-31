package dev.deathsound;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.random.RandomGenerator;

/**
 * Pure decision logic for death sound selection:
 * death-cause rule matching (bypasses chance and pool), probability check,
 * weighted random pool selection with fallback to {@code defaultSound},
 * and cooldown acquisition only after deciding to play.
 */
public final class DeathSoundSelector {

    private DeathSoundSelector() {
    }

    /**
     * Clamps a configured probability into {@code [0.0, 1.0]}.
     * Non-numeric {@code NaN} values clamp to {@code 0.0}.
     */
    public static double clampChance(double rawChance) {
        if (Double.isNaN(rawChance) || rawChance <= 0.0) {
            return 0.0;
        }
        if (rawChance >= 1.0) {
            return 1.0;
        }
        return rawChance;
    }

    /**
     * Evaluates whether a random roll in {@code [0.0, 1.0)} triggers playback under {@code chance}.
     *
     * <p>Contract: {@code roll >= chance} does NOT play; {@code chance <= 0} never plays.
     */
    public static boolean shouldTrigger(double chance, double roll) {
        double clamped = clampChance(chance);
        if (clamped <= 0.0 || !Double.isFinite(roll)) {
            return false;
        }
        return roll < clamped;
    }

    /**
     * Selects a sound key from {@code pool} using weighted random selection with an explicit
     * {@code weightRoll} in {@code [0.0, 1.0)}.
     *
     * <p>Invalid entries ({@code null}, blank sound, or {@code weight <= 0} / non-finite) are ignored.
     * If no valid entries remain, {@code defaultSound} is returned.
     */
    public static String selectFromPool(
            List<SoundPoolEntry> pool,
            String defaultSound,
            double weightRoll
    ) {
        List<SoundPoolEntry> valid = collectValidEntries(pool);
        if (valid.isEmpty()) {
            return defaultSound;
        }
        if (valid.size() == 1) {
            return valid.get(0).sound();
        }

        double totalWeight = 0.0;
        for (SoundPoolEntry entry : valid) {
            totalWeight += entry.weight();
        }
        if (!Double.isFinite(totalWeight) || totalWeight <= 0.0) {
            return defaultSound;
        }

        double normalizedRoll = Double.isFinite(weightRoll) ? weightRoll : 0.0;
        if (normalizedRoll < 0.0) {
            normalizedRoll = 0.0;
        } else if (normalizedRoll >= 1.0) {
            return valid.get(valid.size() - 1).sound();
        }

        double target = normalizedRoll * totalWeight;
        double cumulative = 0.0;
        for (SoundPoolEntry entry : valid) {
            cumulative += entry.weight();
            if (target < cumulative) {
                return entry.sound();
            }
        }
        return valid.get(valid.size() - 1).sound();
    }

    /**
     * Selects a sound key from {@code pool} using the supplied {@link RandomGenerator}.
     * Falls back to {@code defaultSound} if {@code pool} is empty or has no valid entries.
     */
    public static String selectFromPool(
            List<SoundPoolEntry> pool,
            String defaultSound,
            RandomGenerator random
    ) {
        Objects.requireNonNull(random, "random");
        List<SoundPoolEntry> valid = collectValidEntries(pool);
        if (valid.isEmpty()) {
            return defaultSound;
        }
        if (valid.size() == 1) {
            return valid.get(0).sound();
        }
        return selectFromPool(valid, defaultSound, random.nextDouble());
    }

    /**
     * Decides which sound key (if any) to play using explicit rolls in {@code [0.0, 1.0)}.
     *
     * <ol>
     *   <li>If a death rule matches, skips {@code chance} and {@code pool} and returns the rule sound.</li>
     *   <li>Otherwise evaluates {@code chanceRoll} against {@code chance}; if {@code roll >= chance}, returns empty.</li>
     *   <li>If triggered, selects by weight from {@code pool}, falling back to {@code defaultSound}.</li>
     * </ol>
     */
    public static Optional<String> selectSound(
            List<DeathRule> rules,
            List<SoundPoolEntry> pool,
            String defaultSound,
            String cause,
            String killerType,
            double chance,
            double chanceRoll,
            double weightRoll
    ) {
        Optional<DeathRule> matchedRule = DeathRuleMatcher.matchRule(rules, cause, killerType);
        if (matchedRule.isPresent()) {
            return Optional.of(matchedRule.get().sound());
        }
        if (!shouldTrigger(chance, chanceRoll)) {
            return Optional.empty();
        }
        String picked = selectFromPool(pool, defaultSound, weightRoll);
        return isNonBlank(picked) ? Optional.of(picked) : Optional.empty();
    }

    /**
     * Decides which sound key (if any) to play using the supplied {@link RandomGenerator}.
     */
    public static Optional<String> selectSound(
            List<DeathRule> rules,
            List<SoundPoolEntry> pool,
            String defaultSound,
            String cause,
            String killerType,
            double chance,
            RandomGenerator random
    ) {
        Objects.requireNonNull(random, "random");
        Optional<DeathRule> matchedRule = DeathRuleMatcher.matchRule(rules, cause, killerType);
        if (matchedRule.isPresent()) {
            return Optional.of(matchedRule.get().sound());
        }
        double clampedChance = clampChance(chance);
        if (clampedChance <= 0.0) {
            return Optional.empty();
        }
        if (clampedChance < 1.0 && !shouldTrigger(clampedChance, random.nextDouble())) {
            return Optional.empty();
        }
        String picked = selectFromPool(pool, defaultSound, random);
        return isNonBlank(picked) ? Optional.of(picked) : Optional.empty();
    }

    /**
     * Decides which sound key (if any) to play and acquires cooldown ONLY if playback is chosen.
     * Probability misses return empty without consuming cooldown.
     */
    public static Optional<String> selectSoundWithCooldown(
            List<DeathRule> rules,
            List<SoundPoolEntry> pool,
            String defaultSound,
            String cause,
            String killerType,
            double chance,
            double chanceRoll,
            double weightRoll,
            CooldownTracker cooldownTracker,
            UUID playerId,
            long nowMs,
            long cooldownMs
    ) {
        Objects.requireNonNull(cooldownTracker, "cooldownTracker");
        Objects.requireNonNull(playerId, "playerId");
        cooldownTracker.pruneExpired(nowMs, cooldownMs);

        Optional<String> selected = selectSound(
                rules, pool, defaultSound, cause, killerType, chance, chanceRoll, weightRoll
        );
        if (selected.isEmpty()) {
            return Optional.empty();
        }
        if (!cooldownTracker.tryAcquire(playerId, nowMs, cooldownMs)) {
            return Optional.empty();
        }
        return selected;
    }

    /**
     * Decides which sound key (if any) to play using {@link RandomGenerator} and acquires cooldown
     * ONLY if playback is chosen. Probability misses return empty without consuming cooldown.
     */
    public static Optional<String> selectSoundWithCooldown(
            List<DeathRule> rules,
            List<SoundPoolEntry> pool,
            String defaultSound,
            String cause,
            String killerType,
            double chance,
            RandomGenerator random,
            CooldownTracker cooldownTracker,
            UUID playerId,
            long nowMs,
            long cooldownMs
    ) {
        Objects.requireNonNull(random, "random");
        Objects.requireNonNull(cooldownTracker, "cooldownTracker");
        Objects.requireNonNull(playerId, "playerId");
        cooldownTracker.pruneExpired(nowMs, cooldownMs);

        Optional<String> selected = selectSound(
                rules, pool, defaultSound, cause, killerType, chance, random
        );
        if (selected.isEmpty()) {
            return Optional.empty();
        }
        if (!cooldownTracker.tryAcquire(playerId, nowMs, cooldownMs)) {
            return Optional.empty();
        }
        return selected;
    }

    private static List<SoundPoolEntry> collectValidEntries(List<SoundPoolEntry> pool) {
        if (pool == null || pool.isEmpty()) {
            return List.of();
        }
        List<SoundPoolEntry> valid = new ArrayList<>(pool.size());
        for (SoundPoolEntry entry : pool) {
            if (entry != null && entry.isValid()) {
                valid.add(entry);
            }
        }
        return valid;
    }

    private static boolean isNonBlank(String value) {
        return value != null && !value.isBlank();
    }
}
