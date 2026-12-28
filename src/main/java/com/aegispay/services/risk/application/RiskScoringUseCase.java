package com.aegispay.services.risk.application;

import com.aegispay.sdk.caching.CacheKey;
import com.aegispay.sdk.caching.TwoTierCache;
import com.aegispay.sdk.core.Money;
import com.aegispay.sdk.core.TenantId;
import com.aegispay.services.risk.application.RiskPorts.DefaultRuleSetPort;
import com.aegispay.services.risk.application.RiskPorts.InvalidationBusPort;
import com.aegispay.services.risk.application.RiskPorts.RiskAuditPort;
import com.aegispay.services.risk.application.RiskPorts.RuleSetCachePort;
import com.aegispay.services.risk.application.RiskPorts.RuleStorePort;
import com.aegispay.services.risk.application.RiskPorts.VelocityCounterPort;
import com.aegispay.services.risk.domain.RiskEvaluator;
import com.aegispay.services.risk.domain.RiskEvaluator.Assessment;
import com.aegispay.services.risk.domain.RiskRule;
import com.aegispay.services.risk.domain.RiskRuleSet;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import org.jboss.logging.Logger;

@ApplicationScoped
public class RiskScoringUseCase {
    private static final Logger LOG = Logger.getLogger(RiskScoringUseCase.class);
    private static final String CACHE_NAME = "risk-rules";
    private static final String CACHE_VERSION = "v1";
    private static final String CACHE_ITEM = "active";
    private static final Duration VELOCITY_WINDOW = Duration.ofMinutes(1);
    private static final int DEFAULT_MAX_VELOCITY = 1000;

    public record ScoreCommand(
            TenantId tenantId,
            String paymentId,
            String customerId,
            Money amount,
            String countryCode,
            String velocityKey) {}

    private final RuleStorePort ruleStore;
    private final VelocityCounterPort velocityCounter;
    private final InvalidationBusPort invalidationBus;
    private final RiskAuditPort auditPort;
    private final DefaultRuleSetPort defaultRuleSetPort;
    private final TwoTierCache<RiskRuleSet> ruleCache;

    @Inject
    public RiskScoringUseCase(
            RuleStorePort ruleStore,
            RuleSetCachePort ruleSetCachePort,
            VelocityCounterPort velocityCounter,
            InvalidationBusPort invalidationBus,
            RiskAuditPort auditPort,
            DefaultRuleSetPort defaultRuleSetPort) {
        this.ruleStore = ruleStore;
        this.velocityCounter = velocityCounter;
        this.invalidationBus = invalidationBus;
        this.auditPort = auditPort;
        this.defaultRuleSetPort = defaultRuleSetPort;
        this.ruleCache = new TwoTierCache<>(
                1_000,
                Duration.ofSeconds(30),
                Duration.ofMinutes(5),
                Duration.ofSeconds(15),
                0.15,
                ruleSetCachePort,
                Clock.systemUTC());
    }

    @PostConstruct
    void initInvalidationSubscription() {
        invalidationBus.subscribe(ruleCache::evictLocal);
    }

    public Assessment score(ScoreCommand scoreCommand) {
        RiskRuleSet ruleSet = getActiveRuleSet(scoreCommand.tenantId());
        int maxVelocity = resolveMaxVelocityLimit(ruleSet);
        String effectiveVelocityKey = (scoreCommand.velocityKey() == null || scoreCommand.velocityKey().isBlank())
                ? scoreCommand.customerId()
                : scoreCommand.velocityKey();
        long attemptCount = velocityCounter.recordAttempt(
                scoreCommand.tenantId(), effectiveVelocityKey, VELOCITY_WINDOW, maxVelocity);

        Assessment assessment = RiskEvaluator.evaluate(
                ruleSet, scoreCommand.amount(), scoreCommand.countryCode(), attemptCount);
        try {
            auditPort.record(
                    scoreCommand.tenantId(), scoreCommand.paymentId(), scoreCommand.customerId(),
                    scoreCommand.amount(), scoreCommand.countryCode(), assessment);
        } catch (RuntimeException runtimeException) {
            LOG.warnf(runtimeException, "Best-effort risk audit write failed for paymentId=%s", scoreCommand.paymentId());
        }
        return assessment;
    }

    public RiskRuleSet getActiveRuleSet(TenantId tenantId) {
        String ruleCacheKey = cacheKey(tenantId);
        return ruleCache.getOrLoad(
                ruleCacheKey,
                () -> ruleStore.findActive(tenantId).or(() -> Optional.of(defaultRuleSetPort.loadDefault())))
                .orElseGet(defaultRuleSetPort::loadDefault);
    }

    public void updateCachedRuleSet(TenantId tenantId, RiskRuleSet ruleSet) {
        String ruleCacheKey = cacheKey(tenantId);
        ruleCache.put(ruleCacheKey, ruleSet);
        invalidationBus.publishRuleSetUpdated(ruleCacheKey);
    }

    static String cacheKey(TenantId tenantId) {
        return CacheKey.of(tenantId, CACHE_NAME, CACHE_VERSION, CACHE_ITEM);
    }

    private static int resolveMaxVelocityLimit(RiskRuleSet ruleSet) {
        return ruleSet.rules().stream()
                .filter(RiskRule::enabled)
                .filter(RiskRule.VelocityRule.class::isInstance)
                .map(RiskRule.VelocityRule.class::cast)
                .mapToInt(RiskRule.VelocityRule::maxAttemptsPerMinute)
                .max()
                .orElse(DEFAULT_MAX_VELOCITY);
    }
}
