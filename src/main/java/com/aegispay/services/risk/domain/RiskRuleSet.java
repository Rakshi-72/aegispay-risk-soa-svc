package com.aegispay.services.risk.domain;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public record RiskRuleSet(int version, List<RiskRule> rules) {
    public RiskRuleSet {
        if (version < 1) {
            throw new IllegalArgumentException("version must be >= 1");
        }
        rules = List.copyOf(Objects.requireNonNull(rules, "rules must not be null"));
        Set<String> seenRuleIds = new HashSet<>();
        for (RiskRule rule : rules) {
            if (!seenRuleIds.add(rule.ruleId())) {
                throw new IllegalArgumentException("Duplicate ruleId: " + rule.ruleId());
            }
        }
    }
}
