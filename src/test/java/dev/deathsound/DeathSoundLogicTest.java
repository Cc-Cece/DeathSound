package dev.deathsound;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.EntityType;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.random.RandomGenerator;

/**
 * Standalone assertion-based unit test runner executed by Gradle {@code check} with {@code -ea}.
 */
public final class DeathSoundLogicTest {

    private static final float EPS = 1e-5f;
    private static final double DOUBLE_EPS = 1e-9;

    public static void main(String[] args) {
        testAttenuationCalculator();
        testCooldownTracker();
        testDeathRuleMatcher();
        testResourcePackTracker();
        testChanceBoundariesAndClamping();
        testWeightedPoolSelectionAndFallback();
        testRulePrioritySkipsChanceAndPool();
        testCooldownWithChanceOrdering();
        testConfigLoadingChanceAndPool();
        testPlaybackModeRoutingAndVictimKeyDerivation();
        testConfigLoadingVictimSoundSuffix();
        testDanceMotion();
        testDanceEligibility();
        testTestCommandArgsAndTabComplete();
        testConfigLoadingDanceSettings();
        System.out.println("All DeathSound logic tests passed!");
    }

    private static void testAttenuationCalculator() {
        // Distance 0 -> base volume
        assertApprox(1.0f, AttenuationCalculator.calculateVolume(0.0, 32.0, 1.0f, 0.05f, true), "distance 0");

        // Midpoint -> average of baseVolume and minVolume: (1.0 + 0.05) / 2 = 0.525
        assertApprox(0.525f, AttenuationCalculator.calculateVolume(16.0, 32.0, 1.0f, 0.05f, true), "midpoint");

        // Edge (distance == radius) -> minVolume
        assertApprox(0.05f, AttenuationCalculator.calculateVolume(32.0, 32.0, 1.0f, 0.05f, true), "exact radius edge");

        // Beyond radius -> 0
        assertApprox(0.0f, AttenuationCalculator.calculateVolume(32.01, 32.0, 1.0f, 0.05f, true), "beyond radius");

        // minVolume == 0 -> linear drop to 0 at edge
        assertApprox(0.5f, AttenuationCalculator.calculateVolume(16.0, 32.0, 1.0f, 0.0f, true), "minVolume 0 midpoint");
        assertApprox(0.0f, AttenuationCalculator.calculateVolume(32.0, 32.0, 1.0f, 0.0f, true), "minVolume 0 edge");

        // Attenuation disabled -> constant baseVolume inside radius, 0 outside
        assertApprox(0.8f, AttenuationCalculator.calculateVolume(31.5, 32.0, 0.8f, 0.05f, false), "attenuation disabled inside");
        assertApprox(0.0f, AttenuationCalculator.calculateVolume(33.0, 32.0, 0.8f, 0.05f, false), "attenuation disabled outside");

        // Zero radius -> only distance 0 hears sound
        assertApprox(1.0f, AttenuationCalculator.calculateVolume(0.0, 0.0, 1.0f, 0.05f, true), "radius 0 at distance 0");
        assertApprox(0.0f, AttenuationCalculator.calculateVolume(0.1, 0.0, 1.0f, 0.05f, true), "radius 0 at distance > 0");

        // Clamping: minVolume > baseVolume should cap at baseVolume; negative distance clamps to 0
        assertApprox(0.6f, AttenuationCalculator.calculateVolume(16.0, 32.0, 0.6f, 0.9f, true), "minVolume clamped to baseVolume");
        assertApprox(1.0f, AttenuationCalculator.calculateVolume(-5.0, 32.0, 1.0f, 0.05f, true), "negative distance clamped to 0");

        // Invalid inputs
        assertApprox(0.0f, AttenuationCalculator.calculateVolume(Double.NaN, 32.0, 1.0f, 0.05f, true), "NaN distance");
        assertApprox(0.0f, AttenuationCalculator.calculateVolume(5.0, -1.0, 1.0f, 0.05f, true), "negative radius");
        assertApprox(0.0f, AttenuationCalculator.calculateVolume(5.0, 32.0, 0.0f, 0.05f, true), "zero baseVolume");
    }

    private static void testCooldownTracker() {
        CooldownTracker tracker = new CooldownTracker();
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        long cooldownMs = 10_000L;

        // First trigger succeeds
        assert tracker.tryAcquire(alice, 1_000L, cooldownMs) : "First acquire should succeed";
        assert tracker.remainingCooldownMs(alice, 1_000L, cooldownMs) == 10_000L : "Full cooldown right after trigger";

        // Within cooldown -> blocked, and timer must NOT reset
        assert !tracker.tryAcquire(alice, 5_000L, cooldownMs) : "Acquire during cooldown should fail";
        assert tracker.remainingCooldownMs(alice, 5_000L, cooldownMs) == 6_000L : "Remaining cooldown should be 6000ms";
        assert !tracker.tryAcquire(alice, 10_999L, cooldownMs) : "Acquire 1ms before expiry should fail";

        // Independent player is unaffected
        assert tracker.tryAcquire(bob, 5_000L, cooldownMs) : "Other player should not be blocked";

        // Exact boundary -> succeeds
        assert tracker.tryAcquire(alice, 11_000L, cooldownMs) : "Acquire at exact boundary should succeed";
        assert !tracker.tryAcquire(alice, 15_000L, cooldownMs) : "New cooldown window active";

        // Cooldown disabled (<= 0) always succeeds
        assert tracker.tryAcquire(alice, 15_001L, 0L) : "Zero cooldown should always succeed";
        assert tracker.remainingCooldownMs(alice, 15_001L, 0L) == 0L : "Remaining is 0 when disabled";

        // Prune expired entries
        tracker.pruneExpired(16_000L, cooldownMs); // bob expired (5000 + 10000 <= 16000), alice still active (11000 + 10000 > 16000)
        assert tracker.trackedCount() == 1 : "Only Alice should remain after pruning expired entries";

        tracker.clear(alice);
        assert tracker.tryAcquire(alice, 16_001L, cooldownMs) : "Acquire after clear should succeed";
    }

    private static void testDeathRuleMatcher() {
        String defaultSound = "deathsound:death.default";

        // Empty rules -> default sound
        assertEquals(defaultSound, DeathRuleMatcher.resolveSound(List.of(), defaultSound, "FALL", null), "empty rules");
        assert DeathRuleMatcher.matchRule(List.of(), "FALL", null).isEmpty() : "empty rules matchRule empty";

        List<DeathRule> rules = List.of(
                DeathRule.of("FALL", null, "deathsound:death.fall", 10),
                DeathRule.of("ENTITY_ATTACK", null, "deathsound:death.melee", 10),
                DeathRule.of("ENTITY_ATTACK", "PLAYER", "deathsound:death.pvp", 10),
                DeathRule.of(null, "CREEPER", "deathsound:death.creeper", 15),
                DeathRule.of("VOID", "*", "deathsound:death.void", 5),
                DeathRule.of("LAVA", null, "   ", 100), // blank sound ignored
                DeathRule.of("ENTITY_EXPLOSION", "CREEPER", "deathsound:death.creeper_boom", 20)
        );

        // Unmatched cause -> default
        assertEquals(defaultSound, DeathRuleMatcher.resolveSound(rules, defaultSound, "DROWNING", null), "unmatched -> default");
        assert DeathRuleMatcher.matchRule(rules, "DROWNING", null).isEmpty() : "unmatched matchRule empty";

        // Blank sound rule ignored -> falls back to default
        assertEquals(defaultSound, DeathRuleMatcher.resolveSound(rules, defaultSound, "LAVA", null), "blank sound rule ignored");

        // Case-insensitive cause match
        assertEquals("deathsound:death.fall", DeathRuleMatcher.resolveSound(rules, defaultSound, "fall", null), "case-insensitive cause");

        // Specificity tie-break at same priority (10): ENTITY_ATTACK+PLAYER beats ENTITY_ATTACK only
        assertEquals("deathsound:death.pvp", DeathRuleMatcher.resolveSound(rules, defaultSound, "ENTITY_ATTACK", "PLAYER"), "specificity tie-break");

        // ENTITY_ATTACK by ZOMBIE falls back to cause-only rule
        assertEquals("deathsound:death.melee", DeathRuleMatcher.resolveSound(rules, defaultSound, "ENTITY_ATTACK", "ZOMBIE"), "cause-only match");

        // Higher priority wins: Creeper explosion (prio 20) beats killer-only Creeper (prio 15)
        assertEquals("deathsound:death.creeper_boom", DeathRuleMatcher.resolveSound(rules, defaultSound, "ENTITY_EXPLOSION", "CREEPER"), "priority wins");

        // Killer-only match (any cause)
        assertEquals("deathsound:death.creeper", DeathRuleMatcher.resolveSound(rules, defaultSound, "BLOCK_EXPLOSION", "CREEPER"), "killer-only match");

        // Wildcard killer-type "*" matches null or any killer
        assertEquals("deathsound:death.void", DeathRuleMatcher.resolveSound(rules, defaultSound, "VOID", null), "wildcard killer null");
        assertEquals("deathsound:death.void", DeathRuleMatcher.resolveSound(rules, defaultSound, "VOID", "PLAYER"), "wildcard killer player");

        // Same priority & same specificity -> earlier rule in list wins
        List<DeathRule> tieRules = List.of(
                DeathRule.of("FALL", null, "deathsound:death.first", 10),
                DeathRule.of("FALL", null, "deathsound:death.second", 10)
        );
        assertEquals("deathsound:death.first", DeathRuleMatcher.resolveSound(tieRules, defaultSound, "FALL", null), "declaration order tie-break");
    }

