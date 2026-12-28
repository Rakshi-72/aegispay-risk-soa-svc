package com.aegispay.services.risk.domain;

import com.aegispay.sdk.core.Money;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Pure Java evaluator applying a {@link RiskRuleSet} without reflection or scripting engines.
 */
public final class RiskEvaluator {

    public record Assessment(RiskAction action, int score, String ruleSetVersion, List<String> triggeredRuleIds) {
        public Assessment {
            triggeredRuleIds = List.copyOf(triggeredRuleIds);
        }
    }

    private RiskEvaluator() {}

    public static Assessment evaluate(
            RiskRuleSet ruleSet,
            Money amount,
            String countryCode,
            long attemptsLastMinute) {
        int score = 0;
        RiskAction action = RiskAction.ALLOW;
        List<String> triggeredRuleIds = new ArrayList<>();
        String normalizedCountry = countryCode == null ? "" : countryCode.trim().toUpperCase(Locale.ROOT);

        for (RiskRule rule : ruleSet.rules()) {
            if (!rule.enabled()) {
                continue;
            }
            boolean isRuleTriggered = switch (rule) {
                case RiskRule.MaxAmountRule maxAmountRule -> amount.amount().compareTo(maxAmountRule.threshold()) > 0;
                case RiskRule.VelocityRule velocityRule -> attemptsLastMinute > velocityRule.maxAttemptsPerMinute();
                case RiskRule.BlockedCountryRule blockedCountryRule ->
                        !normalizedCountry.isEmpty() && blockedCountryRule.blockedIsoCodes().contains(normalizedCountry);
            };
            if (isRuleTriggered) {
                score = Math.min(100, score + rule.scoreDelta());
                action = action.max(rule.action());
                triggeredRuleIds.add(rule.ruleId());
            }
        }
        if (score >= 80) {
            action = RiskAction.BLOCK;
        } else if (score >= 40) {
            action = action.max(RiskAction.REVIEW);
        }
        return new Assessment(action, score, "v" + ruleSet.version(), triggeredRuleIds);
    }
}
