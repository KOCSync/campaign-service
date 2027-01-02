package com.coreflows.campaign.infra.client;

import com.coreflows.campaign.core.application.port.out.CampaignFundingPort;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.UUID;

/**
 * payment-service {@code GET /api/v1/internal/campaigns/{id}/funding} (X-Internal-Secret = PAYMENT_INTERNAL_SECRET).
 * Chưa cấu hình / lỗi mạng / trả sai → {@link FundingUnavailableException}: CampaignService chặn giảm ngân sách.
 */
@Component
public class PaymentFundingAdapter implements CampaignFundingPort {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(PaymentFundingAdapter.class);
    private final RestClient client;

    public PaymentFundingAdapter(@Value("${campaign.payment.base-url:}") String baseUrl,
                                 @Value("${campaign.payment.internal-secret:}") String internalSecret) {
        boolean configured = baseUrl != null && !baseUrl.isBlank() && internalSecret != null
                && !internalSecret.isBlank();
        if (configured) {
            var factory = new SimpleClientHttpRequestFactory();
            factory.setConnectTimeout(3000);
            factory.setReadTimeout(5000);
            this.client = RestClient.builder().requestFactory(factory).baseUrl(baseUrl.replaceAll("/+$", ""))
                    .defaultHeader("X-Internal-Secret", internalSecret).build();
        } else {
            this.client = null;
            log.warn("Campaign funding lookup is disabled: payment URL or internal secret is missing"
                    + " — budget decreases are blocked");
        }
    }

    private static class FundingResponse {
        @SuppressWarnings("unused")
        public Long paidAmount;
        @SuppressWarnings("unused")
        public Long pendingAmount;
    }

    @Override
    public long fundedAmount(UUID campaignId) {
        if (client == null) {
            throw new FundingUnavailableException("payment-service is not configured");
        }
        FundingResponse body;
        try {
            body = client.get().uri("/api/v1/internal/campaigns/{id}/funding", campaignId)
                    .retrieve().body(FundingResponse.class);
        } catch (RuntimeException e) {
            throw new FundingUnavailableException("payment-service funding lookup failed", e);
        }
        if (body == null || body.paidAmount == null || body.paidAmount < 0 || body.pendingAmount == null
                || body.pendingAmount < 0) {
            throw new FundingUnavailableException("payment-service returned an invalid funding response");
        }
        // Link nạp đang mở tính như đã nạp: Business trả link cũ sau khi giảm ngân sách → nạp thừa, tiền kẹt.
        return body.paidAmount + body.pendingAmount;
    }
}
