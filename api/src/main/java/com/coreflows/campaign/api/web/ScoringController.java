package com.coreflows.campaign.api.web;

import com.coreflows.campaign.api.security.JwtClaims;
import com.coreflows.campaign.api.web.dto.ScoringDtos.ComputeScoresRequest;
import com.coreflows.campaign.api.web.dto.ScoringDtos.ScoreBoardResponse;
import com.coreflows.campaign.api.web.dto.ScoringDtos.ScoringSettingsRequest;
import com.coreflows.campaign.api.web.dto.ScoringDtos.ScoringSettingsResponse;
import com.coreflows.campaign.core.application.port.in.ScoringUseCase;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Chấm điểm mức độ phù hợp KOC cho campaign (hệ thống AI tính, campaign-service lưu).
 * Business chủ campaign cấu hình + yêu cầu chấm; Admin/Moderator xem.
 */
@RestController
@RequestMapping("/api/v1/campaigns/{campaignId}/scoring")
public class ScoringController {

    private final ScoringUseCase scoring;

    public ScoringController(ScoringUseCase scoring) {
        this.scoring = scoring;
    }

    @GetMapping("/settings")
    @PreAuthorize("hasAnyRole('BUSINESS', 'ADMIN', 'MODERATOR')")
    public ScoringSettingsResponse getSettings(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID campaignId) {
        return ScoringSettingsResponse.from(scoring.getSettings(JwtClaims.toActor(jwt), campaignId));
    }

    @PutMapping("/settings")
    @PreAuthorize("hasRole('BUSINESS')")
    public ScoringSettingsResponse updateSettings(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID campaignId,
                                                  @Valid @RequestBody ScoringSettingsRequest request) {
        return ScoringSettingsResponse.from(
                scoring.updateSettings(JwtClaims.toActor(jwt), campaignId, request.toCommand()));
    }

    /** Gọi AI chấm lại. AI lỗi → 200 với status AI_UNAVAILABLE và điểm lần trước. */
    @PostMapping("/koc-scores")
    @PreAuthorize("hasRole('BUSINESS')")
    public ScoreBoardResponse compute(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID campaignId,
                                      @Valid @RequestBody(required = false) ComputeScoresRequest request) {
        List<UUID> kocIds = request == null ? List.of() : request.kocIds();
        return ScoreBoardResponse.from(scoring.computeScores(JwtClaims.toActor(jwt), campaignId, kocIds));
    }

    @GetMapping("/koc-scores")
    @PreAuthorize("hasAnyRole('BUSINESS', 'ADMIN', 'MODERATOR')")
    public ScoreBoardResponse scores(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID campaignId) {
        return ScoreBoardResponse.from(scoring.getScores(JwtClaims.toActor(jwt), campaignId));
    }
}
