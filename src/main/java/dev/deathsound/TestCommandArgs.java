package dev.deathsound;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;

/**
 * Pure parser and tab-completer for {@code /ds} commands, specifically:
 * <ul>
 *   <li>{@code /ds test} (self, no dance)</li>
 *   <li>{@code /ds test dance} (self + dance)</li>
 *   <li>{@code /ds test <player>} (target player, no dance)</li>
 *   <li>{@code /ds test <player> dance} (target player + dance)</li>
 * </ul>
 */
public final class TestCommandArgs {

    public static final String DANCE_TOKEN = "dance";

    private TestCommandArgs() {
    }

    /**
     * Parses arguments following {@code /ds test} (i.e. without the leading {@code "test"} token).
     */
    public static ParseResult parse(String[] testArgs, boolean senderIsPlayer) {
        if (testArgs == null || testArgs.length == 0) {
            return senderIsPlayer
                    ? ParseResult.ok(null, false)
                    : ParseResult.consoleRequiresTarget(false);
        }

        if (testArgs.length == 1) {
            String first = normalizeToken(testArgs[0]);
            if (first.isEmpty()) {
                return ParseResult.invalidUsage();
            }
            if (DANCE_TOKEN.equalsIgnoreCase(first)) {
                return senderIsPlayer
                        ? ParseResult.ok(null, true)
                        : ParseResult.consoleRequiresTarget(true);
            }
            return ParseResult.ok(first, false);
        }

        if (testArgs.length == 2) {
            String first = normalizeToken(testArgs[0]);
            String second = normalizeToken(testArgs[1]);
            if (first.isEmpty() || second.isEmpty()) {
                return ParseResult.invalidUsage();
            }
            if (DANCE_TOKEN.equalsIgnoreCase(second) && !DANCE_TOKEN.equalsIgnoreCase(first)) {
                return ParseResult.ok(first, true);
            }
            return ParseResult.invalidUsage();
        }

        return ParseResult.invalidUsage();
    }

    /**
     * Convenience entry point accepting the full {@code /ds} argument array where {@code args[0]} is {@code "test"}.
     */
    public static ParseResult parseFromFullArgs(String[] args, boolean senderIsPlayer) {
        if (args == null || args.length == 0 || !"test".equalsIgnoreCase(args[0])) {
            return ParseResult.invalidUsage();
        }
        String[] testArgs = Arrays.copyOfRange(args, 1, args.length);
        return parse(testArgs, senderIsPlayer);
    }

    /**
     * Computes tab completions for {@code /ds} subcommands, player names, and the {@code dance} modifier.
     */
    public static List<String> tabComplete(String[] args, Collection<String> onlinePlayerNames) {
        if (args == null || args.length == 0) {
            return List.of();
        }

        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            List<String> matches = new ArrayList<>();
            for (String sub : List.of("reload", "test")) {
                if (sub.startsWith(prefix)) {
                    matches.add(sub);
                }
            }
            return matches;
        }

        if (!"test".equalsIgnoreCase(args[0])) {
            return List.of();
        }

        if (args.length == 2) {
            String prefix = args[1].toLowerCase(Locale.ROOT);
            List<String> matches = new ArrayList<>();
            boolean danceSuggested = false;
            if (DANCE_TOKEN.startsWith(prefix)) {
                matches.add(DANCE_TOKEN);
                danceSuggested = true;
            }
            if (onlinePlayerNames != null) {
                for (String name : onlinePlayerNames) {
                    if (name == null || name.isBlank()) {
                        continue;
                    }
                    if (danceSuggested && DANCE_TOKEN.equalsIgnoreCase(name)) {
                        continue;
                    }
                    if (name.toLowerCase(Locale.ROOT).startsWith(prefix)) {
                        matches.add(name);
                    }
                }
            }
            return matches;
        }

        if (args.length == 3) {
            if (DANCE_TOKEN.equalsIgnoreCase(args[1])) {
                return List.of();
            }
            String prefix = args[2].toLowerCase(Locale.ROOT);
            if (DANCE_TOKEN.startsWith(prefix)) {
                return List.of(DANCE_TOKEN);
            }
        }

        return List.of();
    }

    private static String normalizeToken(String raw) {
        return raw == null ? "" : raw.trim();
    }

    public enum Status {
        OK,
        CONSOLE_REQUIRES_TARGET,
        INVALID_USAGE
    }

    public record ParseResult(Status status, String targetPlayerName, boolean dance) {

        static ParseResult ok(String targetPlayerName, boolean dance) {
            return new ParseResult(Status.OK, targetPlayerName, dance);
        }

        static ParseResult consoleRequiresTarget(boolean dance) {
            return new ParseResult(Status.CONSOLE_REQUIRES_TARGET, null, dance);
        }

        static ParseResult invalidUsage() {
            return new ParseResult(Status.INVALID_USAGE, null, false);
        }

        public boolean isOk() {
            return status == Status.OK;
        }

        public boolean isSelfTarget() {
            return targetPlayerName == null;
        }
    }
}
