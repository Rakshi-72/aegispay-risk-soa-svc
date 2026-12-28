package com.aegispay.services.risk.adapters.out.mongo;

import com.aegispay.sdk.core.IdGenerator;
import com.aegispay.sdk.core.Money;
import com.aegispay.sdk.core.TenantId;
import com.aegispay.sdk.persistence.mongo.MongoMigrationRunner.MigrationStep;
import com.aegispay.sdk.persistence.mongo.TenantScopedCollection;
import com.aegispay.sdk.persistence.mongo.TenantScopedDatabase;
import com.aegispay.services.risk.application.RiskPorts.RiskAuditPort;
import com.aegispay.services.risk.application.RiskPorts.RuleStorePort;
import com.aegispay.services.risk.domain.RiskAction;
import com.aegispay.services.risk.domain.RiskEvaluator.Assessment;
import com.aegispay.services.risk.domain.RiskRule;
import com.aegispay.services.risk.domain.RiskRuleSet;
import com.mongodb.client.ClientSession;
import com.mongodb.client.MongoClient;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.ReplaceOptions;
import com.mongodb.client.model.ValidationLevel;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.bson.Document;
import org.bson.types.Decimal128;
import org.eclipse.microprofile.config.inject.ConfigProperty;

@ApplicationScoped
public class RiskMongoAdapter implements RuleStorePort, RiskAuditPort {
    private static final String RULES_COLLECTION = "risk_rule_sets";
    private static final String AUDIT_COLLECTION = "risk_scoring_audit";
    private static final String LOCKS_COLLECTION = "distributed_locks";
    private static final String ACTIVE_RULE_DOC_ID = "active";

    private final MongoClient mongoClient;
    private final String databaseName;
    private final boolean autoMigrate;

    @Inject
    public RiskMongoAdapter(
            MongoClient mongoClient,
            @ConfigProperty(name = "quarkus.mongodb.database", defaultValue = "risk_db") String databaseName,
            @ConfigProperty(name = "aegis.mongodb.auto-migrate", defaultValue = "true") boolean autoMigrate) {
        this.mongoClient = mongoClient;
        this.databaseName = databaseName;
        this.autoMigrate = autoMigrate;
    }

    void onStart(@Observes StartupEvent event) {
        if (autoMigrate) {
            scopedDb().migrationRunner(LOCKS_COLLECTION, Clock.systemUTC()).applyPending(
                    "risk-" + UUID.randomUUID(),
                    List.of(new MigrationStep(1, "init-risk-rules-and-audit", this::migrateV1)));
        }
    }

    private void migrateV1(com.mongodb.client.MongoDatabase unused) {
        TenantScopedDatabase scopedDatabase = scopedDb();
        Document rulesSchema = new Document("$jsonSchema", new Document("bsonType", "object")
                .append("required", List.of("tenantId", "ruleSetKey", "version", "rules"))
                .append("properties", new Document()
                        .append("tenantId", new Document("bsonType", "string"))
                        .append("ruleSetKey", new Document("bsonType", "string"))
                        .append("version", new Document("bsonType", "int"))
                        .append("rules", new Document("bsonType", "array"))));
        scopedDatabase.createCollectionIfAbsent(RULES_COLLECTION, rulesSchema, ValidationLevel.MODERATE);
        scopedDatabase.createIndex(RULES_COLLECTION, Indexes.ascending("tenantId", "ruleSetKey"), new IndexOptions().unique(true));

        Document auditSchema = new Document("$jsonSchema", new Document("bsonType", "object")
                .append("required", List.of("tenantId", "paymentId", "decision", "score", "createdAt"))
                .append("properties", new Document()
                        .append("tenantId", new Document("bsonType", "string"))
                        .append("amountDecimal", new Document("bsonType", "decimal"))));
        scopedDatabase.createCollectionIfAbsent(AUDIT_COLLECTION, auditSchema, ValidationLevel.MODERATE);
        scopedDatabase.createIndex(AUDIT_COLLECTION, Indexes.ascending("tenantId", "paymentId"));
        scopedDatabase.createIndex(
                AUDIT_COLLECTION,
                Indexes.ascending("createdAt"),
                new IndexOptions().expireAfter(30L, TimeUnit.DAYS));
    }

    @Override
    public Optional<RiskRuleSet> findActive(TenantId tenantId) {
        Document ruleSetDocument = rulesCollection().find(Filters.eq("ruleSetKey", ACTIVE_RULE_DOC_ID)).first();
        if (ruleSetDocument == null) {
            return Optional.empty();
        }
        int version = ruleSetDocument.getInteger("version");
        List<Document> rawRules = ruleSetDocument.getList("rules", Document.class, List.of());
        List<RiskRule> rules = rawRules.stream().map(RiskMongoAdapter::fromDocument).toList();
        return Optional.of(new RiskRuleSet(version, rules));
    }

