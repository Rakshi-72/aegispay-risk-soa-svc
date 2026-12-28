package com.aegispay.services.risk.application;

import com.aegispay.sdk.caching.TwoTierCache.DistributedCachePort;
import com.aegispay.sdk.core.Money;
import com.aegispay.sdk.core.TenantId;
import com.aegispay.services.risk.domain.RiskEvaluator.Assessment;
import com.aegispay.services.risk.domain.RiskRuleSet;
import java.time.Duration;
import java.util.Optional;
import java.util.function.Consumer;

public final class RiskPorts {

    private RiskPorts() {}

    public interface RuleStorePort {
        Optional<RiskRuleSet> findActive(TenantId tenantId);

        void save(TenantId tenantId, RiskRuleSet ruleSet);
    }

    public interface DefaultRuleSetPort {
        RiskRuleSet loadDefault();
    }

    public interface RuleSetCachePort extends DistributedCachePort<RiskRuleSet> {}

    public interface VelocityCounterPort {
        /**
         * Records a payment attempt in the sliding window and returns the attempt count.
         * When {@code maxAllowed} is already reached, returns {@code maxAllowed + 1} so
         * downstream rule evaluation triggers the velocity rule deterministically.
         */
        long recordAttempt(TenantId tenantId, String velocityKey, Duration window, int maxAllowed);
    }

    public interface InvalidationBusPort {
        void publishRuleSetUpdated(String cacheKey);

        void subscribe(Consumer<String> onInvalidated);
    }

    public interface RiskAuditPort {
        void record(
                TenantId tenantId,
                String paymentId,
                String customerId,
                Money amount,
                String countryCode,
                Assessment assessment);
    }
}
