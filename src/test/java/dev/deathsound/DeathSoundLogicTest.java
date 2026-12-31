package dev.deathsound;

import net.kyori.adventure.key.Key;
import org.bukkit.configuration.file.YamlConfiguration;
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
        testPlaybackModeRoutingAndKeyParsing();
        testVictimReplayPolicyAndTracker();
        testConfigLoadingVictimReplay();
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

    private static void testPlaybackModeRoutingAndKeyParsing() {
        UUID victimId = UUID.randomUUID();
        UUID nearbyId = UUID.randomUUID();

        // Victim hears non-positional audio so death/respawn does not interrupt playback
        PlaybackMode victimMode = PlaybackMode.forDeathListener(victimId, victimId);
        assert victimMode == PlaybackMode.NON_POSITIONAL : "Victim must use NON_POSITIONAL playback";
        assert victimMode.isNonPositional() : "Victim playback mode must report non-positional";

        // Nearby listeners keep positional entity-bound attenuated playback
        PlaybackMode nearbyMode = PlaybackMode.forDeathListener(victimId, nearbyId);
        assert nearbyMode == PlaybackMode.POSITIONAL_ATTENUATED : "Nearby listener must use POSITIONAL_ATTENUATED playback";
        assert !nearbyMode.isNonPositional() : "Nearby playback mode must report positional";

        // /ds test uses non-positional playback to simulate victim full playback
        PlaybackMode testMode = PlaybackMode.forTest();
        assert testMode == PlaybackMode.NON_POSITIONAL : "/ds test must use NON_POSITIONAL playback";
        assert testMode.isNonPositional() : "/ds test playback mode must report non-positional";

        // Valid custom Adventure Key parsing
        WarningCapture validCapture = new WarningCapture();
        Optional<Key> defaultKey = PlaybackMode.parseSoundKey("deathsound:death.default", validCapture.logger);
        assert defaultKey.isPresent() : "Valid namespaced sound key should parse";
        assertEquals("deathsound", defaultKey.get().namespace(), "Parsed namespace");
        assertEquals("death.default", defaultKey.get().value(), "Parsed value");

        Optional<Key> trimmedKey = PlaybackMode.parseSoundKey("  deathsound:death.fall  ", validCapture.logger);
        assert trimmedKey.isPresent() : "Whitespace-padded sound key should parse";
        assertEquals("deathsound:death.fall", trimmedKey.get().asString(), "Trimmed key string");

        Optional<Key> unnamespacedKey = PlaybackMode.parseSoundKey("block.bell.use", validCapture.logger);
        assert unnamespacedKey.isPresent() : "Unnamespaced key should default to minecraft namespace";
        assertEquals("minecraft", unnamespacedKey.get().namespace(), "Default namespace");
        assert validCapture.warnings.isEmpty() : "Valid keys should not emit warnings: " + validCapture.warnings;

        // Blank / null keys return empty without throwing or warning
        assert PlaybackMode.parseSoundKey(null, validCapture.logger).isEmpty() : "Null key -> empty";
        assert PlaybackMode.parseSoundKey("", validCapture.logger).isEmpty() : "Empty key -> empty";
        assert PlaybackMode.parseSoundKey("   ", validCapture.logger).isEmpty() : "Blank key -> empty";
        assert validCapture.warnings.isEmpty() : "Blank/null keys should not emit parse-error warnings";

        // Malformed keys return empty and emit warning without throwing
        WarningCapture invalidCapture = new WarningCapture();
        assert PlaybackMode.parseSoundKey("DeathSound:Invalid Upper", invalidCapture.logger).isEmpty()
                : "Uppercase/space sound key must fail gracefully";
        assert PlaybackMode.parseSoundKey("a:b:c", invalidCapture.logger).isEmpty()
                : "Multi-colon sound key must fail gracefully";
        assert invalidCapture.warnings.size() == 2
                : "Expected 2 warnings for 2 malformed keys, got " + invalidCapture.warnings.size();
    }

    private static void testVictimReplayPolicyAndTracker() {
        long deathTimeMs = 10_000L;
        long durationMs = 14_000L;

        // 1. Fast respawn -> replay
        assert VictimReplayTracker.shouldReplay(false, true, deathTimeMs, deathTimeMs + 1_250L, durationMs)
                : "Fast respawn within duration must replay";
        assert VictimReplayTracker.shouldReplay(false, true, deathTimeMs, deathTimeMs + durationMs, durationMs)
                : "Respawn at exact duration boundary must replay";

        // 2. Slow respawn -> do not replay (already finished on death screen)
        assert !VictimReplayTracker.shouldReplay(false, true, deathTimeMs, deathTimeMs + durationMs + 1L, durationMs)
                : "Respawn 1ms beyond duration must not replay";
        assert !VictimReplayTracker.shouldReplay(false, true, deathTimeMs, deathTimeMs + 30_000L, durationMs)
                : "Slow respawn well beyond duration must not replay";

        // 3. stop-on-respawn priority -> must NOT replay even on fast respawn with replay enabled
        assert !VictimReplayTracker.shouldReplay(true, true, deathTimeMs, deathTimeMs + 250L, durationMs)
                : "stop-on-respawn=true must take priority and disable replay";
        assert !VictimReplayTracker.shouldReplay(true, false, deathTimeMs, deathTimeMs + 250L, durationMs)
                : "stop-on-respawn=true with replay disabled must not replay";

        // 4. victim-replay-on-respawn disabled -> must NOT replay even on fast respawn
        assert !VictimReplayTracker.shouldReplay(false, false, deathTimeMs, deathTimeMs + 250L, durationMs)
                : "victim-replay-on-respawn=false must not replay";

        // 5. Edge cases: zero/negative duration disables replay; negative clock skew clamps elapsed to 0
        assert !VictimReplayTracker.shouldReplay(false, true, deathTimeMs, deathTimeMs + 100L, 0L)
                : "Zero sound duration must not replay";
        assert !VictimReplayTracker.shouldReplay(false, true, deathTimeMs, deathTimeMs + 100L, -1_000L)
                : "Negative sound duration must not replay";
        assert VictimReplayTracker.shouldReplay(false, true, deathTimeMs, deathTimeMs - 500L, durationMs)
                : "Clock skew (now < deathTime) should clamp elapsed to 0 and replay";

        // 6. VictimReplayTracker state lifecycle
        VictimReplayTracker tracker = new VictimReplayTracker();
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();

        assert tracker.peek(alice) == null : "No pending replay initially";
        VictimReplayTracker.PendingReplay first = tracker.record(alice, "deathsound:death.default", 1.0f, deathTimeMs);
        assert tracker.pendingCount() == 1 : "Expected 1 tracked pending replay";
        assertEquals("deathsound:death.default", tracker.peek(alice).soundKey(), "Recorded sound key");
        assertApprox(1.0f, tracker.peek(alice).volume(), "Recorded volume");
        assert tracker.peek(alice).deathTimeMs() == deathTimeMs : "Recorded death timestamp";

        // Overwriting with a newer death invalidates the older pending entry
        VictimReplayTracker.PendingReplay second = tracker.record(alice, "deathsound:death.fall", 0.8f, deathTimeMs + 5_000L);
        assert !tracker.consumeIfMatches(alice, first) : "Stale pending entry must not consume newer entry";
        assert tracker.peek(alice).equals(second) : "Newer pending entry must remain intact";
        assert tracker.consumeIfMatches(alice, second) : "Matching pending entry must consume once";
        assert !tracker.consumeIfMatches(alice, second) : "Second consume must fail";
        assert tracker.peek(alice) == null : "Consumed entry must be removed";

        // Player quit clears pending replay
        VictimReplayTracker.PendingReplay bobPending = tracker.record(bob, "deathsound:death.default", 1.0f, deathTimeMs);
        tracker.remove(bob);
        assert !tracker.consumeIfMatches(bob, bobPending) : "Removed player entry must not be consumable";
        assert tracker.pendingCount() == 0 : "Tracker should be empty after removal";

        // clear() wipes all pending replays
        tracker.record(alice, "deathsound:death.default", 1.0f, deathTimeMs);
        tracker.record(bob, "deathsound:death.default", 1.0f, deathTimeMs);
        tracker.clear();
        assert tracker.pendingCount() == 0 : "Tracker should be empty after clear";
    }

    private static void testConfigLoadingVictimReplay() {
        // 1. Bundled config.yml defaults
        YamlConfiguration bundled = loadBundledConfig();
        bundled.set("fallback-sound", "");
        WarningCapture bundledCapture = new WarningCapture();
        DeathSoundConfig bundledCfg = DeathSoundConfig.load(bundled, bundledCapture.logger);
        assert !bundledCfg.stopOnRespawn() : "bundled stop-on-respawn default should be false";
        assert bundledCfg.victimReplayOnRespawn() : "bundled victim-replay-on-respawn default should be true";
        assert bundledCfg.victimReplayDelayTicks() == 5L : "bundled victim-replay-delay-ticks default should be 5";
        assertDoubleApprox(14.0, bundledCfg.victimSoundDurationSeconds(), "bundled victim-sound-duration-seconds default");
        assert bundledCfg.victimSoundDurationMs() == 14_000L : "bundled victim-sound-duration-ms default should be 14000";
        assert bundledCapture.warnings.isEmpty() : "bundled config should emit no warnings: " + bundledCapture.warnings;

        // 2. Omitted fields fall back to defaults without warnings
        YamlConfiguration minimal = new YamlConfiguration();
        minimal.set("fallback-sound", "");
        WarningCapture minimalCapture = new WarningCapture();
        DeathSoundConfig minimalCfg = DeathSoundConfig.load(minimal, minimalCapture.logger);
        assert minimalCfg.victimReplayOnRespawn() : "omitted victim-replay-on-respawn defaults to true";
        assert minimalCfg.victimReplayDelayTicks() == 5L : "omitted victim-replay-delay-ticks defaults to 5";
        assertDoubleApprox(14.0, minimalCfg.victimSoundDurationSeconds(), "omitted victim-sound-duration-seconds defaults to 14.0");
        assert minimalCfg.victimSoundDurationMs() == 14_000L : "omitted victim-sound-duration-ms defaults to 14000";
        assert minimalCapture.warnings.isEmpty() : "omitted replay fields should emit no warnings: " + minimalCapture.warnings;

        // 3. Explicit custom values (including zero boundary values)
        YamlConfiguration customYaml = loadYaml("""
                fallback-sound: ""
                stop-on-respawn: true
                victim-replay-on-respawn: false
                victim-replay-delay-ticks: 12
                victim-sound-duration-seconds: 22.5
                """);
        WarningCapture customCapture = new WarningCapture();
        DeathSoundConfig customCfg = DeathSoundConfig.load(customYaml, customCapture.logger);
        assert customCfg.stopOnRespawn() : "custom stop-on-respawn=true";
        assert !customCfg.victimReplayOnRespawn() : "custom victim-replay-on-respawn=false";
        assert customCfg.victimReplayDelayTicks() == 12L : "custom victim-replay-delay-ticks=12";
        assertDoubleApprox(22.5, customCfg.victimSoundDurationSeconds(), "custom victim-sound-duration-seconds=22.5");
        assert customCfg.victimSoundDurationMs() == 22_500L : "custom victim-sound-duration-ms=22500";
        assert customCapture.warnings.isEmpty() : "valid custom replay config should emit no warnings: " + customCapture.warnings;

        YamlConfiguration zeroYaml = loadYaml("""
                fallback-sound: ""
                victim-replay-delay-ticks: 0
                victim-sound-duration-seconds: 0.0
                """);
        WarningCapture zeroCapture = new WarningCapture();
        DeathSoundConfig zeroCfg = DeathSoundConfig.load(zeroYaml, zeroCapture.logger);
        assert zeroCfg.victimReplayDelayTicks() == 0L : "zero delay ticks allowed";
        assertDoubleApprox(0.0, zeroCfg.victimSoundDurationSeconds(), "zero duration seconds allowed");
        assert zeroCfg.victimSoundDurationMs() == 0L : "zero duration ms";
        assert zeroCapture.warnings.isEmpty() : "zero replay values should emit no warnings: " + zeroCapture.warnings;

        // 4. Negative and malformed values clamp/fallback with warnings
        YamlConfiguration invalidNegYaml = loadYaml("""
                fallback-sound: ""
                victim-replay-delay-ticks: -3
                victim-sound-duration-seconds: -5.5
                """);
        WarningCapture negCapture = new WarningCapture();
        DeathSoundConfig negCfg = DeathSoundConfig.load(invalidNegYaml, negCapture.logger);
        assert negCfg.victimReplayDelayTicks() == 0L : "negative delay ticks clamped to 0";
        assertDoubleApprox(0.0, negCfg.victimSoundDurationSeconds(), "negative duration clamped to 0.0");
        assert negCfg.victimSoundDurationMs() == 0L : "negative duration ms clamped to 0";
        assert negCapture.warnings.size() == 2 : "expected 2 warnings for negative replay values, got " + negCapture.warnings.size();

        YamlConfiguration malformedYaml = loadYaml("""
                fallback-sound: ""
                victim-replay-delay-ticks: "not-a-tick"
                victim-sound-duration-seconds: "not-a-number"
                """);
        WarningCapture malformedCapture = new WarningCapture();
        DeathSoundConfig malformedCfg = DeathSoundConfig.load(malformedYaml, malformedCapture.logger);
        assert malformedCfg.victimReplayDelayTicks() == 5L : "malformed delay ticks falls back to 5";
        assertDoubleApprox(14.0, malformedCfg.victimSoundDurationSeconds(), "malformed duration falls back to 14.0");
        assert malformedCapture.warnings.size() == 2 : "expected 2 warnings for malformed replay values, got " + malformedCapture.warnings.size();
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
