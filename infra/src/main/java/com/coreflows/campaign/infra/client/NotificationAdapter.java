package com.coreflows.campaign.infra.client;

import com.coreflows.campaign.core.application.port.out.NotificationPort;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@Component
public class NotificationAdapter implements NotificationPort {

    private final RestClient client;

    public NotificationAdapter(
            @Value("${campaign.notification.base-url}") String baseUrl,
            @Value("${campaign.notification.internal-secret}") String internalSecret) {
        boolean hasSecret = internalSecret != null && !internalSecret.isEmpty();
        this.client = hasSecret
                ? RestClient.builder().baseUrl(baseUrl)
                        .defaultHeader("X-Internal-Secret", internalSecret)
                        .build()
                : null;
    }

    @Override
    public void notify(UUID userId, String title, String body, String type) {
        notify(userId, title, body, type, null, null);
    }

    @Override
    public void notify(UUID userId, String title, String body, String type, String email, Map<String, String> data) {
        if (client == null) return;
        try {
            Map<String, Object> bodyMap = new HashMap<>();
            bodyMap.put("userId", userId);
            bodyMap.put("title", title);
            bodyMap.put("body", body);
            bodyMap.put("type", type == null ? "SYSTEM" : type);
            if (email != null && !email.isBlank()) {
                bodyMap.put("email", email);
            }
            if (data != null && !data.isEmpty()) {
                bodyMap.put("data", data);
            }
            client.post()
                    .uri("/api/v1/internal/notifications/send")
                    .body(bodyMap)
                    .retrieve()
                    .toBodilessEntity();
        } catch (Exception e) {
            // Chấp nhận mất notification — không ảnh hưởng luồng chính
        }
    }

    private static final Map<String, String> NO_DATA = Map.of();
}