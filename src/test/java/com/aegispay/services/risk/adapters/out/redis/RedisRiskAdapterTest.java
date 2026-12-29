package com.aegispay.services.risk.adapters.out.redis;

import static org.junit.jupiter.api.Assertions.assertThrows;
import com.aegispay.sdk.core.TenantId;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class RedisRiskAdapterTest {

    @Test
    void disabledRedisDoesNotSilentlyBypassVelocityChecks() {
        RedisRiskAdapter adapter = new RedisRiskAdapter(
                null, new ObjectMapper(), false);

        assertThrows(
                IllegalStateException.class,
                () -> adapter.recordAttempt(
                        new TenantId("merchant-a"), "customer-a", Duration.ofMinutes(1), 5));
    }
}
