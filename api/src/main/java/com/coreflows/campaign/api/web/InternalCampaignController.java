package com.coreflows.campaign.api.web;

import com.coreflows.campaign.core.application.port.in.CampaignStatusQuery;
import com.coreflows.campaign.core.domain.exception.OperationNotPermittedException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;

/**
 * Đọc trạng thái campaign cho service nội bộ (X-Internal-Secret, không JWT).
 *
 * <p>content-service dùng cho job đăng YouTube chạy nền: campaign CANCELLED/COMPLETED thì huỷ job chưa tải lên.
 * Secret rỗng → từ chối mọi request (403). 404 khi campaign không tồn tại.</p>
 */
@RestController
@RequestMapping("/api/v1/internal/campaigns")
public class InternalCampaignController {

    private final byte[] internalSecret;
    private final CampaignStatusQuery statuses;

    public InternalCampaignController(
            @Value("${campaign.notification.internal-secret}") String internalSecret,
            CampaignStatusQuery statuses) {
        this.internalSecret = internalSecret == null ? new byte[0] : internalSecret.getBytes(StandardCharsets.UTF_8);
        this.statuses = statuses;
    }

    @GetMapping("/{id}/status")
    public CampaignStatusResponse status(
            @RequestHeader(value = "X-Internal-Secret", required = false) String secret,
            @PathVariable UUID id) {
        if (internalSecret.length == 0 || secret == null
                || !MessageDigest.isEqual(internalSecret, secret.getBytes(StandardCharsets.UTF_8))) {
            throw new OperationNotPermittedException("Invalid internal secret");
        }
        return new CampaignStatusResponse(id, statuses.statusOf(id).name());
    }

    /** status = tên enum CampaignStatus (DRAFT, READY_TO_RECRUIT, ACTIVE, COMPLETED, CANCELLED). */
    public record CampaignStatusResponse(UUID id, String status) {
    }
}
