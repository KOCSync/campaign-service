package com.coreflows.campaign.infra.client;

import com.coreflows.campaign.core.application.port.out.TaskDraftLookupPort;
import com.coreflows.campaign.core.domain.exception.DependencyUnavailableException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.UUID;

/**
 * content-service {@code GET /api/v1/internal/tasks/{taskId}/drafts/exists} (X-Internal-Secret = CONTENT_INTERNAL_SECRET).
 * Chưa cấu hình / lỗi mạng / phản hồi sai → 503: không xoá liều task có thể đã có bản nháp.
 */
@Component
public class TaskDraftHttpAdapter implements TaskDraftLookupPort {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(TaskDraftHttpAdapter.class);
    static final String UNAVAILABLE = "Chưa kiểm tra được bản nháp của nhiệm vụ, thử lại sau";
    private final RestClient client;

    public TaskDraftHttpAdapter(@Value("${campaign.content.base-url:}") String baseUrl,
                                @Value("${campaign.content.internal-secret:}") String internalSecret) {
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
            log.warn("Task draft lookup is disabled: content URL or internal secret is missing"
                    + " — deleting overdue not-started tasks is blocked");
        }
    }

    private static class ExistsResponse {
        @SuppressWarnings("unused")
        public Boolean exists;
    }

    @Override
    public boolean hasDrafts(UUID taskId) {
        if (client == null) {
            throw new DependencyUnavailableException(UNAVAILABLE);
        }
        ExistsResponse body;
        try {
            body = client.get().uri("/api/v1/internal/tasks/{id}/drafts/exists", taskId)
                    .retrieve().body(ExistsResponse.class);
        } catch (RuntimeException e) {
            log.warn("content-service draft lookup failed for task {}: {}", taskId, e.getClass().getSimpleName());
            throw new DependencyUnavailableException(UNAVAILABLE);
        }
        if (body == null || body.exists == null) {
            throw new DependencyUnavailableException(UNAVAILABLE);
        }
        return body.exists;
    }
}
