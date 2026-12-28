package com.aegispay.services.risk.adapters.in.rest;

import com.aegispay.contract.risk.admin.v1.api.RiskRulesApi;
import com.aegispay.contract.risk.admin.v1.model.RiskRuleSetDto;
import com.aegispay.sdk.context.RequestContextHolder;
import com.aegispay.sdk.ext.runtime.WithRequestContext;
import com.aegispay.services.risk.application.RiskAdminUseCase;
import com.aegispay.services.risk.domain.RiskRuleSet;
import io.smallrye.common.annotation.RunOnVirtualThread;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.EntityTag;
import jakarta.ws.rs.core.Response;

@Path("/v1/risk/rules")
@RolesAllowed("risk:admin")
@WithRequestContext
@RunOnVirtualThread
public class RiskRulesRestResource implements RiskRulesApi {
    private final RiskAdminUseCase adminUseCase;
    private final RiskContractMapper mapper;

    @Inject
    public RiskRulesRestResource(RiskAdminUseCase adminUseCase, RiskContractMapper mapper) {
        this.adminUseCase = adminUseCase;
        this.mapper = mapper;
    }

    @Override
    public Response getActiveRuleSet() {
        RiskRuleSet activeRuleSet = adminUseCase.getActiveRuleSet();
        RiskRuleSetDto ruleSetDto = mapper.toDto(activeRuleSet);
        return Response.ok(ruleSetDto).tag(new EntityTag("v" + activeRuleSet.version())).build();
    }

    @Override
    public Response replaceRuleSet(RiskRuleSetDto riskRuleSetDto) {
        String correlationId = RequestContextHolder.current().correlationId();
        RiskRuleSet validatedRuleSet = mapper.toDomain(riskRuleSetDto, correlationId);
        RiskRuleSet savedRuleSet = adminUseCase.replaceRuleSet(validatedRuleSet);
        return Response.ok(mapper.toDto(savedRuleSet)).tag(new EntityTag("v" + savedRuleSet.version())).build();
    }
}
