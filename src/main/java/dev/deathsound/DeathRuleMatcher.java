package dev.deathsound;

import java.util.List;
import java.util.Optional;

/**
 * Resolves the death sound key based on configured rules and fallback default sound.
 */
public final class DeathRuleMatcher {

    private DeathRuleMatcher() {
    }

    /**
     * Finds the highest-precedence matching rule with a non-blank sound.
     *
     * <p>Selection precedence among matching rules with a non-blank sound:
     * <ol>
     *   <li>Higher {@link DeathRule#priority()}</li>
     *   <li>Higher {@link DeathRule#specificity()} (cause + killer-type &gt; single condition &gt; wildcard)</li>
     *   <li>Earlier declaration order in {@code rules}</li>
     * </ol>
     */
    public static Optional<DeathRule> matchRule(
            List<DeathRule> rules,
            String cause,
            String killerType
    ) {
        if (rules == null || rules.isEmpty()) {
            return Optional.empty();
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

        return Optional.ofNullable(best);
    }

    /**
     * Resolves which sound key should be played for the given death cause and killer type.
     * If no rule matches, {@code defaultSound} is returned.
     */
    public static String resolveSound(
            List<DeathRule> rules,
            String defaultSound,
            String cause,
            String killerType
    ) {
        return matchRule(rules, cause, killerType)
                .map(DeathRule::sound)
                .orElse(defaultSound);
    }

    private static boolean isBetter(DeathRule candidate, DeathRule currentBest) {
        if (candidate.priority() != currentBest.priority()) {
            return candidate.priority() > currentBest.priority();
        }
        return candidate.specificity() > currentBest.specificity();
    }
}