    private static void testResourcePackTracker() {
        ResourcePackTracker tracker = new ResourcePackTracker();
        UUID player = UUID.randomUUID();
        UUID expectedPack = ResourcePackTracker.packUuidForUrl("https://example.com/deathsound.zip");
        UUID otherPack = ResourcePackTracker.packUuidForUrl("https://example.com/other.zip");

        assert expectedPack != null : "Non-blank URL should produce UUID";
        assert ResourcePackTracker.packUuidForUrl("   ") == null : "Blank URL should produce null UUID";

        // Unknown player -> false
        assert !tracker.hasResourcePack(player) : "Unknown player should not have resource pack";

        // ACCEPTED / DOWNLOADED alone do not mark as loaded
        tracker.onStatus(player, expectedPack, expectedPack, PlayerResourcePackStatusEvent.Status.ACCEPTED);
        assert !tracker.hasResourcePack(player) : "ACCEPTED should not mark loaded";
        tracker.onStatus(player, expectedPack, expectedPack, PlayerResourcePackStatusEvent.Status.DOWNLOADED);
        assert !tracker.hasResourcePack(player) : "DOWNLOADED should not mark loaded";

        // Unrelated pack ID is ignored when expectedPack is set
        tracker.onStatus(player, otherPack, expectedPack, PlayerResourcePackStatusEvent.Status.SUCCESSFULLY_LOADED);
        assert !tracker.hasResourcePack(player) : "Different pack UUID should be ignored";

        // Matching pack SUCCESSFULLY_LOADED -> true
        tracker.onStatus(player, expectedPack, expectedPack, PlayerResourcePackStatusEvent.Status.SUCCESSFULLY_LOADED);
        assert tracker.hasResourcePack(player) : "SUCCESSFULLY_LOADED should mark loaded";

        // Failure/decline/discard resets to false
        tracker.onStatus(player, expectedPack, expectedPack, PlayerResourcePackStatusEvent.Status.FAILED_RELOAD);
        assert !tracker.hasResourcePack(player) : "FAILED_RELOAD should mark not loaded";

        tracker.onStatus(player, expectedPack, expectedPack, PlayerResourcePackStatusEvent.Status.SUCCESSFULLY_LOADED);
        tracker.onStatus(player, expectedPack, expectedPack, PlayerResourcePackStatusEvent.Status.DECLINED);
        assert !tracker.hasResourcePack(player) : "DECLINED should mark not loaded";

        // When expectedPack is null (no URL configured), accept server-level pack status
        tracker.onStatus(player, otherPack, null, PlayerResourcePackStatusEvent.Status.SUCCESSFULLY_LOADED);
        assert tracker.hasResourcePack(player) : "Null expectedPack should accept any pack status";

        // Remove on quit
        tracker.remove(player);
        assert !tracker.hasResourcePack(player) : "Removed player should reset to false";

        // SHA-1 parsing
        assert ResourcePackTracker.parseSha1Hex("") == null : "Empty SHA-1 -> null";
        assert ResourcePackTracker.parseSha1Hex(null) == null : "Null SHA-1 -> null";
        byte[] sha1 = ResourcePackTracker.parseSha1Hex("0123456789abcdefABCDEF0123456789abcdef01");
        assert sha1 != null && sha1.length == 20 : "Valid SHA-1 -> 20 bytes";
        assert (sha1[0] & 0xFF) == 0x01 && (sha1[19] & 0xFF) == 0x01 : "SHA-1 byte decoding mismatch";

        boolean threw = false;
        try {
            ResourcePackTracker.parseSha1Hex("not-a-valid-sha1");
        } catch (IllegalArgumentException expected) {
            threw = true;
        }
        assert threw : "Invalid SHA-1 should throw IllegalArgumentException";
    }

    private static void testChanceBoundariesAndClamping() {
        // Clamping [0.0, 1.0]
        assertDoubleApprox(0.0, DeathSoundSelector.clampChance(-1.0), "clamp -1");
        assertDoubleApprox(0.0, DeathSoundSelector.clampChance(-0.0001), "clamp negative epsilon");
        assertDoubleApprox(0.0, DeathSoundSelector.clampChance(0.0), "clamp 0");
        assertDoubleApprox(0.35, DeathSoundSelector.clampChance(0.35), "clamp mid");
        assertDoubleApprox(1.0, DeathSoundSelector.clampChance(1.0), "clamp 1");
        assertDoubleApprox(1.0, DeathSoundSelector.clampChance(1.5), "clamp >1");
        assertDoubleApprox(1.0, DeathSoundSelector.clampChance(Double.POSITIVE_INFINITY), "clamp +inf");
        assertDoubleApprox(0.0, DeathSoundSelector.clampChance(Double.NEGATIVE_INFINITY), "clamp -inf");
        assertDoubleApprox(0.0, DeathSoundSelector.clampChance(Double.NaN), "clamp NaN");

        // Boundary: chance == 0 never plays (even at roll == 0.0)
        assert !DeathSoundSelector.shouldTrigger(0.0, 0.0) : "chance=0, roll=0 must not trigger";
        assert !DeathSoundSelector.shouldTrigger(-0.5, 0.0) : "clamped chance=0 must not trigger";

        // Boundary: chance == 1 always plays for any valid roll in [0.0, 1.0)
        assert DeathSoundSelector.shouldTrigger(1.0, 0.0) : "chance=1, roll=0 must trigger";
        assert DeathSoundSelector.shouldTrigger(1.0, Math.nextDown(1.0)) : "chance=1, roll=nextDown(1) must trigger";
        assert DeathSoundSelector.shouldTrigger(2.0, Math.nextDown(1.0)) : "clamped chance=1 must trigger";
        assert !DeathSoundSelector.shouldTrigger(1.0, 1.0) : "roll==chance (1.0>=1.0) must not trigger";

        // Exact equality boundary: roll == chance -> does NOT play; just below -> plays
        assert !DeathSoundSelector.shouldTrigger(0.5, 0.5) : "roll == chance (0.5) must not trigger";
        assert DeathSoundSelector.shouldTrigger(0.5, Math.nextDown(0.5)) : "roll < chance must trigger";
        assert !DeathSoundSelector.shouldTrigger(0.5, Math.nextUp(0.5)) : "roll > chance must not trigger";
        assert !DeathSoundSelector.shouldTrigger(0.25, 0.25) : "roll == chance (0.25) must not trigger";
        assert !DeathSoundSelector.shouldTrigger(0.5, Double.NaN) : "NaN roll must not trigger";

        // selectSound with explicit rolls on chance boundaries
        List<SoundPoolEntry> singlePool = List.of(SoundPoolEntry.of("deathsound:death.default", 1));
        assert DeathSoundSelector.selectSound(
                List.of(), singlePool, "deathsound:death.default", "FALL", null, 0.0, 0.0, 0.0
        ).isEmpty() : "chance=0 selectSound must return empty";
        assertEquals(
                "deathsound:death.default",
                DeathSoundSelector.selectSound(
                        List.of(), singlePool, "deathsound:death.default", "FALL", null, 1.0, Math.nextDown(1.0), 0.0
                ).orElse(""),
                "chance=1 selectSound must play"
        );
        assert DeathSoundSelector.selectSound(
                List.of(), singlePool, "deathsound:death.default", "FALL", null, 0.4, 0.4, 0.0
        ).isEmpty() : "roll==chance selectSound must return empty";
        assertEquals(
                "deathsound:death.default",
                DeathSoundSelector.selectSound(
                        List.of(), singlePool, "deathsound:death.default", "FALL", null, 0.4, 0.399999, 0.0
                ).orElse(""),
                "roll<chance selectSound must play"
        );

        // Seeded RandomGenerator statistical check for chance=0.3
        RandomGenerator rng = new Random(42L);
        int hits = 0;
        int trials = 20_000;
        for (int i = 0; i < trials; i++) {
            if (DeathSoundSelector.selectSound(
                    List.of(), singlePool, "deathsound:death.default", "DROWNING", null, 0.3, rng
            ).isPresent()) {
                hits++;
            }
        }
        double hitRate = (double) hits / trials;
        assert hitRate > 0.28 && hitRate < 0.32 : "Expected ~0.30 hit rate, got " + hitRate;
    }

