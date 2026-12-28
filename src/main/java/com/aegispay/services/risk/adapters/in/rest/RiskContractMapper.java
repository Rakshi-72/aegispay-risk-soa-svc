package com.aegispay.services.risk.adapters.in.rest;

import com.aegispay.contract.risk.admin.v1.model.RiskRuleAction;
import com.aegispay.contract.risk.admin.v1.model.RiskRuleDto;
import com.aegispay.contract.risk.admin.v1.model.RiskRuleSetDto;
import com.aegispay.sdk.apicompat.ProblemException;
import com.aegispay.sdk.core.ProblemDetail;
import com.aegispay.services.risk.domain.RiskAction;
import com.aegispay.services.risk.domain.RiskRule;
import com.aegispay.services.risk.domain.RiskRuleSet;
import jakarta.enterprise.context.ApplicationScoped;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

@ApplicationScoped
public class RiskContractMapper {

    public RiskRuleSetDto toDto(RiskRuleSet ruleSet) {
        List<RiskRuleDto> rules = ruleSet.rules().stream().map(this::toDto).toList();
        return RiskRuleSetDto.builder()
                .version(ruleSet.version())
                .rules(rules)
                .build();
    }

    public RiskRuleSet toDomain(RiskRuleSetDto ruleSetDto, String correlationId) {
        try {
            List<RiskRule> rules = ruleSetDto.getRules().stream()
                    .map(this::toDomain)
                    .toList();
            return new RiskRuleSet(ruleSetDto.getVersion(), rules);
        } catch (IllegalArgumentException invalidRuleSetException) {
            throw new ProblemException(ProblemDetail.of(
                    400, "Invalid risk rule set", invalidRuleSetException.getMessage(), "INVALID_RISK_RULES", correlationId));
        }
    }

    private RiskRuleDto toDto(RiskRule rule) {
        return switch (rule) {
            case RiskRule.MaxAmountRule maxAmountRule -> RiskRuleDto.builder()
                    .ruleId(maxAmountRule.ruleId())
                    .description(maxAmountRule.description())
                    .expressionType(RiskRuleDto.ExpressionTypeEnum.MAX_AMOUNT)
                    .threshold(maxAmountRule.threshold().toPlainString())
                    .scoreDelta(maxAmountRule.scoreDelta())
                    .action(toDtoAction(maxAmountRule.action()))
                    .enabled(maxAmountRule.enabled())
                    .build();
            case RiskRule.VelocityRule velocityRule -> RiskRuleDto.builder()
                    .ruleId(velocityRule.ruleId())
                    .description(velocityRule.description())
                    .expressionType(RiskRuleDto.ExpressionTypeEnum.VELOCITY_PER_MINUTE)
                    .threshold(Integer.toString(velocityRule.maxAttemptsPerMinute()))
                    .scoreDelta(velocityRule.scoreDelta())
                    .action(toDtoAction(velocityRule.action()))
                    .enabled(velocityRule.enabled())
                    .build();
            case RiskRule.BlockedCountryRule blockedCountryRule -> RiskRuleDto.builder()
                    .ruleId(blockedCountryRule.ruleId())
                    .description(blockedCountryRule.description())
                    .expressionType(RiskRuleDto.ExpressionTypeEnum.BLOCKED_COUNTRY)
                    .threshold(blockedCountryRule.blockedIsoCodes().stream().sorted().collect(Collectors.joining(",")))
                    .scoreDelta(blockedCountryRule.scoreDelta())
                    .action(toDtoAction(blockedCountryRule.action()))
                    .enabled(blockedCountryRule.enabled())
                    .build();
        };
    }

    private RiskRule toDomain(RiskRuleDto ruleDto) {
        String description = ruleDto.getDescription() == null ? "" : ruleDto.getDescription();
        RiskAction action = toDomainAction(ruleDto.getAction());
        return switch (ruleDto.getExpressionType()) {
            case MAX_AMOUNT -> new RiskRule.MaxAmountRule(
                    ruleDto.getRuleId(), description, new BigDecimal(ruleDto.getThreshold().trim()),
                    ruleDto.getScoreDelta(), action, ruleDto.getEnabled());
            case VELOCITY_PER_MINUTE -> new RiskRule.VelocityRule(
                    ruleDto.getRuleId(), description, Integer.parseInt(ruleDto.getThreshold().trim()),
                    ruleDto.getScoreDelta(), action, ruleDto.getEnabled());
            case BLOCKED_COUNTRY -> new RiskRule.BlockedCountryRule(
                    ruleDto.getRuleId(), description, parseIsoCodes(ruleDto.getThreshold()),
                    ruleDto.getScoreDelta(), action, ruleDto.getEnabled());
        };
    }

    private static RiskRuleAction toDtoAction(RiskAction action) {
        return switch (action) {
            case ALLOW -> RiskRuleAction.ALLOW;
            case REVIEW -> RiskRuleAction.REVIEW;
            case BLOCK -> RiskRuleAction.BLOCK;
        };
    }

    private static RiskAction toDomainAction(RiskRuleAction action) {
        return switch (action) {
            case ALLOW -> RiskAction.ALLOW;
            case REVIEW -> RiskAction.REVIEW;
            case BLOCK -> RiskAction.BLOCK;
        };
    }

    private static Set<String> parseIsoCodes(String countryCodesCsv) {
        if (countryCodesCsv == null || countryCodesCsv.isBlank()) {
            throw new IllegalArgumentException("BLOCKED_COUNTRY threshold must contain ISO country codes");
        }
        return Arrays.stream(countryCodesCsv.split(","))
                .map(String::trim)
                .filter(isoCode -> !isoCode.isEmpty())
                .map(isoCode -> isoCode.toUpperCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
    }
}
