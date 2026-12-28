package com.aegispay.services.risk.adapters.in.grpc;

import com.aegispay.contract.risk.v1.RiskDecision;
import com.aegispay.contract.risk.v1.RiskScoringService;
import com.aegispay.contract.risk.v1.ScorePaymentRequest;
import com.aegispay.contract.risk.v1.ScorePaymentResponse;
import com.aegispay.sdk.context.RequestContextHolder;
import com.aegispay.sdk.core.IdGenerator;
import com.aegispay.sdk.core.Money;
import com.aegispay.sdk.core.RequestContext;
import com.aegispay.sdk.core.TenantId;
import com.aegispay.services.risk.application.RiskScoringUseCase;
import com.aegispay.services.risk.application.RiskScoringUseCase.ScoreCommand;
import com.aegispay.services.risk.domain.RiskAction;
import com.aegispay.services.risk.domain.RiskEvaluator.Assessment;
import io.grpc.Status;
import io.quarkus.grpc.GrpcService;
import io.smallrye.common.annotation.Blocking;
import io.smallrye.mutiny.Uni;
import jakarta.inject.Inject;
import java.util.Locale;

@GrpcService
public class RiskScoringGrpcService implements RiskScoringService {
    private final RiskScoringUseCase scoringUseCase;

    @Inject
    public RiskScoringGrpcService(RiskScoringUseCase scoringUseCase) {
        this.scoringUseCase = scoringUseCase;
    }

    @Override
    @Blocking
    public Uni<ScorePaymentResponse> scorePayment(ScorePaymentRequest request) {
        return Uni.createFrom().item(() -> executeScoring(request));
    }

    private ScorePaymentResponse executeScoring(ScorePaymentRequest request) {
        if (request.getTenantId().isBlank()) {
            throw Status.INVALID_ARGUMENT.withDescription("tenant_id must not be blank").asRuntimeException();
        }
        if (!request.hasAmount() || request.getAmount().getAmount().isBlank()
                || request.getAmount().getCurrency().isBlank()) {
            throw Status.INVALID_ARGUMENT.withDescription("amount.amount and amount.currency are required")
                    .asRuntimeException();
        }

        final TenantId tenantId;
        final Money money;
        try {
            tenantId = new TenantId(request.getTenantId());
            money = Money.of(
                    request.getAmount().getAmount().trim(),
                    request.getAmount().getCurrency().trim());
        } catch (IllegalArgumentException invalidArgumentException) {
            throw Status.INVALID_ARGUMENT.withDescription(invalidArgumentException.getMessage()).asRuntimeException();
        }

        String correlationId = request.getCorrelationId().isBlank() ? IdGenerator.newId() : request.getCorrelationId();
        RequestContext requestContext = new RequestContext(
                tenantId, correlationId, null, IdGenerator.newId(), "grpc-risk", "v1", null, Locale.ROOT);

        try {
            Assessment assessment = RequestContextHolder.callWith(requestContext, () -> scoringUseCase.score(new ScoreCommand(
                    tenantId,
                    request.getPaymentId(),
                    request.getCustomerId(),
                    money,
                    request.getCountryCode(),
                    request.getVelocityKey())));

            return ScorePaymentResponse.newBuilder()
                    .setDecision(toProtoDecision(assessment.action()))
                    .setScore(assessment.score())
                    .setRuleSetVersion(assessment.ruleSetVersion())
                    .addAllTriggeredRuleIds(assessment.triggeredRuleIds())
                    .build();
        } catch (RuntimeException runtimeException) {
            throw runtimeException;
        } catch (Exception evaluationException) {
            throw Status.INTERNAL.withDescription("Risk evaluation failed").withCause(evaluationException).asRuntimeException();
        }
    }

    private static RiskDecision toProtoDecision(RiskAction action) {
        return switch (action) {
            case ALLOW -> RiskDecision.RISK_DECISION_ALLOW;
            case REVIEW -> RiskDecision.RISK_DECISION_REVIEW;
            case BLOCK -> RiskDecision.RISK_DECISION_BLOCK;
        };
    }
}
