package com.coreflows.campaign.api.web;

import com.coreflows.campaign.api.security.JwtClaims;
import com.coreflows.campaign.core.application.port.in.StatsUseCase;
import com.coreflows.campaign.core.application.port.in.StatsUseCase.BusinessStats;
import com.coreflows.campaign.core.application.port.in.StatsUseCase.KocStats;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Số liệu chỉ đọc cho dashboard. analytics-service gọi kèm JWT của người xem (không có secret riêng),
 * nên mỗi người chỉ thấy số của chính mình.
 */
@RestController
@RequestMapping("/api/v1/stats")
public class StatsController {

    private final StatsUseCase stats;

    public StatsController(StatsUseCase stats) {
        this.stats = stats;
    }

    /** Campaign (mọi trạng thái) + task của business — task dùng để tra thực chi bên payment-service. */
    @GetMapping("/business/me")
    @PreAuthorize("hasRole('BUSINESS')")
    public BusinessStats business(@AuthenticationPrincipal Jwt jwt) {
        return stats.business(JwtClaims.toActor(jwt));
    }

    /** Campaign KOC đã join + điểm mới nhất ở từng campaign đó. */
    @GetMapping("/koc/me")
    @PreAuthorize("hasRole('KOC')")
    public KocStats koc(@AuthenticationPrincipal Jwt jwt) {
        return stats.koc(JwtClaims.toActor(jwt));
    }
}
