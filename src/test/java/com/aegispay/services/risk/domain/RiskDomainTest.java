package com.aegispay.services.risk.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aegispay.sdk.core.Money;
import com.aegispay.services.risk.adapters.out.yaml.YamlRuleLoader;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class RiskDomainTest {
    private final RiskRuleSet defaults = new YamlRuleLoader().loadDefault();

    @Test
    void loadsDefaultYamlRulesAndScoresCleanReviewAndBlockedPayments() {
        assertEquals(1, defaults.version());
        assertEquals(4, defaults.rules().size());

        var clean = RiskEvaluator.evaluate(defaults, Money.of("50.00", "USD"), "US", 1);
        assertEquals(RiskAction.ALLOW, clean.action());
        assertEquals(0, clean.score());
        assertEquals("v1", clean.ruleSetVersion());
        assertTrue(clean.triggeredRuleIds().isEmpty());

        var review = RiskEvaluator.evaluate(defaults, Money.of("2500.00", "USD"), "US", 1);
        assertEquals(RiskAction.REVIEW, review.action());
        assertEquals(45, review.score());
        assertEquals(List.of("max-amount-review"), review.triggeredRuleIds());

        var blockedAmount = RiskEvaluator.evaluate(defaults, Money.of("15000.00", "USD"), "US", 1);
        assertEquals(RiskAction.BLOCK, blockedAmount.action());
        assertEquals(100, blockedAmount.score());

        var blockedCountry = RiskEvaluator.evaluate(defaults, Money.of("10.00", "USD"), "ir", 1);
        assertEquals(RiskAction.BLOCK, blockedCountry.action());
        assertEquals(List.of("blocked-high-risk-country"), blockedCountry.triggeredRuleIds());

        var blockedVelocity = RiskEvaluator.evaluate(defaults, Money.of("10.00", "USD"), "US", 6);
        assertEquals(RiskAction.BLOCK, blockedVelocity.action());
        assertEquals(85, blockedVelocity.score());
        assertEquals(List.of("velocity-per-minute"), blockedVelocity.triggeredRuleIds());
    }

    @Test
    void rejectsDuplicateRuleIdsAndInvalidThresholds() {
        var r1 = new RiskRule.MaxAmountRule("dup", "a", new BigDecimal("10.00"), 10, RiskAction.REVIEW, true);
        var r2 = new RiskRule.MaxAmountRule("dup", "b", new BigDecimal("20.00"), 10, RiskAction.BLOCK, true);
        assertThrows(IllegalArgumentException.class, () -> new RiskRuleSet(1, List.of(r1, r2)));
        assertThrows(IllegalArgumentException.class,
                () -> new RiskRule.MaxAmountRule("bad", "x", BigDecimal.ZERO, 10, RiskAction.REVIEW, true));
        assertThrows(IllegalArgumentException.class,
                () -> new RiskRule.VelocityRule("bad", "x", 0, 10, RiskAction.REVIEW, true));
    }
}
