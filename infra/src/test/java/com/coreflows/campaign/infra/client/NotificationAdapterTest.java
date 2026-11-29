package com.coreflows.campaign.infra.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class NotificationAdapterTest {
    @Test
    void sendsRecipientEmailAndWorkspaceToNotificationService() throws Exception {
        var payload = new AtomicReference<JsonNode>();
        var header = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/internal/notifications/send", exchange -> {
            try (exchange) {
                header.set(exchange.getRequestHeaders().getFirst("X-Internal-Secret"));
                payload.set(new ObjectMapper().readTree(exchange.getRequestBody().readAllBytes()));
                byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        try {
            var recipient = UUID.randomUUID();
            var workspace = UUID.randomUUID();
            var adapter = new NotificationAdapter("http://127.0.0.1:" + server.getAddress().getPort(), "fixture-secret");
            adapter.notify(recipient, "Nhắc nhở", "Nhiệm vụ quá hạn", "SYSTEM",
                    "fixture@example.invalid", Map.of("workspaceId", workspace.toString()));

            assertThat(header.get()).isEqualTo("fixture-secret");
            assertThat(payload.get()).isNotNull();
            assertThat(payload.get().path("userId").asText()).isEqualTo(recipient.toString());
            assertThat(payload.get().path("email").asText()).isEqualTo("fixture@example.invalid");
            assertThat(payload.get().path("data").path("workspaceId").asText()).isEqualTo(workspace.toString());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void disabledAdapter_doesNotCallNotificationService() {
        var adapter = new NotificationAdapter("", "");
        // Should not throw
        adapter.notify(UUID.randomUUID(), "title", "body", "SYSTEM");
    }

    @Test
    void logsExceptionOnHttpError() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/internal/notifications/send", exchange -> {
            try (exchange) {
                byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(403, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        try {
            var adapter = new NotificationAdapter("http://127.0.0.1:" + server.getAddress().getPort(), "fixture-secret");
            adapter.notify(UUID.randomUUID(), "title", "body", "SYSTEM");
            // No exception — logging is internal
        } finally {
            server.stop(0);
        }
    }
}