    private static void testWeightedPoolSelectionAndFallback() {
        String defaultSound = "deathsound:death.default";

        // Default single entry pool
        List<SoundPoolEntry> singlePool = List.of(SoundPoolEntry.of(defaultSound, 1));
        assertEquals(defaultSound, DeathSoundSelector.selectFromPool(singlePool, defaultSound, 0.0), "single pool 0.0");
        assertEquals(defaultSound, DeathSoundSelector.selectFromPool(singlePool, defaultSound, 0.5), "single pool 0.5");
        assertEquals(defaultSound, DeathSoundSelector.selectFromPool(singlePool, defaultSound, Math.nextDown(1.0)), "single pool edge");

        // Multi-entry deterministic boundary selection: weights 1, 3, 6 (total 10 -> [0,0.1), [0.1,0.4), [0.4,1.0))
        List<SoundPoolEntry> weightedPool = List.of(
                SoundPoolEntry.of("deathsound:death.a", 1),
                SoundPoolEntry.of("deathsound:death.b", 3),
                SoundPoolEntry.of("deathsound:death.c", 6)
        );
        assertEquals("deathsound:death.a", DeathSoundSelector.selectFromPool(weightedPool, defaultSound, 0.0), "weight roll 0.0");
        assertEquals("deathsound:death.a", DeathSoundSelector.selectFromPool(weightedPool, defaultSound, 0.0999999), "weight roll < 0.1");
        assertEquals("deathsound:death.b", DeathSoundSelector.selectFromPool(weightedPool, defaultSound, 0.1), "weight roll == 0.1");
        assertEquals("deathsound:death.b", DeathSoundSelector.selectFromPool(weightedPool, defaultSound, 0.3999999), "weight roll < 0.4");
        assertEquals("deathsound:death.c", DeathSoundSelector.selectFromPool(weightedPool, defaultSound, 0.4), "weight roll == 0.4");
        assertEquals("deathsound:death.c", DeathSoundSelector.selectFromPool(weightedPool, defaultSound, Math.nextDown(1.0)), "weight roll near 1.0");
        assertEquals("deathsound:death.c", DeathSoundSelector.selectFromPool(weightedPool, defaultSound, 1.0), "weight roll 1.0 clamped");

        // Fractional weights: 0.5 vs 1.5 (total 2.0 -> cutoff 0.25)
        List<SoundPoolEntry> fractionalPool = List.of(
                SoundPoolEntry.of("deathsound:death.x", 0.5),
                SoundPoolEntry.of("deathsound:death.y", 1.5)
        );
        assertEquals("deathsound:death.x", DeathSoundSelector.selectFromPool(fractionalPool, defaultSound, 0.2499), "fractional x");
        assertEquals("deathsound:death.y", DeathSoundSelector.selectFromPool(fractionalPool, defaultSound, 0.25), "fractional y");

        // Statistical distribution check with seeded RandomGenerator
        RandomGenerator rng = new Random(12345L);
        Map<String, Integer> counts = new HashMap<>();
        int samples = 20_000;
        for (int i = 0; i < samples; i++) {
            String picked = DeathSoundSelector.selectFromPool(weightedPool, defaultSound, rng);
            counts.merge(picked, 1, Integer::sum);
        }
        double rateA = counts.getOrDefault("deathsound:death.a", 0) / (double) samples;
        double rateB = counts.getOrDefault("deathsound:death.b", 0) / (double) samples;
        double rateC = counts.getOrDefault("deathsound:death.c", 0) / (double) samples;
        assert Math.abs(rateA - 0.10) < 0.02 : "Expected A ~0.10, got " + rateA;
        assert Math.abs(rateB - 0.30) < 0.02 : "Expected B ~0.30, got " + rateB;
        assert Math.abs(rateC - 0.60) < 0.02 : "Expected C ~0.60, got " + rateC;

        // Pool fallback: null / empty / all-invalid -> defaultSound
        assertEquals(defaultSound, DeathSoundSelector.selectFromPool(null, defaultSound, 0.5), "null pool fallback");
        assertEquals(defaultSound, DeathSoundSelector.selectFromPool(List.of(), defaultSound, 0.5), "empty pool fallback");

        List<SoundPoolEntry> allInvalid = new ArrayList<>();
        allInvalid.add(null);
        allInvalid.add(SoundPoolEntry.of("", 5));
        allInvalid.add(SoundPoolEntry.of("   ", 5));
        allInvalid.add(SoundPoolEntry.of("deathsound:death.zero", 0));
        allInvalid.add(SoundPoolEntry.of("deathsound:death.neg", -3));
        allInvalid.add(SoundPoolEntry.of("deathsound:death.nan", Double.NaN));
        allInvalid.add(SoundPoolEntry.of("deathsound:death.inf", Double.POSITIVE_INFINITY));
        assertEquals(defaultSound, DeathSoundSelector.selectFromPool(allInvalid, defaultSound, 0.5), "all-invalid pool fallback");
        assertEquals(defaultSound, DeathSoundSelector.selectFromPool(allInvalid, defaultSound, rng), "all-invalid pool RNG fallback");

        // Mixed valid & invalid entries -> invalid entries are ignored
        List<SoundPoolEntry> mixedPool = List.of(
                SoundPoolEntry.of("", 100),
                SoundPoolEntry.of("deathsound:death.bad", 0),
                SoundPoolEntry.of("deathsound:death.neg", -10),
                SoundPoolEntry.of("deathsound:death.valid1", 1),
                SoundPoolEntry.of("deathsound:death.valid2", 3)
        );
        assertEquals("deathsound:death.valid1", DeathSoundSelector.selectFromPool(mixedPool, defaultSound, 0.24), "mixed valid1");
        assertEquals("deathsound:death.valid2", DeathSoundSelector.selectFromPool(mixedPool, defaultSound, 0.25), "mixed valid2");
    }

