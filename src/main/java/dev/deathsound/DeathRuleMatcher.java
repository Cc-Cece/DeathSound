package dev.deathsound;

import java.util.List;

/**
 * Resolves the death sound key based on configured rules and fallback default sound.
 */
public final class DeathRuleMatcher {

    private DeathRuleMatcher() {
    }

    /**
     * Resolves which sound key should be played for the given death cause and killer type.
     *
     * <p>Selection precedence among matching rules with a non-blank sound:
     * <ol>
     *   <li>Higher {@link DeathRule#priority()}</li>
     *   <li>Higher {@link DeathRule#specificity()} (cause + killer-type &gt; single condition &gt; wildcard)</li>
     *   <li>Earlier declaration order in {@code rules}</li>
     * </ol>
     * If no rule matches, {@code defaultSound} is returned.
     */
    public static String resolveSound(
            List<DeathRule> rules,
            String defaultSound,
            String cause,
            String killerType
    ) {
        if (rules == null || rules.isEmpty()) {
            return defaultSound;
        }

        DeathRule best = null;
        for (DeathRule rule : rules) {
            if (rule == null || !rule.hasValidSound()) {
                continue;
            }
            if (!rule.matches(cause, killerType)) {
                continue;
            }
            if (best == null || isBetter(rule, best)) {
                best = rule;
            }
        }

        return best != null ? best.sound() : defaultSound;
    }

    private static boolean isBetter(DeathRule candidate, DeathRule currentBest) {
        if (candidate.priority() != currentBest.priority()) {
            return candidate.priority() > currentBest.priority();
        }
        return candidate.specificity() > currentBest.specificity();
    }
}
