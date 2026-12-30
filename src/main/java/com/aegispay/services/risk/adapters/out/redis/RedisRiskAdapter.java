package com.aegispay.services.risk.adapters.out.redis;

import com.aegispay.sdk.caching.RedisScripts;
import com.aegispay.sdk.core.IdGenerator;
import com.aegispay.sdk.core.TenantId;
import com.aegispay.services.risk.application.RiskPorts.InvalidationBusPort;
import com.aegispay.services.risk.application.RiskPorts.RuleSetCachePort;
import com.aegispay.services.risk.application.RiskPorts.VelocityCounterPort;
import com.aegispay.services.risk.domain.RiskAction;
import com.aegispay.services.risk.domain.RiskRule;
import com.aegispay.services.risk.domain.RiskRuleSet;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.redis.datasource.RedisDataSource;
import io.quarkus.redis.datasource.pubsub.PubSubCommands;
import io.quarkus.redis.datasource.value.ValueCommands;
import io.vertx.mutiny.redis.client.Response;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

@ApplicationScoped
public class RedisRiskAdapter implements RuleSetCachePort, VelocityCounterPort, InvalidationBusPort {
    private static final Logger LOG = Logger.getLogger(RedisRiskAdapter.class);
    private static final String INVALIDATE_CHANNEL = "aegis:risk:rules:invalidate";

    private final RedisDataSource redisDataSource;
    private final ValueCommands<String, String> valueCommands;
    private final PubSubCommands<String> pubSubCommands;
    private final ObjectMapper objectMapper;
    private final boolean redisEnabled;

    private record CachedRuleSet(int version, List<CachedRule> rules) {}

    private record CachedRule(
            String ruleId,
            String description,
            String expressionType,
            String threshold,
            int scoreDelta,
            RiskAction action,
            boolean enabled) {}

    @Inject
    public RedisRiskAdapter(
            RedisDataSource redisDataSource,
            ObjectMapper objectMapper,
            @ConfigProperty(name = "aegis.risk.redis.enabled", defaultValue = "true") boolean redisEnabled) {
        this.redisDataSource = redisDataSource;
        this.valueCommands = redisEnabled ? redisDataSource.value(String.class) : null;
        this.pubSubCommands = redisEnabled ? redisDataSource.pubsub(String.class) : null;
        this.objectMapper = objectMapper;
        this.redisEnabled = redisEnabled;
    }

    @Override
    public Optional<RiskRuleSet> get(String key) {
        if (!redisEnabled) {
            return Optional.empty();
        }
        try {
            String cachedJson = valueCommands.get(key);
            if (cachedJson == null || cachedJson.isBlank()) {
                return Optional.empty();
            }
            return Optional.of(deserialize(cachedJson));
        } catch (RuntimeException runtimeException) {
            LOG.warnf(runtimeException, "Redis L2 GET failed for key=%s; falling back to store", key);
            return Optional.empty();
        }
    }

    @Override
    public void put(String key, RiskRuleSet value, Duration ttl) {
        if (!redisEnabled) {
            return;
        }
        try {
            long ttlMillis = Math.max(1L, ttl.toMillis());
            valueCommands.psetex(key, ttlMillis, serialize(value));
        } catch (RuntimeException runtimeException) {
            LOG.warnf(runtimeException, "Redis L2 PUT failed for key=%s", key);
        }
    }

    @Override
    public void evict(String key) {
        if (!redisEnabled) {
            return;
        }
        try {
            redisDataSource.key().del(key);
        } catch (RuntimeException runtimeException) {
            LOG.warnf(runtimeException, "Redis L2 DEL failed for key=%s", key);
        }
    }

    @Override
    public long recordAttempt(TenantId tenantId, String velocityKey, Duration window, int maxAllowed) {
        if (!redisEnabled) {
            throw new IllegalStateException(
                    "Risk velocity limiter is disabled; delegate to the configured payment risk failure policy");
        }
        String key = "t:" + tenantId.value() + ":risk-velocity:v1:" + velocityKey;
        String nowEpochMillis = Long.toString(Instant.now().toEpochMilli());
        String windowMillis = Long.toString(Math.max(1L, window.toMillis()));
        String maxAllowedText = Integer.toString(Math.max(1, maxAllowed));
        String memberId = IdGenerator.newId();

        Response evalResponse = redisDataSource.execute(
                "EVAL",
                RedisScripts.SLIDING_WINDOW_RATE_LIMIT_LUA,
                "1",
                key,
                nowEpochMillis,
                windowMillis,
                maxAllowedText,
                memberId);
        long isAllowedFlag = evalResponse.get(0).toLong();
        long attemptCount = evalResponse.get(1).toLong();
        return isAllowedFlag == 1L ? attemptCount : attemptCount + 1L;
    }

