package com.coreflows.campaign.infra.client;

import com.coreflows.campaign.core.application.port.out.IdentityInternalPort;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.UUID;

@Component
public class IdentityInternalAdapter implements IdentityInternalPort {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(IdentityInternalAdapter.class);
    private final RestClient client;

    public IdentityInternalAdapter(
            @Value("${campaign.identity.base-url}") String baseUrl,
            @Value("${campaign.identity.internal-secret}") String internalSecret) {
        boolean configured = internalSecret != null && !internalSecret.isBlank()
                && baseUrl != null && !baseUrl.isBlank();
        this.client = configured
                ? RestClient.builder().baseUrl(baseUrl)
                        .defaultHeader("X-Internal-Secret", internalSecret)
                        .build()
                : null;
        if (!configured) {
            log.warn("Notification recipient lookup is disabled: identity URL or internal secret is missing");
        }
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
            log.warn("Unable to resolve business notification recipient: {}", e.getClass().getSimpleName());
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
            log.warn("Unable to resolve KOC notification recipient: {}", e.getClass().getSimpleName());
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
            log.warn("Unable to resolve KOC notification recipient and email: {}", e.getClass().getSimpleName());
            return new UserIdAndEmail(null, null);
        }
    }
}
