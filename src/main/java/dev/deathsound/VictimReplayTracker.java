package dev.deathsound;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tracks pending victim death-sound replays across respawn and encapsulates the pure
 * policy deciding whether a victim should hear a full non-positional replay after respawning.
 */
public final class VictimReplayTracker {

    private final Map<UUID, PendingReplay> pendingByPlayer = new ConcurrentHashMap<>();

    /**
     * Pure decision logic for whether a dying player's sound should be replayed on respawn.
     *
     * <p>Rules:
     * <ul>
     *   <li>{@code stopOnRespawn == true} always takes precedence and forbids replay.</li>
     *   <li>{@code victimReplayOnRespawn == false} disables replay.</li>
     *   <li>{@code soundDurationMs <= 0} disables replay.</li>
     *   <li>Replay is allowed only when elapsed time since death does not exceed {@code soundDurationMs}.</li>
     * </ul>
     */
    public static boolean shouldReplay(
            boolean stopOnRespawn,
            boolean victimReplayOnRespawn,
            long deathTimeMs,
            long nowMs,
            long soundDurationMs
    ) {
        if (stopOnRespawn || !victimReplayOnRespawn || soundDurationMs <= 0L) {
            return false;
        }
        long elapsedMs = Math.max(0L, nowMs - deathTimeMs);
        return elapsedMs <= soundDurationMs;
    }

    /**
     * Records pending replay metadata for a victim whose death sound was just played.
     */
    public PendingReplay record(UUID playerId, String soundKey, float volume, long deathTimeMs) {
        Objects.requireNonNull(playerId, "playerId");
        PendingReplay entry = new PendingReplay(soundKey, volume, deathTimeMs);
        pendingByPlayer.put(playerId, entry);
        return entry;
    }

    public PendingReplay peek(UUID playerId) {
        return playerId == null ? null : pendingByPlayer.get(playerId);
    }

    /**
     * Atomically removes {@code expected} for {@code playerId} only if it is still the active
     * pending entry (prevents stale delayed tasks from replaying after quit or a newer death).
     */
    public boolean consumeIfMatches(UUID playerId, PendingReplay expected) {
        if (playerId == null || expected == null) {
            return false;
        }
        return pendingByPlayer.remove(playerId, expected);
    }

    public void remove(UUID playerId) {
        if (playerId != null) {
            pendingByPlayer.remove(playerId);
        }
    }

    public void clear() {
        pendingByPlayer.clear();
    }

    public int pendingCount() {
        return pendingByPlayer.size();
    }

    public record PendingReplay(String soundKey, float volume, long deathTimeMs) {
    }
}