    @Override
    public void publishRuleSetUpdated(String cacheKey) {
        if (!redisEnabled) {
            return;
        }
        try {
            pubSubCommands.publish(INVALIDATE_CHANNEL, cacheKey);
        } catch (RuntimeException runtimeException) {
            LOG.warnf(runtimeException, "Redis Pub/Sub publish failed on channel=%s", INVALIDATE_CHANNEL);
        }
    }

    @Override
    public void subscribe(Consumer<String> onInvalidated) {
        if (!redisEnabled) {
            return;
        }
        try {
            pubSubCommands.subscribe(INVALIDATE_CHANNEL, onInvalidated);
        } catch (RuntimeException runtimeException) {
            LOG.warnf(runtimeException, "Redis Pub/Sub subscribe failed on channel=%s; L1 TTL remains active", INVALIDATE_CHANNEL);
        }
    }

    private String serialize(RiskRuleSet ruleSet) {
        List<CachedRule> rules = ruleSet.rules().stream().map(RedisRiskAdapter::toCachedRule).toList();
        try {
            return objectMapper.writeValueAsString(new CachedRuleSet(ruleSet.version(), rules));
        } catch (JsonProcessingException jsonException) {
            throw new IllegalStateException("Failed to serialize RiskRuleSet for Redis L2", jsonException);
        }
    }

    private RiskRuleSet deserialize(String json) {
        try {
            CachedRuleSet cachedRuleSet = objectMapper.readValue(json, CachedRuleSet.class);
            List<RiskRule> rules = cachedRuleSet.rules().stream().map(RedisRiskAdapter::toDomainRule).toList();
            return new RiskRuleSet(cachedRuleSet.version(), rules);
        } catch (JsonProcessingException jsonException) {
            throw new IllegalStateException("Failed to deserialize RiskRuleSet from Redis L2", jsonException);
        }
    }

    private static CachedRule toCachedRule(RiskRule rule) {
        return switch (rule) {
            case RiskRule.MaxAmountRule maxAmountRule -> new CachedRule(
                    maxAmountRule.ruleId(), maxAmountRule.description(), "MAX_AMOUNT",
                    maxAmountRule.threshold().toPlainString(), maxAmountRule.scoreDelta(), maxAmountRule.action(), maxAmountRule.enabled());
            case RiskRule.VelocityRule velocityRule -> new CachedRule(
                    velocityRule.ruleId(), velocityRule.description(), "VELOCITY_PER_MINUTE",
                    Integer.toString(velocityRule.maxAttemptsPerMinute()), velocityRule.scoreDelta(), velocityRule.action(), velocityRule.enabled());
            case RiskRule.BlockedCountryRule blockedCountryRule -> new CachedRule(
                    blockedCountryRule.ruleId(), blockedCountryRule.description(), "BLOCKED_COUNTRY",
                    String.join(",", blockedCountryRule.blockedIsoCodes()), blockedCountryRule.scoreDelta(), blockedCountryRule.action(), blockedCountryRule.enabled());
        };
    }

    private static RiskRule toDomainRule(CachedRule cachedRule) {
        return switch (cachedRule.expressionType()) {
            case "MAX_AMOUNT" -> new RiskRule.MaxAmountRule(
                    cachedRule.ruleId(), cachedRule.description(), new BigDecimal(cachedRule.threshold()),
                    cachedRule.scoreDelta(), cachedRule.action(), cachedRule.enabled());
            case "VELOCITY_PER_MINUTE" -> new RiskRule.VelocityRule(
                    cachedRule.ruleId(), cachedRule.description(), Integer.parseInt(cachedRule.threshold()),
                    cachedRule.scoreDelta(), cachedRule.action(), cachedRule.enabled());
            case "BLOCKED_COUNTRY" -> new RiskRule.BlockedCountryRule(
                    cachedRule.ruleId(), cachedRule.description(), Set.of(cachedRule.threshold().split(",")),
                    cachedRule.scoreDelta(), cachedRule.action(), cachedRule.enabled());
            default -> throw new IllegalArgumentException("Unknown cached expressionType: " + cachedRule.expressionType());
        };
    }
}
