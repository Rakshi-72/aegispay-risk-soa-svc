package com.aegispay.services.risk.adapters.out.yaml;

import com.aegispay.services.risk.application.RiskPorts.DefaultRuleSetPort;
import com.aegispay.services.risk.domain.RiskAction;
import com.aegispay.services.risk.domain.RiskRule;
import com.aegispay.services.risk.domain.RiskRuleSet;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import jakarta.enterprise.context.ApplicationScoped;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Loads declarative YAML risk rules into the immutable sealed {@link RiskRuleSet} AST (zero eval()).
 */
@ApplicationScoped
public class YamlRuleLoader implements DefaultRuleSetPort {
    private static final String DEFAULT_RESOURCE = "risk-rules/default-rules.yaml";
    private final ObjectMapper yamlMapper = new ObjectMapper(new YAMLFactory());

    private record YamlRuleSet(int version, List<YamlRule> rules) {}

    private record YamlRule(
            String ruleId,
            String description,
            String expressionType,
            String threshold,
            int scoreDelta,
            RiskAction action,
            boolean enabled) {}

    public RiskRuleSet loadDefault() {
        try (InputStream inputStream = Thread.currentThread().getContextClassLoader().getResourceAsStream(DEFAULT_RESOURCE)) {
            if (inputStream == null) {
                throw new IllegalStateException("Missing default risk rules resource: " + DEFAULT_RESOURCE);
            }
            return parse(inputStream);
        } catch (IOException ioException) {
            throw new IllegalStateException("Failed to load default risk rules from " + DEFAULT_RESOURCE, ioException);
        }
    }

    public RiskRuleSet parse(InputStream inputStream) throws IOException {
        YamlRuleSet yamlRuleSet = yamlMapper.readValue(inputStream, YamlRuleSet.class);
        List<RiskRule> rules = yamlRuleSet.rules().stream().map(this::toDomainRule).toList();
        return new RiskRuleSet(yamlRuleSet.version(), rules);
    }

    private RiskRule toDomainRule(YamlRule yamlRule) {
        String description = yamlRule.description() == null ? "" : yamlRule.description();
        return switch (yamlRule.expressionType()) {
            case "MAX_AMOUNT" -> new RiskRule.MaxAmountRule(
                    yamlRule.ruleId(), description, new BigDecimal(yamlRule.threshold().trim()),
                    yamlRule.scoreDelta(), yamlRule.action(), yamlRule.enabled());
            case "VELOCITY_PER_MINUTE" -> new RiskRule.VelocityRule(
                    yamlRule.ruleId(), description, Integer.parseInt(yamlRule.threshold().trim()),
                    yamlRule.scoreDelta(), yamlRule.action(), yamlRule.enabled());
            case "BLOCKED_COUNTRY" -> new RiskRule.BlockedCountryRule(
                    yamlRule.ruleId(), description, parseIsoCodes(yamlRule.threshold()),
                    yamlRule.scoreDelta(), yamlRule.action(), yamlRule.enabled());
            default -> throw new IllegalArgumentException("Unsupported rule expressionType: " + yamlRule.expressionType());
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
