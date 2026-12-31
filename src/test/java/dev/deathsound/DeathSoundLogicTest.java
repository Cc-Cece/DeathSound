package dev.deathsound;

import org.bukkit.event.player.PlayerResourcePackStatusEvent;

import java.util.List;
import java.util.UUID;

/**
 * Standalone assertion-based unit test runner executed by Gradle {@code check} with {@code -ea}.
 */
public final class DeathSoundLogicTest {

    private static final float EPS = 1e-5f;

    public static void main(String[] args) {
        testAttenuationCalculator();
        testCooldownTracker();
        testDeathRuleMatcher();
        testResourcePackTracker();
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

    private static void assertApprox(float expected, float actual, String message) {
        assert Math.abs(expected - actual) <= EPS
                : message + ": expected=" + expected + ", actual=" + actual;
    }

    private static void assertEquals(String expected, String actual, String message) {
        assert expected.equals(actual)
                : message + ": expected=" + expected + ", actual=" + actual;
    }
}
