package com.coreflows.campaign.infra.client;

import com.coreflows.campaign.core.application.port.out.IdentityInternalPort;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.Map;
import java.util.UUID;

@Component
public class IdentityInternalAdapter implements IdentityInternalPort {

    private final RestClient client;

    public IdentityInternalAdapter(
            @Value("${campaign.identity.base-url}") String baseUrl,
            @Value("${campaign.identity.internal-secret}") String internalSecret) {
        boolean hasSecret = internalSecret != null && !internalSecret.isEmpty();
        this.client = hasSecret
                ? RestClient.builder().baseUrl(baseUrl)
                        .defaultHeader("X-Internal-Secret", internalSecret)
                        .build()
                : null;
    }

    private static class UserIdResponse {
        @SuppressWarnings("unused")
        public UUID id;
    }

    @Override
    public UUID userIdByBusinessProfile(UUID businessProfileId) {
        if (client == null) return null;
        try {
            return client.get()
                    .uri("/api/v1/internal/users/by-business-profile/{profileId}", businessProfileId)
                    .retrieve()
                    .body(UserIdResponse.class)
                    .id;
        } catch (Exception e) {
            return null;
        }
    }

    @Override
    public UUID userIdByKocProfile(UUID kocProfileId) {
        if (client == null) return null;
        try {
            return client.get()
                    .uri("/api/v1/internal/users/by-koc-profile/{profileId}", kocProfileId)
                    .retrieve()
                    .body(UserIdResponse.class)
                    .id;
        } catch (Exception e) {
            return null;
        }
    }
}