    private static void testRulePrioritySkipsChanceAndPool() {
        List<DeathRule> rules = List.of(
                DeathRule.of("FALL", null, "deathsound:death.fall", 10),
                DeathRule.of("ENTITY_ATTACK", "PLAYER", "deathsound:death.pvp", 20)
        );
        List<SoundPoolEntry> pool = List.of(
                SoundPoolEntry.of("deathsound:death.pool1", 1),
                SoundPoolEntry.of("deathsound:death.pool2", 1)
        );
        String defaultSound = "deathsound:death.default";

        // Even when chance == 0.0 and roll == 0.99, matching rule MUST play and skip chance & pool
        Optional<String> fallResult = DeathSoundSelector.selectSound(
                rules, pool, defaultSound, "FALL", null, 0.0, 0.99, 0.5
        );
        assertEquals("deathsound:death.fall", fallResult.orElse(""), "rule skips chance=0 and pool");

        Optional<String> pvpResult = DeathSoundSelector.selectSound(
                rules, pool, defaultSound, "ENTITY_ATTACK", "PLAYER", 0.0, 0.99, 0.5
        );
        assertEquals("deathsound:death.pvp", pvpResult.orElse(""), "pvp rule skips chance=0 and pool");

        // Verify RandomGenerator is NOT even called when a rule matches
        RandomGenerator throwingRng = new RandomGenerator() {
            @Override
            public long nextLong() {
                throw new AssertionError("RNG must not be called when a death rule matches");
            }
        };
        Optional<String> ruleWithThrowingRng = DeathSoundSelector.selectSound(
                rules, pool, defaultSound, "FALL", null, 0.1, throwingRng
        );
        assertEquals("deathsound:death.fall", ruleWithThrowingRng.orElse(""), "rule match must not invoke RNG");

        // Unmatched cause respects chance=0 -> empty
        assert DeathSoundSelector.selectSound(
                rules, pool, defaultSound, "DROWNING", null, 0.0, 0.0, 0.0
        ).isEmpty() : "unmatched cause obeys chance=0";

        // Unmatched cause with chance hit picks from pool
        assertEquals(
                "deathsound:death.pool2",
                DeathSoundSelector.selectSound(
                        rules, pool, defaultSound, "DROWNING", null, 0.5, 0.1, 0.75
                ).orElse(""),
                "unmatched cause picks from pool"
        );
    }

    private static void testCooldownWithChanceOrdering() {
        CooldownTracker tracker = new CooldownTracker();
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        long cooldownMs = 10_000L;

        List<DeathRule> rules = List.of(DeathRule.of("FALL", null, "deathsound:death.fall", 10));
        List<SoundPoolEntry> pool = List.of(SoundPoolEntry.of("deathsound:death.pool", 1));
        String defaultSound = "deathsound:death.default";

        // t=1000: chance misses (roll=0.5 >= chance=0.5) -> must NOT play AND must NOT consume cooldown
        Optional<String> miss1 = DeathSoundSelector.selectSoundWithCooldown(
                rules, pool, defaultSound, "DROWNING", null, 0.5, 0.5, 0.0,
                tracker, alice, 1_000L, cooldownMs
        );
        assert miss1.isEmpty() : "Chance miss must not play";
        assert tracker.remainingCooldownMs(alice, 1_000L, cooldownMs) == 0L : "Chance miss must not consume cooldown";
        assert tracker.trackedCount() == 0 : "No cooldown entry should be recorded on miss";

        // t=1500: chance hits (roll=0.49 < 0.5) -> succeeds immediately because previous miss did NOT consume cooldown
        Optional<String> hit1 = DeathSoundSelector.selectSoundWithCooldown(
                rules, pool, defaultSound, "DROWNING", null, 0.5, 0.49, 0.0,
                tracker, alice, 1_500L, cooldownMs
        );
        assertEquals("deathsound:death.pool", hit1.orElse(""), "Hit right after miss must succeed");
        assert tracker.remainingCooldownMs(alice, 1_500L, cooldownMs) == 10_000L : "Play must acquire cooldown";

        // t=5000: within cooldown, chance hits -> blocked by cooldown and timer must NOT reset
        Optional<String> blockedHit = DeathSoundSelector.selectSoundWithCooldown(
                rules, pool, defaultSound, "DROWNING", null, 1.0, 0.0, 0.0,
                tracker, alice, 5_000L, cooldownMs
        );
        assert blockedHit.isEmpty() : "Hit during cooldown must be blocked";
        assert tracker.remainingCooldownMs(alice, 5_000L, cooldownMs) == 6_500L : "Blocked hit must not reset cooldown";

        // t=6000: within cooldown, death rule matches -> still blocked by cooldown and timer must NOT reset
        Optional<String> blockedRule = DeathSoundSelector.selectSoundWithCooldown(
                rules, pool, defaultSound, "FALL", null, 0.0, 0.99, 0.0,
                tracker, alice, 6_000L, cooldownMs
        );
        assert blockedRule.isEmpty() : "Rule match during cooldown must be blocked";
        assert tracker.remainingCooldownMs(alice, 6_000L, cooldownMs) == 5_500L : "Blocked rule must not reset cooldown";

        // t=7000: within cooldown, chance misses -> does not disturb active cooldown
        Optional<String> missDuringCooldown = DeathSoundSelector.selectSoundWithCooldown(
                rules, pool, defaultSound, "DROWNING", null, 0.5, 0.8, 0.0,
                tracker, alice, 7_000L, cooldownMs
        );
        assert missDuringCooldown.isEmpty() : "Miss during cooldown returns empty";
        assert tracker.remainingCooldownMs(alice, 7_000L, cooldownMs) == 4_500L : "Miss during cooldown must not change remaining time";

        // t=11500: exact expiry (1500 + 10000) -> rule match succeeds and starts new cooldown
        Optional<String> ruleAfterExpiry = DeathSoundSelector.selectSoundWithCooldown(
                rules, pool, defaultSound, "FALL", null, 0.0, 0.99, 0.0,
                tracker, alice, 11_500L, cooldownMs
        );
        assertEquals("deathsound:death.fall", ruleAfterExpiry.orElse(""), "Rule match after cooldown expiry must succeed");
        assert tracker.remainingCooldownMs(alice, 11_500L, cooldownMs) == 10_000L : "Rule playback must acquire cooldown";

        // Other player is independent
        Optional<String> bobHit = DeathSoundSelector.selectSoundWithCooldown(
                rules, pool, defaultSound, "DROWNING", null, 1.0, new Random(7L),
                tracker, bob, 11_600L, cooldownMs
        );
        assertEquals("deathsound:death.pool", bobHit.orElse(""), "Other player should not share cooldown");
    }

