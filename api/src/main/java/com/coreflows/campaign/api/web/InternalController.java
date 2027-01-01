package com.coreflows.campaign.api.web;

import com.coreflows.campaign.api.web.dto.Dtos.KpiResultRequest;
import com.coreflows.campaign.core.application.port.in.CollaborationUseCase;
import com.coreflows.campaign.core.domain.exception.OperationNotPermittedException;
import org.springframework.beans.factory.annotation.Value;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/internal")
public class InternalController {

    private static final java.util.logging.Logger log = java.util.logging.Logger.getLogger(InternalController.class.getName());

    private final byte[] internalSecret;
    private final CollaborationUseCase collaboration;

    public InternalController(
            @Value("${campaign.notification.internal-secret}") String internalSecret,
            CollaborationUseCase collaboration) {
        if (internalSecret == null || internalSecret.isEmpty()) {
            log.warning("InternalController: inbound secret is empty — backfill endpoint will reject all requests");
            this.internalSecret = new byte[0];
        } else {
            this.internalSecret = internalSecret.getBytes(StandardCharsets.UTF_8);
        }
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

    /**
     * content-service báo số liệu KPI của task tại mốc đăng + 7 ngày. 204 khi đã ghi hoặc task không có KPI;
     * 404 task không tồn tại; 409 khi workspace đã chốt điểm (bên gọi coi như xong, không thử lại).
     */
    @PutMapping("/tasks/{taskId}/kpi-result")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void recordKpiResult(
            @RequestHeader(value = "X-Internal-Secret", required = false) String secret,
            @PathVariable UUID taskId, @Valid @RequestBody KpiResultRequest request) {
        if (!isValidSecret(secret)) {
            throw new OperationNotPermittedException("Invalid internal secret");
        }
        collaboration.recordKpiResult(taskId, request.views(), request.likes(), request.measuredAt());
    }

    private boolean isValidSecret(String secret) {
        if (secret == null) return false;
        return MessageDigest.isEqual(internalSecret, secret.getBytes(StandardCharsets.UTF_8));
    }
}