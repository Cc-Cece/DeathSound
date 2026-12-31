package dev.deathsound;

import org.bukkit.event.player.PlayerResourcePackStatusEvent;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tracks whether each player has successfully loaded the resource pack,
 * plus helpers for deterministic pack UUIDs and SHA-1 parsing.
 */
public final class ResourcePackTracker {

    private final Map<UUID, Boolean> loadedByPlayer = new ConcurrentHashMap<>();

    /**
     * Updates a player's resource pack status from {@link PlayerResourcePackStatusEvent}.
     *
     * @param playerId       Player UUID
     * @param eventPackId    Pack UUID reported by the event (may be null)
     * @param expectedPackId Pack UUID pushed by DeathSound (null if plugin does not push a pack)
     * @param status         Reported status
     */
    public void onStatus(
            UUID playerId,
            UUID eventPackId,
            UUID expectedPackId,
            PlayerResourcePackStatusEvent.Status status
    ) {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(status, "status");

        if (expectedPackId != null && eventPackId != null && !expectedPackId.equals(eventPackId)) {
            return;
        }

        switch (status) {
            case SUCCESSFULLY_LOADED -> loadedByPlayer.put(playerId, Boolean.TRUE);
            case DECLINED, FAILED_DOWNLOAD, INVALID_URL, FAILED_RELOAD, DISCARDED ->
                    loadedByPlayer.put(playerId, Boolean.FALSE);
            case ACCEPTED, DOWNLOADED -> {
                // Still loading; do not mark as loaded yet.
            }
        }
    }

    public boolean hasResourcePack(UUID playerId) {
        return playerId != null && Boolean.TRUE.equals(loadedByPlayer.get(playerId));
    }

    public void remove(UUID playerId) {
        if (playerId != null) {
            loadedByPlayer.remove(playerId);
        }
    }

    public void clear() {
        loadedByPlayer.clear();
    }

    /**
     * Computes a deterministic UUID for a configured resource pack URL, or {@code null} if blank.
     */
    public static UUID packUuidForUrl(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        return UUID.nameUUIDFromBytes(("deathsound:" + url.trim()).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Parses a 40-character hexadecimal SHA-1 string into 20 bytes.
     *
     * @param rawHex Hex string (may be null or blank)
     * @return 20-byte SHA-1 array, or {@code null} when {@code rawHex} is null/blank
     * @throws IllegalArgumentException if non-blank and not a valid 40-character hex string
     */
    public static byte[] parseSha1Hex(String rawHex) {
        if (rawHex == null || rawHex.isBlank()) {
            return null;
        }
        String hex = rawHex.trim();
        if (hex.length() != 40) {
            throw new IllegalArgumentException("SHA-1 长度必须为 40 位十六进制字符，实际长度为 " + hex.length());
        }
        byte[] bytes = new byte[20];
        for (int i = 0; i < 20; i++) {
            int hi = Character.digit(hex.charAt(i * 2), 16);
            int lo = Character.digit(hex.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0) {
                throw new IllegalArgumentException("SHA-1 包含非法十六进制字符: " + hex);
            }
            bytes[i] = (byte) ((hi << 4) | lo);
        }
        return bytes;
    }
}