    private static void testConfigLoadingChanceAndPool() {
        // 1. Load bundled default config.yml (clear fallback-sound to avoid Bukkit Registry bootstrap in unit tests)
        YamlConfiguration bundled = loadBundledConfig();
        bundled.set("fallback-sound", "");
        WarningCapture capture0 = new WarningCapture();
        DeathSoundConfig defaultCfg = DeathSoundConfig.load(bundled, capture0.logger);
        assertDoubleApprox(1.0, defaultCfg.chance(), "bundled default chance");
        assert defaultCfg.pool().size() == 1 : "bundled default pool should have 1 entry";
        assertEquals("deathsound:death.default", defaultCfg.pool().get(0).sound(), "bundled default pool sound");
        assertDoubleApprox(1.0, defaultCfg.pool().get(0).weight(), "bundled default pool weight");
        assert capture0.warnings.isEmpty() : "bundled default config should emit no warnings: " + capture0.warnings;

        // 2. Omitted chance & pool -> chance=1.0, empty pool (falls back to default-sound)
        YamlConfiguration minimal = new YamlConfiguration();
        minimal.set("fallback-sound", "");
        minimal.set("default-sound", "deathsound:death.custom_default");
        WarningCapture capture1 = new WarningCapture();
        DeathSoundConfig minimalCfg = DeathSoundConfig.load(minimal, capture1.logger);
        assertDoubleApprox(1.0, minimalCfg.chance(), "omitted chance defaults to 1.0");
        assert minimalCfg.pool().isEmpty() : "omitted pool is empty";
        assertEquals(
                "deathsound:death.custom_default",
                DeathSoundSelector.selectFromPool(minimalCfg.pool(), minimalCfg.defaultSound(), 0.5),
                "empty pool falls back to default-sound"
        );
        assert capture1.warnings.isEmpty() : "omitted chance/pool should not warn";

        // 3. Chance clamping with warnings
        YamlConfiguration lowChance = new YamlConfiguration();
        lowChance.set("fallback-sound", "");
        lowChance.set("chance", -0.25);
        WarningCapture captureLow = new WarningCapture();
        DeathSoundConfig lowCfg = DeathSoundConfig.load(lowChance, captureLow.logger);
        assertDoubleApprox(0.0, lowCfg.chance(), "negative chance clamped to 0.0");
        assert !captureLow.warnings.isEmpty() : "negative chance should warn";

        YamlConfiguration highChance = new YamlConfiguration();
        highChance.set("fallback-sound", "");
        highChance.set("chance", 1.75);
        WarningCapture captureHigh = new WarningCapture();
        DeathSoundConfig highCfg = DeathSoundConfig.load(highChance, captureHigh.logger);
        assertDoubleApprox(1.0, highCfg.chance(), ">1 chance clamped to 1.0");
        assert !captureHigh.warnings.isEmpty() : ">1 chance should warn";

        // 4. Mixed valid & invalid pool entries -> invalid ignored with warnings
        YamlConfiguration mixedYaml = loadYaml("""
                fallback-sound: ""
                default-sound: "deathsound:death.fallback_default"
                chance: 0.75
                pool:
                  - sound: "deathsound:death.one"
                    weight: 2
                  - sound: ""
                    weight: 5
                  - sound: "   "
                    weight: 3
                  - sound: "deathsound:death.zero"
                    weight: 0
                  - sound: "deathsound:death.negative"
                    weight: -1.5
                  - sound: "deathsound:death.badweight"
                    weight: "not-a-number"
                  - sound: "deathsound:death.two"
                    weight: 4.5
                """);
        WarningCapture captureMixed = new WarningCapture();
        DeathSoundConfig mixedCfg = DeathSoundConfig.load(mixedYaml, captureMixed.logger);
        assertDoubleApprox(0.75, mixedCfg.chance(), "mixed chance 0.75");
        assert mixedCfg.pool().size() == 2 : "expected 2 valid pool entries, got " + mixedCfg.pool().size();
        assertEquals("deathsound:death.one", mixedCfg.pool().get(0).sound(), "mixed entry 0 sound");
        assertDoubleApprox(2.0, mixedCfg.pool().get(0).weight(), "mixed entry 0 weight");
        assertEquals("deathsound:death.two", mixedCfg.pool().get(1).sound(), "mixed entry 1 sound");
        assertDoubleApprox(4.5, mixedCfg.pool().get(1).weight(), "mixed entry 1 weight");
        assert captureMixed.warnings.size() == 5 : "expected 5 warnings for 5 invalid pool entries, got " + captureMixed.warnings.size();

        // 5. All-invalid pool -> warns and falls back to default-sound
        YamlConfiguration allInvalidYaml = loadYaml("""
                fallback-sound: ""
                default-sound: "deathsound:death.safe_default"
                pool:
                  - sound: ""
                    weight: 1
                  - sound: "deathsound:death.nope"
                    weight: 0
                  - sound: "deathsound:death.neg"
                    weight: -2
                """);
        WarningCapture captureInvalid = new WarningCapture();
        DeathSoundConfig invalidCfg = DeathSoundConfig.load(allInvalidYaml, captureInvalid.logger);
        assert invalidCfg.pool().isEmpty() : "all-invalid pool should parse to empty list";
        assert captureInvalid.warnings.size() >= 4 : "all-invalid pool should warn per entry + fallback";
        assertEquals(
                "deathsound:death.safe_default",
                DeathSoundSelector.selectSound(
                        invalidCfg.rules(),
                        invalidCfg.pool(),
                        invalidCfg.defaultSound(),
                        "DROWNING",
                        null,
                        invalidCfg.chance(),
                        0.0,
                        0.5
                ).orElse(""),
                "all-invalid pool must fall back to default-sound"
        );
    }

    private static void testPlaybackModeRoutingAndVictimKeyDerivation() {
        UUID victimId = UUID.randomUUID();
        UUID nearbyId = UUID.randomUUID();

        // Victim uses fixed death-location playback with stereo victim sound key
        PlaybackMode victimMode = PlaybackMode.forDeathListener(victimId, victimId);
        assert victimMode == PlaybackMode.FIXED_LOCATION : "Victim must use FIXED_LOCATION playback";
        assert victimMode.isFixedLocation() : "Victim playback mode must report fixed-location";
        assert victimMode.usesVictimSoundKey() : "Victim playback mode must use victim sound key";

        // Nearby listeners keep entity-bound mono playback with plugin distance attenuation
        PlaybackMode nearbyMode = PlaybackMode.forDeathListener(victimId, nearbyId);
        assert nearbyMode == PlaybackMode.ENTITY_ATTENUATED : "Nearby listener must use ENTITY_ATTENUATED playback";
        assert !nearbyMode.isFixedLocation() : "Nearby playback mode must report entity-bound";
        assert !nearbyMode.usesVictimSoundKey() : "Nearby playback mode must keep base mono sound key";

        // /ds test simulates victim at target's current coordinates with victim sound key
        PlaybackMode testMode = PlaybackMode.forTest();
        assert testMode == PlaybackMode.FIXED_LOCATION : "/ds test must use FIXED_LOCATION playback";
        assert testMode.isFixedLocation() : "/ds test playback mode must report fixed-location";
        assert testMode.usesVictimSoundKey() : "/ds test playback mode must use victim sound key";

        // Victim sound key derivation
        assertEquals(
                "deathsound:death.default.victim",
                PlaybackMode.deriveVictimSoundKey("deathsound:death.default", ".victim"),
                "Default key + .victim suffix"
        );
        assertEquals(
                "deathsound:death.fall.victim",
                PlaybackMode.deriveVictimSoundKey("deathsound:death.fall", ".victim"),
                "Rule/pool key + .victim suffix"
        );
        assertEquals(
                "deathsound:death.default.stereo",
                PlaybackMode.deriveVictimSoundKey("deathsound:death.default", ".stereo"),
                "Custom victim suffix"
        );
        assertEquals(
                "deathsound:death.default.victim",
                PlaybackMode.deriveVictimSoundKey("  deathsound:death.default  ", "  .victim  "),
                "Trimmed key and suffix"
        );
        assertEquals(
                "deathsound:death.default.victim",
                PlaybackMode.deriveVictimSoundKey("deathsound:death.default.victim", ".victim"),
                "Avoid double-appending suffix when key already ends with suffix"
        );
        assertEquals(
                "deathsound:death.default",
                PlaybackMode.deriveVictimSoundKey("deathsound:death.default", ""),
                "Empty suffix keeps base key unchanged"
        );
        assertEquals(
                "deathsound:death.default",
                PlaybackMode.deriveVictimSoundKey("deathsound:death.default", "   "),
                "Blank suffix keeps base key unchanged"
        );
        assertEquals(
                "deathsound:death.default",
                PlaybackMode.deriveVictimSoundKey("deathsound:death.default", null),
                "Null suffix keeps base key unchanged"
        );
        assertEquals("", PlaybackMode.deriveVictimSoundKey(null, ".victim"), "Null base key -> empty");
        assertEquals("", PlaybackMode.deriveVictimSoundKey("", ".victim"), "Empty base key -> empty");
        assertEquals("", PlaybackMode.deriveVictimSoundKey("   ", ".victim"), "Blank base key -> empty");

        // Mode-aware resolveSoundKey routing
        assertEquals(
                "deathsound:death.default.victim",
                victimMode.resolveSoundKey("deathsound:death.default", ".victim"),
                "Victim resolves derived stereo key"
        );
        assertEquals(
                "deathsound:death.default.victim",
                testMode.resolveSoundKey("deathsound:death.default", ".victim"),
                "/ds test resolves derived stereo key"
        );
        assertEquals(
                "deathsound:death.default",
                nearbyMode.resolveSoundKey("deathsound:death.default", ".victim"),
                "Nearby listener resolves base mono key without suffix"
        );
        assertEquals(
                "deathsound:death.pvp",
                nearbyMode.resolveSoundKey("  deathsound:death.pvp  ", ".victim"),
                "Nearby listener trims base mono key"
        );
        assertEquals("", victimMode.resolveSoundKey("   ", ".victim"), "Victim blank key -> empty");
        assertEquals("", nearbyMode.resolveSoundKey(null, ".victim"), "Nearby null key -> empty");
    }

