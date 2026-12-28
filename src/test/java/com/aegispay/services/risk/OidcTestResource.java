package com.aegispay.services.risk;

import com.aegispay.sdk.testing.TestJwtIssuer;
import com.sun.net.httpserver.HttpServer;
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

public class OidcTestResource implements QuarkusTestResourceLifecycleManager {
    public static final TestJwtIssuer JWT = new TestJwtIssuer();
    private HttpServer jwksServer;

    @Override
    public Map<String, String> start() {
        try {
            byte[] jwksBytes = JWT.jwksJson().getBytes(StandardCharsets.UTF_8);
            jwksServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            jwksServer.createContext("/certs", exchange -> {
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, jwksBytes.length);
                try (OutputStream responseBody = exchange.getResponseBody()) {
                    responseBody.write(jwksBytes);
                }
            });
            jwksServer.start();
            int port = jwksServer.getAddress().getPort();
            return Map.of(
                    "quarkus.oidc.auth-server-url", "http://127.0.0.1:" + port,
                    "quarkus.oidc.discovery-enabled", "false",
                    "quarkus.oidc.jwks-path", "/certs");
        } catch (IOException ioException) {
            throw new IllegalStateException("Failed to start local test JWKS server", ioException);
        }
    }

    @Override
    public void stop() {
        if (jwksServer != null) {
            jwksServer.stop(0);
        }
    }

    public static String token(String tenantId, String... roles) {
        return JWT.mint("svc-" + tenantId, tenantId, List.of(roles));
    }
}
