package com.coreflows.campaign.infra.client;

import com.coreflows.campaign.core.domain.exception.DependencyUnavailableException;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TaskDraftHttpAdapterTest {

    private final UUID task = UUID.randomUUID();
    private final AtomicReference<String> body = new AtomicReference<>();
    private final AtomicInteger status = new AtomicInteger(200);
    private final AtomicReference<String> secretSeen = new AtomicReference<>();
    private HttpServer server;
    private String base;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/content/api/v1/internal/tasks/" + task + "/drafts/exists", exchange -> {
            try (exchange) {
                secretSeen.set(exchange.getRequestHeaders().getFirst("X-Internal-Secret"));
                byte[] bytes = body.get().getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status.get(), bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort() + "/content/";
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void readsExistsAndSendsInternalSecret() {
        body.set("{\"exists\":true}");
        assertThat(new TaskDraftHttpAdapter(base, "test-secret").hasDrafts(task)).isTrue();
        assertThat(secretSeen.get()).isEqualTo("test-secret");
        body.set("{\"exists\":false}");
        assertThat(new TaskDraftHttpAdapter(base, "test-secret").hasDrafts(task)).isFalse();
    }

    @Test
    void errorStatusIsUnavailable() {
        status.set(403);
        body.set("{}");
        assertThatThrownBy(() -> new TaskDraftHttpAdapter(base, "wrong").hasDrafts(task))
                .isInstanceOf(DependencyUnavailableException.class);
        status.set(500);
        assertThatThrownBy(() -> new TaskDraftHttpAdapter(base, "test-secret").hasDrafts(task))
                .isInstanceOf(DependencyUnavailableException.class);
    }

    @Test
    void missingOrInvalidFieldIsUnavailable() {
        body.set("{}");
        assertThatThrownBy(() -> new TaskDraftHttpAdapter(base, "test-secret").hasDrafts(task))
                .isInstanceOf(DependencyUnavailableException.class);
        body.set("{\"exists\":null}");
        assertThatThrownBy(() -> new TaskDraftHttpAdapter(base, "test-secret").hasDrafts(task))
                .isInstanceOf(DependencyUnavailableException.class);
        body.set("not json");
        assertThatThrownBy(() -> new TaskDraftHttpAdapter(base, "test-secret").hasDrafts(task))
                .isInstanceOf(DependencyUnavailableException.class);
    }

    @Test
    void notConfiguredIsUnavailable() {
        assertThatThrownBy(() -> new TaskDraftHttpAdapter("", "test-secret").hasDrafts(task))
                .isInstanceOf(DependencyUnavailableException.class);
        assertThatThrownBy(() -> new TaskDraftHttpAdapter(base, " ").hasDrafts(task))
                .isInstanceOf(DependencyUnavailableException.class);
    }

    @Test
    void unreachableIsUnavailable() {
        server.stop(0);
        assertThatThrownBy(() -> new TaskDraftHttpAdapter(base, "test-secret").hasDrafts(task))
                .isInstanceOf(DependencyUnavailableException.class);
    }
}
