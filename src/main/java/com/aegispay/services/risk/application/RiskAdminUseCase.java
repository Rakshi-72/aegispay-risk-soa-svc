package com.aegispay.services.risk.application;

import com.aegispay.sdk.context.RequestContextHolder;
import com.aegispay.sdk.core.TenantId;
import com.aegispay.sdk.observability.AuditLogger;
import com.aegispay.services.risk.application.RiskPorts.RuleStorePort;
import com.aegispay.services.risk.domain.RiskRuleSet;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

@ApplicationScoped
public class RiskAdminUseCase {
    private final RuleStorePort ruleStore;
    private final RiskScoringUseCase scoringUseCase;

    @Inject
    public RiskAdminUseCase(RuleStorePort ruleStore, RiskScoringUseCase scoringUseCase) {
        this.ruleStore = ruleStore;
        this.scoringUseCase = scoringUseCase;
    }

    public RiskRuleSet getActiveRuleSet() {
        TenantId tenantId = RequestContextHolder.current().tenantId();
        return scoringUseCase.getActiveRuleSet(tenantId);
    }

    public RiskRuleSet replaceRuleSet(RiskRuleSet ruleSet) {
        TenantId tenantId = RequestContextHolder.current().tenantId();
        ruleStore.save(tenantId, ruleSet);
        scoringUseCase.updateCachedRuleSet(tenantId, ruleSet);
        AuditLogger.record("RISK_RULES_REPLACE", "RISK_RULESET", "v" + ruleSet.version(), "SUCCESS");
        return ruleSet;
    }
}
