package com.coreflows.campaign.infra.onboarding;

import com.coreflows.campaign.core.application.port.out.OnboardingPorts.BusinessReviewPort;
import com.coreflows.campaign.core.application.port.out.OnboardingPorts.KocEligibilityPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.time.Duration;
import java.util.UUID;

/**
 * Gọi API nội bộ của business-service / koc-service (header X-Internal-Secret = internal secret chung).
 *
 * <p>Base URL để TRỐNG = bỏ qua kiểm tra (ALLOW_ALL, log cảnh báo lúc khởi động) — dùng khi service đó
 * chưa deploy. Đã cấu hình thì fail-closed: lỗi mạng / 5xx → từ chối (không tạo campaign / không mời).</p>
 */
@Configuration
public class OnboardingAdapters {

    private static final Logger log = LoggerFactory.getLogger(OnboardingAdapters.class);

    @Bean
    BusinessReviewPort businessReviewPort(@Value("${campaign.business.base-url:}") String baseUrl,
                                          @Value("${campaign.business.internal-secret:}") String secret) {
        if (baseUrl.isBlank()) {
            log.warn("campaign.business.base-url trống — BỎ QUA kiểm tra hồ sơ doanh nghiệp đã duyệt (FC5)");
            return BusinessReviewPort.ALLOW_ALL;
        }
        RestClient client = client(baseUrl, secret, "BUSINESS_INTERNAL_SECRET");
        return businessId -> {
            ReviewStatus body = get(client, "/api/v1/internal/businesses/{id}/review-status", businessId,
                    ReviewStatus.class, "business-service");
            return body != null && "APPROVED".equalsIgnoreCase(body.reviewStatus());
        };
    }

    @Bean
    KocEligibilityPort kocEligibilityPort(@Value("${campaign.koc.base-url:}") String baseUrl,
                                          @Value("${campaign.koc.internal-secret:}") String secret) {
        if (baseUrl.isBlank()) {
            log.warn("campaign.koc.base-url trống — BỎ QUA kiểm tra KOC đủ điều kiện nhận lời mời (BR-0.1)");
            return KocEligibilityPort.ALLOW_ALL;
        }
        RestClient client = client(baseUrl, secret, "KOC_INTERNAL_SECRET");
        return kocId -> {
            Eligibility body = get(client, "/api/v1/internal/koc-profiles/{id}/eligibility", kocId,
                    Eligibility.class, "koc-service");
            return body != null && body.eligibleForInvitation();
        };
    }

    record ReviewStatus(UUID businessId, String reviewStatus) {
    }

    record Eligibility(UUID kocId, boolean eligibleForInvitation) {
    }

    private static RestClient client(String baseUrl, String secret, String secretEnv) {
        if (secret == null || secret.length() < 16) {
            throw new IllegalStateException(secretEnv + " bắt buộc (>= 16 ký tự) khi đã cấu hình base-url");
        }
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(5));
        return RestClient.builder().baseUrl(baseUrl).requestFactory(factory)
                .defaultHeader("X-Internal-Secret", secret).build();
    }

    /** 404 = không có hồ sơ → null (coi như chưa đạt). Lỗi khác → ném (fail-closed). */
    private static <T> T get(RestClient client, String uri, UUID id, Class<T> type, String service) {
        try {
            return client.get().uri(uri, id).retrieve().body(type);
        } catch (RestClientResponseException e) {
            HttpStatusCode code = e.getStatusCode();
            if (code.value() == 404) {
                return null;
            }
            throw new IllegalStateException(service + " trả " + code.value() + " khi kiểm tra " + id, e);
        } catch (RestClientException e) {
            throw new IllegalStateException(service + " không khả dụng khi kiểm tra " + id, e);
        }
    }
}
