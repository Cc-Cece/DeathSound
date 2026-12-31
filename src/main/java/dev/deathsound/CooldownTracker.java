package dev.deathsound;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tracks per-player cooldown timestamps for death sound triggers.
 */
public final class CooldownTracker {

    private final Map<UUID, Long> lastPlayedAtMs = new ConcurrentHashMap<>();

    /**
     * Attempts to trigger a death sound for {@code playerId} at {@code nowMs}.
     *
     * @param playerId   Player UUID
     * @param nowMs      Current timestamp in milliseconds
     * @param cooldownMs Cooldown duration in milliseconds ({@code <= 0} disables cooldown)
     * @return {@code true} if allowed (and records {@code nowMs}); {@code false} if still on cooldown
     */
    public boolean tryAcquire(UUID playerId, long nowMs, long cooldownMs) {
        Objects.requireNonNull(playerId, "playerId");
        if (cooldownMs <= 0L) {
            return true;
        }

        Long last = lastPlayedAtMs.get(playerId);
        if (last != null && nowMs - last < cooldownMs) {
            return false;
        }
        lastPlayedAtMs.put(playerId, nowMs);
        return true;
    }

    /**
     * Returns remaining cooldown in milliseconds for {@code playerId}, or {@code 0} if ready.
     */
    public long remainingCooldownMs(UUID playerId, long nowMs, long cooldownMs) {
        Objects.requireNonNull(playerId, "playerId");
        if (cooldownMs <= 0L) {
            return 0L;
        }
        Long last = lastPlayedAtMs.get(playerId);
        if (last == null) {
            return 0L;
        }
        long elapsed = nowMs - last;
        return elapsed >= cooldownMs ? 0L : cooldownMs - elapsed;
    }

    public void clear(UUID playerId) {
        if (playerId != null) {
            lastPlayedAtMs.remove(playerId);
        }
    }

    public void clearAll() {
        lastPlayedAtMs.clear();
    }

    public void pruneExpired(long nowMs, long cooldownMs) {
        if (cooldownMs <= 0L) {
            lastPlayedAtMs.clear();
            return;
        }
        lastPlayedAtMs.entrySet().removeIf(entry -> nowMs - entry.getValue() >= cooldownMs);
    }

    public int trackedCount() {
        return lastPlayedAtMs.size();
    }
}
