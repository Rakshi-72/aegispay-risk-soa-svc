package com.aegispay.services.risk;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aegispay.contract.risk.v1.DecimalMoney;
import com.aegispay.contract.risk.v1.RiskDecision;
import com.aegispay.contract.risk.v1.RiskScoringService;
import com.aegispay.contract.risk.v1.ScorePaymentRequest;
import com.aegispay.contract.risk.v1.ScorePaymentResponse;
import io.quarkus.grpc.GrpcClient;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.ws.rs.core.MediaType;
import java.time.Duration;
import org.junit.jupiter.api.Test;

@QuarkusTest
@QuarkusTestResource(OidcTestResource.class)
class RiskServiceTest {

    @GrpcClient("risk-scoring")
    RiskScoringService riskClient;

    @Inject
    InMemoryRiskAdapter inMemory;

    @Test
    void scoresPaymentsOverGrpcAndEnforcesVelocityAndLiveTenantRuleUpdates() {
        // 1. Clean payment -> ALLOW
        ScorePaymentResponse allowResp = score("tenant-a", "pay-1", "cust-1", "50.00", "US", "vk-clean");
        assertEquals(RiskDecision.RISK_DECISION_ALLOW, allowResp.getDecision());
        assertEquals("v1", allowResp.getRuleSetVersion());
        assertEquals(0, allowResp.getScore());

        // 2. High amount -> REVIEW
        ScorePaymentResponse reviewResp = score("tenant-a", "pay-2", "cust-2", "2500.00", "US", "vk-review");
        assertEquals(RiskDecision.RISK_DECISION_REVIEW, reviewResp.getDecision());
        assertEquals(45, reviewResp.getScore());

        // 3. Blocked country -> BLOCK
        ScorePaymentResponse blockedCountry = score("tenant-a", "pay-3", "cust-3", "15.00", "IR", "vk-country");
        assertEquals(RiskDecision.RISK_DECISION_BLOCK, blockedCountry.getDecision());
        assertTrue(blockedCountry.getTriggeredRuleIdsList().contains("blocked-high-risk-country"));

        // 4. Velocity limit (default max = 5/min; 6th attempt -> BLOCK)
        for (int i = 1; i <= 5; i++) {
            ScorePaymentResponse ok = score("tenant-a", "pay-v-" + i, "cust-v", "20.00", "US", "vk-burst");
            assertEquals(RiskDecision.RISK_DECISION_ALLOW, ok.getDecision());
        }
        ScorePaymentResponse throttled = score("tenant-a", "pay-v-6", "cust-v", "20.00", "US", "vk-burst");
        assertEquals(RiskDecision.RISK_DECISION_BLOCK, throttled.getDecision());
        assertTrue(throttled.getTriggeredRuleIdsList().contains("velocity-per-minute"));

        String tenantAAdminToken = OidcTestResource.token("tenant-a", "risk:admin");
        String tenantBNoAdminToken = OidcTestResource.token("tenant-b", "payment:read", "payment:write");

        // Missing JWT -> 401; non-admin role -> 403
        given().when().get("/v1/risk/rules").then().statusCode(401);
        given().auth().oauth2(tenantBNoAdminToken).when().get("/v1/risk/rules").then().statusCode(403);

        // 5. GET default rules over REST
        given()
                .auth().oauth2(tenantAAdminToken)
                .when()
                .get("/v1/risk/rules")
                .then()
                .statusCode(200)
                .header("ETag", equalTo("\"v1\""))
                .body("version", equalTo(1))
                .body("rules", hasSize(4));

        // 6. PUT tenant-a v2 rules lowering max-amount block threshold to 100.00
        given()
                .contentType(MediaType.APPLICATION_JSON)
                .auth().oauth2(tenantAAdminToken)
                .body("""
                        {
                          "version": 2,
                          "rules": [
                            {
                              "ruleId": "strict-limit",
                              "description": "Block over 100 USD for tenant-a",
                              "expressionType": "MAX_AMOUNT",
                              "threshold": "100.00",
                              "scoreDelta": 95,
                              "action": "BLOCK",
                              "enabled": true
                            }
                          ]
                        }
                        """)
                .when()
                .put("/v1/risk/rules")
                .then()
                .statusCode(200)
                .header("ETag", equalTo("\"v2\""))
                .body("version", equalTo(2));

        assertFalse(inMemory.publishedInvalidations().isEmpty());

        // 7. Tenant-a immediately enforces v2, while tenant-b stays isolated on v1
        ScorePaymentResponse tenantABlocked = score("tenant-a", "pay-v2", "cust-a", "150.00", "US", "vk-a2");
        assertEquals(RiskDecision.RISK_DECISION_BLOCK, tenantABlocked.getDecision());
        assertEquals("v2", tenantABlocked.getRuleSetVersion());

        ScorePaymentResponse tenantBAllowed = score("tenant-b", "pay-b1", "cust-b", "150.00", "US", "vk-b1");
        assertEquals(RiskDecision.RISK_DECISION_ALLOW, tenantBAllowed.getDecision());
        assertEquals("v1", tenantBAllowed.getRuleSetVersion());

        // 8. Duplicate ruleId rejected with RFC 9457 ProblemDetail
        given()
                .contentType(MediaType.APPLICATION_JSON)
                .auth().oauth2(tenantAAdminToken)
                .body("""
                        {
                          "version": 3,
                          "rules": [
                            { "ruleId": "dup", "expressionType": "MAX_AMOUNT", "threshold": "10.00", "scoreDelta": 10, "action": "REVIEW", "enabled": true },
                            { "ruleId": "dup", "expressionType": "MAX_AMOUNT", "threshold": "20.00", "scoreDelta": 20, "action": "BLOCK", "enabled": true }
                          ]
                        }
                        """)
                .when()
                .put("/v1/risk/rules")
                .then()
                .statusCode(400)
                .body("errorCode", equalTo("INVALID_RISK_RULES"));
    }

    private ScorePaymentResponse score(
            String tenantId,
            String paymentId,
            String customerId,
            String amount,
            String countryCode,
            String velocityKey) {
        return riskClient.scorePayment(ScorePaymentRequest.newBuilder()
                        .setTenantId(tenantId)
                        .setPaymentId(paymentId)
                        .setCustomerId(customerId)
                        .setAmount(DecimalMoney.newBuilder().setAmount(amount).setCurrency("USD").build())
                        .setCountryCode(countryCode)
                        .setVelocityKey(velocityKey)
                        .setCorrelationId("corr-" + paymentId)
                        .build())
                .await().atMost(Duration.ofSeconds(5));
    }
}