    private static void testConfigLoadingVictimSoundSuffix() {
        // 1. Bundled config.yml defaults
        YamlConfiguration bundled = loadBundledConfig();
        bundled.set("fallback-sound", "");
        WarningCapture bundledCapture = new WarningCapture();
        DeathSoundConfig bundledCfg = DeathSoundConfig.load(bundled, bundledCapture.logger);
        assert !bundledCfg.stopOnRespawn() : "bundled stop-on-respawn default should be false";
        assertEquals(".victim", bundledCfg.victimSoundSuffix(), "bundled victim-sound-suffix default");
        assertEquals(
                "deathsound:death.default.victim",
                PlaybackMode.forTest().resolveSoundKey(bundledCfg.defaultSound(), bundledCfg.victimSoundSuffix()),
                "bundled default victim sound key"
        );
        assert bundledCapture.warnings.isEmpty() : "bundled config should emit no warnings: " + bundledCapture.warnings;

        // 2. Omitted victim-sound-suffix defaults to ".victim" without warnings
        YamlConfiguration minimal = new YamlConfiguration();
        minimal.set("fallback-sound", "");
        WarningCapture minimalCapture = new WarningCapture();
        DeathSoundConfig minimalCfg = DeathSoundConfig.load(minimal, minimalCapture.logger);
        assertEquals(".victim", minimalCfg.victimSoundSuffix(), "omitted victim-sound-suffix defaults to .victim");
        assert minimalCapture.warnings.isEmpty() : "omitted victim-sound-suffix should emit no warnings: " + minimalCapture.warnings;

        // 3. Explicit custom suffix (trimmed) & stop-on-respawn=true
        YamlConfiguration customYaml = loadYaml("""
                fallback-sound: ""
                default-sound: "deathsound:death.custom"
                victim-sound-suffix: "  .stereo  "
                stop-on-respawn: true
                """);
        WarningCapture customCapture = new WarningCapture();
        DeathSoundConfig customCfg = DeathSoundConfig.load(customYaml, customCapture.logger);
        assert customCfg.stopOnRespawn() : "custom stop-on-respawn=true";
        assertEquals(".stereo", customCfg.victimSoundSuffix(), "custom trimmed victim-sound-suffix");
        UUID victimId = UUID.randomUUID();
        UUID nearbyId = UUID.randomUUID();
        assertEquals(
                "deathsound:death.custom.stereo",
                PlaybackMode.forDeathListener(victimId, victimId)
                        .resolveSoundKey(customCfg.defaultSound(), customCfg.victimSoundSuffix()),
                "custom suffix applied for victim"
        );
        assertEquals(
                "deathsound:death.custom",
                PlaybackMode.forDeathListener(victimId, nearbyId)
                        .resolveSoundKey(customCfg.defaultSound(), customCfg.victimSoundSuffix()),
                "custom suffix not applied for nearby player"
        );
        assert customCapture.warnings.isEmpty() : "valid custom config should emit no warnings: " + customCapture.warnings;

        // 4. Explicit empty suffix disables suffix appending
        YamlConfiguration emptySuffixYaml = loadYaml("""
                fallback-sound: ""
                default-sound: "deathsound:death.default"
                victim-sound-suffix: ""
                """);
        WarningCapture emptyCapture = new WarningCapture();
        DeathSoundConfig emptyCfg = DeathSoundConfig.load(emptySuffixYaml, emptyCapture.logger);
        assertEquals("", emptyCfg.victimSoundSuffix(), "explicit empty victim-sound-suffix");
        assertEquals(
                "deathsound:death.default",
                PlaybackMode.forTest().resolveSoundKey(emptyCfg.defaultSound(), emptyCfg.victimSoundSuffix()),
                "empty suffix keeps base key for victim"
        );
        assert emptyCapture.warnings.isEmpty() : "empty victim-sound-suffix should emit no warnings: " + emptyCapture.warnings;
    }

    private static void testDanceMotion() {
        // Duration seconds -> ticks
        assert DanceMotion.secondsToTicks(14.0) == 280L : "14.0s should be 280 ticks";
        assert DanceMotion.secondsToTicks(0.5) == 10L : "0.5s should be 10 ticks";
        assert DanceMotion.secondsToTicks(0.01) == 1L : "tiny positive duration clamps to 1 tick";
        assert DanceMotion.secondsToTicks(0.0) == 0L : "0.0s should be 0 ticks";
        assert DanceMotion.secondsToTicks(-3.0) == 0L : "negative duration should be 0 ticks";
        assert DanceMotion.secondsToTicks(Double.NaN) == 0L : "NaN duration should be 0 ticks";
        assert DanceMotion.secondsToTicks(Double.POSITIVE_INFINITY) == 0L : "infinite duration should be 0 ticks";

        // Bounce height curve
        assertDoubleApprox(0.0, DanceMotion.bounceOffset(0), "bounce at tick 0 is 0");
        assertDoubleApprox(0.0, DanceMotion.bounceOffset(-5), "negative tick clamped to 0");
        assertDoubleApprox(
                DanceMotion.MAX_BOUNCE_HEIGHT,
                DanceMotion.bounceOffset(DanceMotion.BOUNCE_PERIOD_TICKS / 2),
                "bounce peaks at half period"
        );
        assertDoubleApprox(
                0.0,
                DanceMotion.bounceOffset(DanceMotion.BOUNCE_PERIOD_TICKS),
                "bounce returns to 0 at full period"
        );
        assertDoubleApprox(
                DanceMotion.MAX_BOUNCE_HEIGHT,
                DanceMotion.bounceOffset(DanceMotion.BOUNCE_PERIOD_TICKS + DanceMotion.BOUNCE_PERIOD_TICKS / 2),
                "bounce repeats periodically"
        );
        for (long t = 0; t < 300; t++) {
            double offset = DanceMotion.bounceOffset(t);
            assert offset >= 0.0 && offset <= DanceMotion.MAX_BOUNCE_HEIGHT + DOUBLE_EPS
                    : "bounce out of range at tick " + t + ": " + offset;
        }

        // Yaw normalization to [-180, 180)
        assertApprox(0.0f, DanceMotion.normalizeYaw(0.0f), "yaw 0");
        assertApprox(0.0f, DanceMotion.normalizeYaw(360.0f), "yaw 360 -> 0");
        assertApprox(0.0f, DanceMotion.normalizeYaw(-360.0f), "yaw -360 -> 0");
        assertApprox(-180.0f, DanceMotion.normalizeYaw(180.0f), "yaw 180 -> -180");
        assertApprox(-180.0f, DanceMotion.normalizeYaw(-180.0f), "yaw -180 -> -180");
        assertApprox(-180.0f, DanceMotion.normalizeYaw(540.0f), "yaw 540 -> -180");
        assertApprox(90.0f, DanceMotion.normalizeYaw(-270.0f), "yaw -270 -> 90");
        assertApprox(0.0f, DanceMotion.normalizeYaw(Float.NaN), "NaN yaw -> 0");

        // Continuous spin yaw progression
        assertApprox(30.0f, DanceMotion.rotationYaw(30.0f, 0), "tick 0 preserves base yaw");
        assertApprox(
                DanceMotion.normalizeYaw(30.0f + DanceMotion.YAW_DEGREES_PER_TICK),
                DanceMotion.rotationYaw(30.0f, 1),
                "tick 1 advances by YAW_DEGREES_PER_TICK"
        );
        long fullSpinTicks = Math.round(360.0 / DanceMotion.YAW_DEGREES_PER_TICK);
        assertApprox(30.0f, DanceMotion.rotationYaw(30.0f, fullSpinTicks), "full 360 spin returns to base yaw");
        for (long t = 0; t < 300; t++) {
            float yaw = DanceMotion.rotationYaw(175.0f, t);
            assert yaw >= -180.0f && yaw < 180.0f : "yaw out of [-180, 180) at tick " + t + ": " + yaw;
        }

        // Head-nod pitch & clamping [-90, 90]
        assertApprox(10.0f, DanceMotion.nodPitch(10.0f, 0), "tick 0 preserves base pitch");
        assertApprox(10.0f, DanceMotion.nodPitch(10.0f, DanceMotion.NOD_PERIOD_TICKS / 2), "half period returns to base pitch");
        assertApprox(10.0f, DanceMotion.nodPitch(10.0f, DanceMotion.NOD_PERIOD_TICKS), "full period returns to base pitch");
        assert DanceMotion.nodPitch(0.0f, 2) > 0.0f : "first half of nod tilts positively";
        assert DanceMotion.nodPitch(0.0f, 7) < 0.0f : "second half of nod tilts negatively";
        for (long t = 0; t < 100; t++) {
            float high = DanceMotion.nodPitch(85.0f, t);
            float low = DanceMotion.nodPitch(-85.0f, t);
            assert high >= -90.0f && high <= 90.0f : "high pitch out of bounds: " + high;
            assert low >= -90.0f && low <= 90.0f : "low pitch out of bounds: " + low;
        }
        assertApprox(90.0f, DanceMotion.clampPitch(120.0f), "clamp pitch upper");
        assertApprox(-90.0f, DanceMotion.clampPitch(-120.0f), "clamp pitch lower");
        assertApprox(0.0f, DanceMotion.clampPitch(Float.NaN), "clamp pitch NaN");

        // Player sneak toggle cadence
        assert !DanceMotion.shouldSneak(0) : "tick 0 standing";
        assert !DanceMotion.shouldSneak(DanceMotion.SNEAK_TOGGLE_TICKS - 1) : "last tick of first block standing";
        assert DanceMotion.shouldSneak(DanceMotion.SNEAK_TOGGLE_TICKS) : "second block sneaking";
        assert !DanceMotion.shouldSneak(DanceMotion.SNEAK_TOGGLE_TICKS * 2L) : "third block standing";

        // Combined poseAt consistency
        DanceMotion.DancePose pose = DanceMotion.poseAt(45.0f, -15.0f, 5L);
        assertDoubleApprox(DanceMotion.bounceOffset(5L), pose.yOffset(), "pose yOffset");
        assertApprox(DanceMotion.rotationYaw(45.0f, 5L), pose.yaw(), "pose yaw");
        assertApprox(DanceMotion.nodPitch(-15.0f, 5L), pose.pitch(), "pose pitch");
        assert pose.sneaking() == DanceMotion.shouldSneak(5L) : "pose sneaking";

        // Overlap duration extension (only extends, never shortens)
        assert DanceMotion.extendEndTick(380L, 200L, 280L) == 480L : "overlap extends end tick";
        assert DanceMotion.extendEndTick(500L, 200L, 100L) == 500L : "shorter overlap must not shorten existing end tick";
        assert DanceMotion.extendEndTick(380L, 200L, 0L) == 380L : "zero duration keeps existing end tick";
        assert DanceMotion.extendEndTick(380L, 200L, -20L) == 380L : "negative duration keeps existing end tick";
    }

