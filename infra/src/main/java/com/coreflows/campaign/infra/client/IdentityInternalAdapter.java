package com.coreflows.campaign.infra.client;

import com.coreflows.campaign.core.application.port.out.IdentityInternalPort;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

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

    private static class UserIdAndEmailResponse {
        @SuppressWarnings("unused")
        public UUID id;
        @SuppressWarnings("unused")
        public String email;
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

    @Override
    public UserIdAndEmail userIdAndEmailByKocProfile(UUID kocProfileId) {
        if (client == null) return new UserIdAndEmail(null, null);
        try {
            var resp = client.get()
                    .uri("/api/v1/internal/users/by-koc-profile/{profileId}", kocProfileId)
                    .retrieve()
                    .body(UserIdAndEmailResponse.class);
            if (resp == null) return new UserIdAndEmail(null, null);
            return new UserIdAndEmail(resp.id, resp.email);
        } catch (Exception e) {
            return new UserIdAndEmail(null, null);
        }
    }
}