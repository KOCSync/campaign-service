package com.coreflows.campaign.infra.client;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import static org.assertj.core.api.Assertions.*;

class ApprovedDraftHttpAdapterTest {
    @Test
    void validatesLatestMatchingDraftAndForwardsCallerAuthorization() throws Exception {
        UUID task = UUID.randomUUID(), campaign = UUID.randomUUID(), koc = UUID.randomUUID();
        var body = new AtomicReference<String>();
        var authorization = new AtomicReference<String>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/tasks/" + task + "/drafts", exchange -> {
            try (exchange) {
                authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
                byte[] bytes = body.get().getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getAddress().getPort();
            var adapter = new ApprovedDraftHttpAdapter(base);
            String common = "\"taskId\":\"" + task + "\",\"campaignId\":\"" + campaign
                    + "\",\"kocId\":\"" + koc + "\",";
            body.set("[{" + common + "\"version\":1,\"status\":\"APPROVED\"},{" + common
                    + "\"version\":2,\"status\":\"SUBMITTED\"}]");
            assertThat(adapter.latestDraftApproved(task, campaign, koc, "test-jwt")).isFalse();
            body.set("[{" + common + "\"version\":2,\"status\":\"APPROVED\"}]");
            assertThat(adapter.latestDraftApproved(task, campaign, koc, "test-jwt")).isTrue();
            assertThat(adapter.latestDraftApproved(task, campaign, UUID.randomUUID(), "test-jwt")).isFalse();
            assertThat(authorization.get()).isEqualTo("Bearer test-jwt");
        } finally {
            server.stop(0);
        }
    }
}