    private static void testDanceEligibility() {
        // Eligible entities: player, hostile mob, villager, animal, flying, aquatic
        assert DanceEligibility.isEligibleEntity(true, true, false, EntityType.PLAYER, false, false, false)
                : "Player should be eligible";
        assert DanceEligibility.isEligibleEntity(true, true, false, EntityType.ZOMBIE, false, false, false)
                : "Hostile mob should be eligible";
        assert DanceEligibility.isEligibleEntity(true, true, false, EntityType.VILLAGER, false, false, false)
                : "Villager should be eligible";
        assert DanceEligibility.isEligibleEntity(true, true, false, EntityType.COW, false, false, false)
                : "Animal should be eligible";
        assert DanceEligibility.isEligibleEntity(true, true, false, EntityType.PHANTOM, false, false, false)
                : "Flying mob should be eligible";
        assert DanceEligibility.isEligibleEntity(true, true, false, EntityType.SQUID, false, false, false)
                : "Aquatic mob should be eligible";

        // Safety exclusions
        assert !DanceEligibility.isEligibleEntity(false, true, false, EntityType.ITEM, false, false, false)
                : "Non-living entity must be excluded";
        assert !DanceEligibility.isEligibleEntity(true, false, false, EntityType.ZOMBIE, false, false, false)
                : "Invalid entity must be excluded";
        assert !DanceEligibility.isEligibleEntity(true, true, true, EntityType.ZOMBIE, false, false, false)
                : "Dead entity must be excluded";
        assert !DanceEligibility.isEligibleEntity(true, true, false, null, false, false, false)
                : "Null EntityType must be excluded";
        assert !DanceEligibility.isEligibleEntity(true, true, false, EntityType.ARMOR_STAND, false, false, false)
                : "Armor stand must be excluded";
        assert !DanceEligibility.isEligibleEntity(true, true, false, EntityType.ENDER_DRAGON, false, false, false)
                : "Ender dragon must be excluded";
        assert !DanceEligibility.isEligibleEntity(true, true, false, EntityType.PLAYER, true, false, false)
                : "Entity inside vehicle must be excluded";
        assert !DanceEligibility.isEligibleEntity(true, true, false, EntityType.HORSE, false, true, false)
                : "Entity carrying passengers must be excluded";
        assert !DanceEligibility.isEligibleEntity(true, true, false, EntityType.VILLAGER, false, false, true)
                : "Entity with NPC metadata must be excluded";

        // Radius check
        assert DanceEligibility.isWithinRadius(0.0, 32.0) : "distance 0 inside 32";
        assert DanceEligibility.isWithinRadius(32.0 * 32.0, 32.0) : "exact edge inside 32";
        assert !DanceEligibility.isWithinRadius(32.01 * 32.01, 32.0) : "outside 32";
        assert DanceEligibility.isWithinRadius(0.0, 0.0) : "distance 0 inside radius 0";
        assert !DanceEligibility.isWithinRadius(0.01, 0.0) : "distance > 0 outside radius 0";
        assert !DanceEligibility.isWithinRadius(-1.0, 32.0) : "negative distance invalid";
        assert !DanceEligibility.isWithinRadius(1.0, -5.0) : "negative radius invalid";
        assert !DanceEligibility.isWithinRadius(Double.NaN, 32.0) : "NaN distance invalid";
    }

