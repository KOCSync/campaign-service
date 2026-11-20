package com.coreflows.campaign.infra.ai;

import com.coreflows.campaign.core.application.port.out.ScoringPorts.AiScoringPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.time.Duration;
import java.util.List;

/**
 * Gọi hệ thống AI chấm điểm KOC: {@code POST {AI_SCORING_URL}/api/v1/score}, header {@code X-Api-Key}.
 * <p>
 * Base URL TRỐNG = tắt (API chấm điểm trả AI_NOT_CONFIGURED, campaign vẫn chạy bình thường).
 * Đã cấu hình thì bắt buộc https và api-key ≥ 32 ký tự (gọi qua internet sang VPS AI).
 */
@Configuration
public class AiScoringAdapters {

    private static final Logger log = LoggerFactory.getLogger(AiScoringAdapters.class);
    static final String API_KEY_HEADER = "X-Api-Key";

    @Bean
    AiScoringPort aiScoringPort(RestClient.Builder builder,
                                @Value("${campaign.ai.base-url:}") String baseUrl,
                                @Value("${campaign.ai.api-key:}") String apiKey,
                                @Value("${campaign.ai.connect-timeout:3s}") Duration connectTimeout,
                                @Value("${campaign.ai.read-timeout:10s}") Duration readTimeout) {
        if (baseUrl == null || baseUrl.isBlank()) {
            log.warn("campaign.ai.base-url (AI_SCORING_URL) trống — TẮT chấm điểm KOC bằng AI");
            return AiScoringPort.NOT_CONFIGURED;
        }
        if (!baseUrl.startsWith("https://") && !baseUrl.startsWith("http://localhost")) {
            throw new IllegalStateException("AI_SCORING_URL phải là https:// (gọi qua internet)");
        }
        if (apiKey == null || apiKey.length() < 32) {
            throw new IllegalStateException("AI_SCORING_API_KEY bắt buộc (>= 32 ký tự) khi đã cấu hình AI_SCORING_URL");
        }
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connectTimeout);
        factory.setReadTimeout(readTimeout);
        RestClient client = builder.clone().baseUrl(baseUrl).requestFactory(factory)
                .defaultHeader(API_KEY_HEADER, apiKey).build();
        return new HttpAiScoringPort(client);
    }

    /** Body trả về: {@code {"scores":[{kocId, score, contributions, contentFit, fraudRisk, flags}]}}. */
    record ScoreResponse(List<AiScoringPort.AiKocScore> scores) {
    }

    static final class HttpAiScoringPort implements AiScoringPort {

        private final RestClient client;

        HttpAiScoringPort(RestClient client) {
            this.client = client;
        }

        @Override
        public boolean isConfigured() {
            return true;
        }

        @Override
        public List<AiKocScore> score(ScoreRequest request) {
            try {
                ScoreResponse body = client.post().uri("/api/v1/score")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(request)
                        .retrieve()
                        .body(ScoreResponse.class);
                return body == null || body.scores() == null ? List.of() : body.scores();
            } catch (RestClientResponseException e) {
                log.warn("AI scoring trả {} cho campaign {}", e.getStatusCode().value(), request.campaignId());
                throw new AiScoringUnavailableException("AI scoring trả " + e.getStatusCode().value(), e);
            } catch (RestClientException e) {
                log.warn("AI scoring không khả dụng cho campaign {}: {}", request.campaignId(), e.getMessage());
                throw new AiScoringUnavailableException("AI scoring không khả dụng", e);
            }
        }
    }
}
