package com.coreflows.campaign.infra.client;

import com.coreflows.campaign.core.application.port.out.ApprovedDraftLookupPort;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.time.Instant;

@Component
public class ApprovedDraftHttpAdapter implements ApprovedDraftLookupPort {
    private final RestClient client;
    private final String baseUrl;

    public ApprovedDraftHttpAdapter(@Value("${campaign.content.base-url:}") String baseUrl) {
        this.baseUrl = baseUrl == null ? "" : baseUrl.replaceAll("/+$", "");
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(3000);
        factory.setReadTimeout(5000);
        this.client = RestClient.builder().requestFactory(factory).build();
    }

    @Override
    public boolean latestDraftApproved(UUID taskId, UUID campaignId, UUID kocId, String callerToken) {
        return "APPROVED".equalsIgnoreCase(String.valueOf(latest(taskId, campaignId, kocId, callerToken).get("status")));
    }

    @Override
    public Optional<RevisionDraft> latestRevision(UUID taskId, UUID campaignId, UUID kocId, String callerToken) {
        var draft = latest(taskId, campaignId, kocId, callerToken);
        if (!"REVISION_REQUESTED".equalsIgnoreCase(String.valueOf(draft.get("status")))) return Optional.empty();
        return Optional.of(new RevisionDraft(UUID.fromString(String.valueOf(draft.get("id"))),
                Instant.parse(String.valueOf(draft.get("submittedAt")))));
    }

    private Map<?, ?> latest(UUID taskId, UUID campaignId, UUID kocId, String callerToken) {
        if (baseUrl.isBlank()) throw new IllegalStateException("Chưa cấu hình kết nối content-service");
        final List<?> rows;
        try {
            rows = client.get().uri(baseUrl + "/api/v1/tasks/{id}/drafts", taskId)
                    .headers(headers -> headers.setBearerAuth(callerToken)).retrieve().body(List.class);
        } catch (RestClientException e) {
            throw new IllegalStateException("Không thể xác minh bản nháp từ content-service");
        }
        if (rows == null) throw new IllegalStateException("Không nhận được dữ liệu bản nháp");
        int latestVersion = -1;
        Map<?, ?> latest = Map.of();
        for (Object row : rows) {
            if (!(row instanceof Map<?, ?> draft)) throw new IllegalStateException("Dữ liệu bản nháp không hợp lệ");
            if (taskId.toString().equals(String.valueOf(draft.get("taskId")))
                    && campaignId.toString().equals(String.valueOf(draft.get("campaignId")))
                    && kocId.toString().equals(String.valueOf(draft.get("kocId")))) {
                if (!(draft.get("version") instanceof Number version) || version.intValue() < 1) {
                    throw new IllegalStateException("Phiên bản bản nháp không hợp lệ");
                }
                if (version.intValue() > latestVersion) {
                    latestVersion = version.intValue();
                    latest = draft;
                } else if (version.intValue() == latestVersion) {
                    throw new IllegalStateException("Phiên bản bản nháp không duy nhất");
                }
            }
        }
        return latest;
    }
}