    private static void testTestCommandArgsAndTabComplete() {
        // Player invocations
        TestCommandArgs.ParseResult pSelf = TestCommandArgs.parse(new String[]{}, true);
        assert pSelf.isOk() && pSelf.isSelfTarget() && !pSelf.dance() : "/ds test (player)";

        TestCommandArgs.ParseResult pSelfDance = TestCommandArgs.parse(new String[]{"dance"}, true);
        assert pSelfDance.isOk() && pSelfDance.isSelfTarget() && pSelfDance.dance() : "/ds test dance (player)";

        TestCommandArgs.ParseResult pSelfDanceUpper = TestCommandArgs.parse(new String[]{"DANCE"}, true);
        assert pSelfDanceUpper.isOk() && pSelfDanceUpper.isSelfTarget() && pSelfDanceUpper.dance() : "/ds test DANCE (player)";

        TestCommandArgs.ParseResult pTarget = TestCommandArgs.parse(new String[]{"Alex"}, true);
        assert pTarget.isOk() && "Alex".equals(pTarget.targetPlayerName()) && !pTarget.dance() : "/ds test Alex";

        TestCommandArgs.ParseResult pTargetDance = TestCommandArgs.parse(new String[]{"Alex", "dance"}, true);
        assert pTargetDance.isOk() && "Alex".equals(pTargetDance.targetPlayerName()) && pTargetDance.dance()
                : "/ds test Alex dance";

        TestCommandArgs.ParseResult pTargetDanceUpper = TestCommandArgs.parseFromFullArgs(
                new String[]{"test", "Steve", "DaNcE"}, true
        );
        assert pTargetDanceUpper.isOk() && "Steve".equals(pTargetDanceUpper.targetPlayerName()) && pTargetDanceUpper.dance()
                : "parseFromFullArgs /ds test Steve DaNcE";

        // Console invocations
        TestCommandArgs.ParseResult cSelf = TestCommandArgs.parse(new String[]{}, false);
        assert cSelf.status() == TestCommandArgs.Status.CONSOLE_REQUIRES_TARGET && !cSelf.dance()
                : "/ds test (console) requires target";

        TestCommandArgs.ParseResult cSelfDance = TestCommandArgs.parse(new String[]{"dance"}, false);
        assert cSelfDance.status() == TestCommandArgs.Status.CONSOLE_REQUIRES_TARGET && cSelfDance.dance()
                : "/ds test dance (console) requires target";

        TestCommandArgs.ParseResult cTarget = TestCommandArgs.parse(new String[]{"Alex"}, false);
        assert cTarget.isOk() && "Alex".equals(cTarget.targetPlayerName()) && !cTarget.dance()
                : "/ds test Alex (console)";

        TestCommandArgs.ParseResult cTargetDance = TestCommandArgs.parse(new String[]{"Alex", "dance"}, false);
        assert cTargetDance.isOk() && "Alex".equals(cTargetDance.targetPlayerName()) && cTargetDance.dance()
                : "/ds test Alex dance (console)";

        // Invalid usages
        assert TestCommandArgs.parse(new String[]{"Alex", "other"}, true).status() == TestCommandArgs.Status.INVALID_USAGE
                : "unexpected second arg should be INVALID_USAGE";
        assert TestCommandArgs.parse(new String[]{"dance", "Alex"}, true).status() == TestCommandArgs.Status.INVALID_USAGE
                : "reversed dance + player should be INVALID_USAGE";
        assert TestCommandArgs.parse(new String[]{"dance", "dance"}, true).status() == TestCommandArgs.Status.INVALID_USAGE
                : "duplicate dance should be INVALID_USAGE";
        assert TestCommandArgs.parse(new String[]{"Alex", "dance", "extra"}, true).status() == TestCommandArgs.Status.INVALID_USAGE
                : "too many args should be INVALID_USAGE";
        assert TestCommandArgs.parse(new String[]{"   "}, true).status() == TestCommandArgs.Status.INVALID_USAGE
                : "blank arg should be INVALID_USAGE";
        assert TestCommandArgs.parseFromFullArgs(new String[]{"reload"}, true).status() == TestCommandArgs.Status.INVALID_USAGE
                : "non-test subcommand should be INVALID_USAGE";

        // Tab completion
        List<String> players = List.of("Alex", "Daniel", "Steve", "dance");
        assert List.of("reload", "test").equals(TestCommandArgs.tabComplete(new String[]{""}, players))
                : "root tab complete";
        assert List.of("test").equals(TestCommandArgs.tabComplete(new String[]{"t"}, players))
                : "prefix t tab complete";
        assert List.of("dance", "Alex", "Daniel", "Steve").equals(
                TestCommandArgs.tabComplete(new String[]{"test", ""}, players)
        ) : "/ds test <TAB> includes dance and deduplicated player names";
        assert List.of("dance", "Daniel").equals(
                TestCommandArgs.tabComplete(new String[]{"test", "d"}, players)
        ) : "/ds test d<TAB> matches dance and Daniel";
        assert List.of("Steve").equals(
                TestCommandArgs.tabComplete(new String[]{"test", "st"}, players)
        ) : "/ds test st<TAB> matches Steve";
        assert List.of("dance").equals(
                TestCommandArgs.tabComplete(new String[]{"test", "Alex", ""}, players)
        ) : "/ds test Alex <TAB> suggests dance";
        assert List.of("dance").equals(
                TestCommandArgs.tabComplete(new String[]{"test", "Alex", "da"}, players)
        ) : "/ds test Alex da<TAB> suggests dance";
        assert TestCommandArgs.tabComplete(new String[]{"test", "Alex", "x"}, players).isEmpty()
                : "/ds test Alex x<TAB> empty";
        assert TestCommandArgs.tabComplete(new String[]{"test", "dance", ""}, players).isEmpty()
                : "/ds test dance <TAB> empty";
        assert TestCommandArgs.tabComplete(new String[]{"reload", ""}, players).isEmpty()
                : "/ds reload <TAB> empty";
    }

    private static void testConfigLoadingDanceSettings() {
        // 1. Bundled config.yml defaults
        YamlConfiguration bundled = loadBundledConfig();
        bundled.set("fallback-sound", "");
        WarningCapture bundledCapture = new WarningCapture();
        DeathSoundConfig bundledCfg = DeathSoundConfig.load(bundled, bundledCapture.logger);
        assertDoubleApprox(14.0, bundledCfg.danceDurationSeconds(), "bundled dance.duration-seconds");
        assertDoubleApprox(32.0, bundledCfg.danceRadius(), "bundled dance.radius");
        assert bundledCfg.danceInvulnerable() : "bundled dance.invulnerable should default true";
        assert bundledCapture.warnings.isEmpty() : "bundled dance config should emit no warnings: " + bundledCapture.warnings;

        // 2. Omitted dance section falls back to defaults without warnings
        YamlConfiguration minimal = new YamlConfiguration();
        minimal.set("fallback-sound", "");
        WarningCapture minimalCapture = new WarningCapture();
        DeathSoundConfig minimalCfg = DeathSoundConfig.load(minimal, minimalCapture.logger);
        assertDoubleApprox(14.0, minimalCfg.danceDurationSeconds(), "omitted dance.duration-seconds");
        assertDoubleApprox(32.0, minimalCfg.danceRadius(), "omitted dance.radius");
        assert minimalCfg.danceInvulnerable() : "omitted dance.invulnerable";
        assert minimalCapture.warnings.isEmpty() : "omitted dance config should emit no warnings";

        // 3. Custom valid dance settings
        YamlConfiguration customYaml = loadYaml("""
                fallback-sound: ""
                dance:
                  duration-seconds: 8.5
                  radius: 16
                  invulnerable: false
                """);
        WarningCapture customCapture = new WarningCapture();
        DeathSoundConfig customCfg = DeathSoundConfig.load(customYaml, customCapture.logger);
        assertDoubleApprox(8.5, customCfg.danceDurationSeconds(), "custom dance.duration-seconds");
        assertDoubleApprox(16.0, customCfg.danceRadius(), "custom dance.radius");
        assert !customCfg.danceInvulnerable() : "custom dance.invulnerable=false";
        assert customCapture.warnings.isEmpty() : "valid custom dance config should emit no warnings";

        // 4. Negative / invalid dance settings clamp & warn
        YamlConfiguration badYaml = loadYaml("""
                fallback-sound: ""
                dance:
                  duration-seconds: -5.0
                  radius: "not-a-number"
                  invulnerable: true
                """);
        WarningCapture badCapture = new WarningCapture();
        DeathSoundConfig badCfg = DeathSoundConfig.load(badYaml, badCapture.logger);
        assertDoubleApprox(0.0, badCfg.danceDurationSeconds(), "negative dance.duration-seconds clamped to 0");
        assertDoubleApprox(32.0, badCfg.danceRadius(), "invalid dance.radius falls back to 32");
        assert badCapture.warnings.size() == 2 : "expected 2 warnings for invalid dance config, got " + badCapture.warnings.size();
    }

    private static YamlConfiguration loadBundledConfig() {
        InputStream stream = DeathSoundConfig.class.getClassLoader().getResourceAsStream("config.yml");
        assert stream != null : "Bundled config.yml should be on test runtime classpath";
        try (InputStreamReader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            return YamlConfiguration.loadConfiguration(reader);
        } catch (Exception ex) {
            throw new AssertionError("Failed to load bundled config.yml", ex);
        }
    }

    private static YamlConfiguration loadYaml(String yamlText) {
        YamlConfiguration cfg = new YamlConfiguration();
        try {
            cfg.loadFromString(yamlText);
        } catch (Exception ex) {
            throw new AssertionError("Failed to parse test YAML", ex);
        }
        return cfg;
    }

    private static final class WarningCapture {
        final Logger logger;
        final List<String> warnings = new ArrayList<>();

        WarningCapture() {
            this.logger = Logger.getAnonymousLogger();
            this.logger.setUseParentHandlers(false);
            this.logger.addHandler(new Handler() {
                @Override
                public void publish(LogRecord record) {
                    if (record != null && record.getLevel().intValue() >= Level.WARNING.intValue()) {
                        warnings.add(record.getMessage());
                    }
                }

                @Override
                public void flush() {
                }

                @Override
                public void close() {
                }
            });
        }
    }

    private static void assertApprox(float expected, float actual, String message) {
        assert Math.abs(expected - actual) <= EPS
                : message + ": expected=" + expected + ", actual=" + actual;
    }

    private static void assertDoubleApprox(double expected, double actual, String message) {
        assert Math.abs(expected - actual) <= DOUBLE_EPS
                : message + ": expected=" + expected + ", actual=" + actual;
    }

    private static void assertEquals(String expected, String actual, String message) {
        assert expected.equals(actual)
                : message + ": expected=" + expected + ", actual=" + actual;
    }
}