    @Override
    public void save(TenantId tenantId, RiskRuleSet ruleSet) {
        Document ruleSetDocument = new Document()
                .append("tenantId", tenantId.value())
                .append("ruleSetKey", ACTIVE_RULE_DOC_ID)
                .append("version", ruleSet.version())
                .append("rules", ruleSet.rules().stream().map(RiskMongoAdapter::toDocument).toList())
                .append("updatedAt", Date.from(Instant.now()));
        try (ClientSession session = mongoClient.startSession()) {
            rulesCollection().replaceOne(
                    session,
                    Filters.eq("ruleSetKey", ACTIVE_RULE_DOC_ID),
                    ruleSetDocument,
                    new ReplaceOptions().upsert(true));
        }
    }

    @Override
    public void record(
            TenantId tenantId,
            String paymentId,
            String customerId,
            Money amount,
            String countryCode,
            Assessment assessment) {
        Document auditDocument = new Document()
                .append("_id", IdGenerator.newId())
                .append("tenantId", tenantId.value())
                .append("paymentId", paymentId)
                .append("customerId", customerId)
                .append("amountDecimal", new Decimal128(amount.amount()))
                .append("currency", amount.currency().getCurrencyCode())
                .append("countryCode", countryCode == null ? "" : countryCode)
                .append("decision", assessment.action().name())
                .append("score", assessment.score())
                .append("ruleSetVersion", assessment.ruleSetVersion())
                .append("triggeredRuleIds", assessment.triggeredRuleIds())
                .append("createdAt", Date.from(Instant.now()));
        auditCollection().insertOne(auditDocument);
    }

    private TenantScopedDatabase scopedDb() {
        return new TenantScopedDatabase(mongoClient.getDatabase(databaseName));
    }

    private TenantScopedCollection<Document> rulesCollection() {
        return scopedDb().collection(RULES_COLLECTION);
    }

    private TenantScopedCollection<Document> auditCollection() {
        return scopedDb().collection(AUDIT_COLLECTION);
    }

    private static Document toDocument(RiskRule rule) {
        return switch (rule) {
            case RiskRule.MaxAmountRule maxAmountRule -> new Document()
                    .append("ruleId", maxAmountRule.ruleId())
                    .append("description", maxAmountRule.description())
                    .append("expressionType", "MAX_AMOUNT")
                    .append("threshold", maxAmountRule.threshold().toPlainString())
                    .append("scoreDelta", maxAmountRule.scoreDelta())
                    .append("action", maxAmountRule.action().name())
                    .append("enabled", maxAmountRule.enabled());
            case RiskRule.VelocityRule velocityRule -> new Document()
                    .append("ruleId", velocityRule.ruleId())
                    .append("description", velocityRule.description())
                    .append("expressionType", "VELOCITY_PER_MINUTE")
                    .append("threshold", Integer.toString(velocityRule.maxAttemptsPerMinute()))
                    .append("scoreDelta", velocityRule.scoreDelta())
                    .append("action", velocityRule.action().name())
                    .append("enabled", velocityRule.enabled());
            case RiskRule.BlockedCountryRule blockedCountryRule -> new Document()
                    .append("ruleId", blockedCountryRule.ruleId())
                    .append("description", blockedCountryRule.description())
                    .append("expressionType", "BLOCKED_COUNTRY")
                    .append("threshold", blockedCountryRule.blockedIsoCodes().stream().sorted().collect(Collectors.joining(",")))
                    .append("scoreDelta", blockedCountryRule.scoreDelta())
                    .append("action", blockedCountryRule.action().name())
                    .append("enabled", blockedCountryRule.enabled());
        };
    }

    private static RiskRule fromDocument(Document ruleDocument) {
        String ruleId = ruleDocument.getString("ruleId");
        String description = ruleDocument.getString("description");
        String expressionType = ruleDocument.getString("expressionType");
        String threshold = ruleDocument.getString("threshold");
        int scoreDelta = ruleDocument.getInteger("scoreDelta");
        RiskAction action = RiskAction.valueOf(ruleDocument.getString("action"));
        boolean isEnabled = ruleDocument.getBoolean("enabled", true);
        return switch (expressionType) {
            case "MAX_AMOUNT" -> new RiskRule.MaxAmountRule(
                    ruleId, description, new BigDecimal(threshold), scoreDelta, action, isEnabled);
            case "VELOCITY_PER_MINUTE" -> new RiskRule.VelocityRule(
                    ruleId, description, Integer.parseInt(threshold), scoreDelta, action, isEnabled);
            case "BLOCKED_COUNTRY" -> new RiskRule.BlockedCountryRule(
                    ruleId, description, Set.of(threshold.split(",")), scoreDelta, action, isEnabled);
            default -> throw new IllegalArgumentException("Unsupported rule expressionType in MongoDB: " + expressionType);
        };
    }
}
