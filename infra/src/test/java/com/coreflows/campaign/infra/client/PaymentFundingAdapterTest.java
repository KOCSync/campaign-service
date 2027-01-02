package com.coreflows.campaign.infra.client;

import com.coreflows.campaign.core.application.port.out.CampaignFundingPort.FundingUnavailableException;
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

class PaymentFundingAdapterTest {

    private final UUID campaign = UUID.randomUUID();
    private final AtomicReference<String> body = new AtomicReference<>();
    private final AtomicInteger status = new AtomicInteger(200);
    private final AtomicReference<String> secretSeen = new AtomicReference<>();
    private HttpServer server;
    private String base;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/payment/api/v1/internal/campaigns/" + campaign + "/funding", exchange -> {
            try (exchange) {
                secretSeen.set(exchange.getRequestHeaders().getFirst("X-Internal-Secret"));
                byte[] bytes = body.get().getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status.get(), bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort() + "/payment/";
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void readsPaidAmountAndSendsInternalSecret() {
        body.set("{\"campaignId\":\"" + campaign + "\",\"paidAmount\":300000000,\"pendingAmount\":0}");
        assertThat(new PaymentFundingAdapter(base, "test-secret").fundedAmount(campaign)).isEqualTo(300_000_000L);
        assertThat(secretSeen.get()).isEqualTo("test-secret");
    }

    @Test
    void zeroWhenNotFunded() {
        body.set("{\"paidAmount\":0,\"pendingAmount\":0}");
        assertThat(new PaymentFundingAdapter(base, "test-secret").fundedAmount(campaign)).isZero();
    }

    @Test
    void openPendingInvoiceCountsAsFunded() {
        body.set("{\"paidAmount\":0,\"pendingAmount\":300000000}");
        assertThat(new PaymentFundingAdapter(base, "test-secret").fundedAmount(campaign)).isEqualTo(300_000_000L);
        body.set("{\"paidAmount\":100,\"pendingAmount\":50}");
        assertThat(new PaymentFundingAdapter(base, "test-secret").fundedAmount(campaign)).isEqualTo(150L);
    }

    @Test
    void errorStatusIsUnavailable() {
        status.set(403);
        body.set("{\"code\":\"AUTH_001\"}");
        assertThatThrownBy(() -> new PaymentFundingAdapter(base, "wrong").fundedAmount(campaign))
                .isInstanceOf(FundingUnavailableException.class);
        status.set(500);
        assertThatThrownBy(() -> new PaymentFundingAdapter(base, "test-secret").fundedAmount(campaign))
                .isInstanceOf(FundingUnavailableException.class);
    }

    @Test
    void missingOrNegativeAmountIsUnavailable() {
        body.set("{}");
        assertThatThrownBy(() -> new PaymentFundingAdapter(base, "test-secret").fundedAmount(campaign))
                .isInstanceOf(FundingUnavailableException.class);
        body.set("{\"paidAmount\":-1,\"pendingAmount\":0}");
        assertThatThrownBy(() -> new PaymentFundingAdapter(base, "test-secret").fundedAmount(campaign))
                .isInstanceOf(FundingUnavailableException.class);
        body.set("{\"paidAmount\":0}"); // payment-service cũ chưa có pendingAmount
        assertThatThrownBy(() -> new PaymentFundingAdapter(base, "test-secret").fundedAmount(campaign))
                .isInstanceOf(FundingUnavailableException.class);
        body.set("{\"paidAmount\":0,\"pendingAmount\":-5}");
        assertThatThrownBy(() -> new PaymentFundingAdapter(base, "test-secret").fundedAmount(campaign))
                .isInstanceOf(FundingUnavailableException.class);
    }

    @Test
    void notConfiguredOrUnreachableIsUnavailable() {
        assertThatThrownBy(() -> new PaymentFundingAdapter("", "test-secret").fundedAmount(campaign))
                .isInstanceOf(FundingUnavailableException.class);
        assertThatThrownBy(() -> new PaymentFundingAdapter(base, " ").fundedAmount(campaign))
                .isInstanceOf(FundingUnavailableException.class);
        assertThatThrownBy(() -> new PaymentFundingAdapter(null, null).fundedAmount(campaign))
                .isInstanceOf(FundingUnavailableException.class);
        assertThatThrownBy(() -> new PaymentFundingAdapter("http://127.0.0.1:1", "test-secret").fundedAmount(campaign))
                .isInstanceOf(FundingUnavailableException.class);
    }
}
