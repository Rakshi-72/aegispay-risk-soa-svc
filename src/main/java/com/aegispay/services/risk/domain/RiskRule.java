package com.aegispay.services.risk.domain;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.Set;

/**
 * Strongly typed declarative rule AST parsed from YAML/JSON (zero runtime scripting / eval()).
 */
public sealed interface RiskRule
        permits RiskRule.MaxAmountRule, RiskRule.VelocityRule, RiskRule.BlockedCountryRule {

    String ruleId();
    String description();
    int scoreDelta();
    RiskAction action();
    boolean enabled();

    record MaxAmountRule(
            String ruleId,
            String description,
            BigDecimal threshold,
            int scoreDelta,
            RiskAction action,
            boolean enabled) implements RiskRule {
        public MaxAmountRule {
            validateCommon(ruleId, scoreDelta, action);
            Objects.requireNonNull(threshold, "threshold must not be null");
            if (threshold.signum() <= 0) {
                throw new IllegalArgumentException("MaxAmountRule threshold must be > 0");
            }
        }
    }

    record VelocityRule(
            String ruleId,
            String description,
            int maxAttemptsPerMinute,
            int scoreDelta,
            RiskAction action,
            boolean enabled) implements RiskRule {
        public VelocityRule {
            validateCommon(ruleId, scoreDelta, action);
            if (maxAttemptsPerMinute < 1) {
                throw new IllegalArgumentException("maxAttemptsPerMinute must be >= 1");
            }
        }
    }

    record BlockedCountryRule(
            String ruleId,
            String description,
            Set<String> blockedIsoCodes,
            int scoreDelta,
            RiskAction action,
            boolean enabled) implements RiskRule {
        public BlockedCountryRule {
            validateCommon(ruleId, scoreDelta, action);
            blockedIsoCodes = Set.copyOf(Objects.requireNonNull(blockedIsoCodes, "blockedIsoCodes must not be null"));
            if (blockedIsoCodes.isEmpty()) {
                throw new IllegalArgumentException("blockedIsoCodes must not be empty");
            }
        }
    }

    private static void validateCommon(String ruleId, int scoreDelta, RiskAction action) {
        if (ruleId == null || ruleId.isBlank()) {
            throw new IllegalArgumentException("ruleId must not be blank");
        }
        if (scoreDelta < 0 || scoreDelta > 100) {
            throw new IllegalArgumentException("scoreDelta must be between 0 and 100");
        }
        Objects.requireNonNull(action, "action must not be null");
    }
}
