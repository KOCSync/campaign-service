package com.coreflows.campaign.api.web;

import com.coreflows.campaign.core.application.port.in.CollaborationUseCase;
import com.coreflows.campaign.core.domain.exception.OperationNotPermittedException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

@RestController
@RequestMapping("/api/v1/internal")
public class InternalController {

    private final byte[] internalSecret;
    private final CollaborationUseCase collaboration;

    public InternalController(
            @Value("${campaign.notification.internal-secret}") String internalSecret,
            CollaborationUseCase collaboration) {
        if (internalSecret == null || internalSecret.isEmpty()) {
            throw new IllegalStateException(
                    "campaign.notification.internal-secret is required for internal endpoints");
        }
        this.internalSecret = internalSecret.getBytes(StandardCharsets.UTF_8);
        this.collaboration = collaboration;
    }

    @PostMapping("/notifications/backfill")
    public int backfillNotifications(
            @RequestHeader(value = "X-Internal-Secret", required = false) String secret) {
        if (!isValidSecret(secret)) {
            throw new OperationNotPermittedException("Invalid internal secret");
        }
        return collaboration.backfillNotifications();
    }

    private boolean isValidSecret(String secret) {
        if (secret == null) return false;
        return MessageDigest.isEqual(internalSecret, secret.getBytes(StandardCharsets.UTF_8));
    }
}