package com.aegispay.services.risk;

import com.aegispay.sdk.core.Money;
import com.aegispay.sdk.core.TenantId;
import com.aegispay.services.risk.application.RiskPorts.InvalidationBusPort;
import com.aegispay.services.risk.application.RiskPorts.RiskAuditPort;
import com.aegispay.services.risk.application.RiskPorts.RuleSetCachePort;
import com.aegispay.services.risk.application.RiskPorts.RuleStorePort;
import com.aegispay.services.risk.application.RiskPorts.VelocityCounterPort;
import com.aegispay.services.risk.domain.RiskEvaluator.Assessment;
import com.aegispay.services.risk.domain.RiskRuleSet;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Alternative;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

@Alternative
@Priority(1)
@ApplicationScoped
public class InMemoryRiskAdapter
        implements RuleStorePort, RuleSetCachePort, VelocityCounterPort, InvalidationBusPort, RiskAuditPort {

    private final Map<String, RiskRuleSet> store = new ConcurrentHashMap<>();
    private final Map<String, RiskRuleSet> l2Cache = new ConcurrentHashMap<>();
    private final Map<String, AtomicLong> velocity = new ConcurrentHashMap<>();
    private final List<Consumer<String>> subscribers = new CopyOnWriteArrayList<>();
    private final List<String> publishedInvalidations = new CopyOnWriteArrayList<>();
    private final List<String> auditedPayments = new CopyOnWriteArrayList<>();

    public List<String> publishedInvalidations() {
        return publishedInvalidations;
    }

    public List<String> auditedPayments() {
        return auditedPayments;
    }

    @Override
    public Optional<RiskRuleSet> findActive(TenantId tenantId) {
        return Optional.ofNullable(store.get(tenantId.value()));
    }

    @Override
    public void save(TenantId tenantId, RiskRuleSet ruleSet) {
        store.put(tenantId.value(), ruleSet);
    }

    @Override
    public Optional<RiskRuleSet> get(String key) {
        return Optional.ofNullable(l2Cache.get(key));
    }

    @Override
    public void put(String key, RiskRuleSet value, Duration ttl) {
        l2Cache.put(key, value);
    }

    @Override
    public void evict(String key) {
        l2Cache.remove(key);
    }

    @Override
    public long recordAttempt(TenantId tenantId, String velocityKey, Duration window, int maxAllowed) {
        String key = tenantId.value() + ":" + velocityKey;
        return velocity.computeIfAbsent(key, k -> new AtomicLong()).incrementAndGet();
    }

    @Override
    public void publishRuleSetUpdated(String cacheKey) {
        publishedInvalidations.add(cacheKey);
        subscribers.forEach(consumer -> consumer.accept(cacheKey));
    }

    @Override
    public void subscribe(Consumer<String> onInvalidated) {
        subscribers.add(onInvalidated);
    }

    @Override
    public void record(
            TenantId tenantId,
            String paymentId,
            String customerId,
            Money amount,
            String countryCode,
            Assessment assessment) {
        auditedPayments.add(tenantId.value() + ":" + paymentId + ":" + assessment.action().name());
    }
}
