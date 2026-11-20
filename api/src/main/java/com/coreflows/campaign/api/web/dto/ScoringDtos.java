package com.coreflows.campaign.api.web.dto;

import com.coreflows.campaign.core.application.port.in.ScoringUseCase.ScoreBoard;
import com.coreflows.campaign.core.application.port.in.ScoringUseCase.ScoreStatus;
import com.coreflows.campaign.core.application.port.in.ScoringUseCase.SettingsCommand;
import com.coreflows.campaign.core.domain.model.KocScore;
import com.coreflows.campaign.core.domain.model.ScoringSettings;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class ScoringDtos {

    private ScoringDtos() {
    }

    /** weights: chỉ số → 0..100 (0 = không tính). niches: tối đa 2, trong danh mục cố định. */
    public record ScoringSettingsRequest(@Size(max = 2) List<String> niches,
                                         @NotEmpty Map<String, BigDecimal> weights,
                                         boolean missingAsZero) {
        public SettingsCommand toCommand() {
            return new SettingsCommand(niches, weights, missingAsZero);
        }
    }

    public record ScoringSettingsResponse(UUID campaignId, List<String> niches, Map<String, BigDecimal> weights,
                                          boolean missingAsZero, boolean configured,
                                          List<String> availableNiches, List<String> availableMetrics) {
        public static ScoringSettingsResponse from(ScoringSettings s) {
            return new ScoringSettingsResponse(s.campaignId(), s.niches(), s.weights(), s.missingAsZero(),
                    s.audit() != null, ScoringSettings.NICHES, ScoringSettings.METRICS.stream().sorted().toList());
        }
    }

    /** kocIds trống / không gửi = mọi KOC đã được mời vào campaign. */
    public record ComputeScoresRequest(@Size(max = 500) List<UUID> kocIds) {
    }

    public record KocScoreResponse(UUID kocId, BigDecimal score, Map<String, BigDecimal> contributions,
                                   BigDecimal contentFit, BigDecimal fraudRisk, List<String> flags,
                                   Instant computedAt) {
        static KocScoreResponse from(KocScore s) {
            return new KocScoreResponse(s.kocId(), s.score(), s.contributions(), s.contentFit(), s.fraudRisk(),
                    s.flags(), s.computedAt());
        }
    }

    public record ScoreBoardResponse(UUID campaignId, ScoreStatus status, Instant computedAt,
                                     List<KocScoreResponse> scores) {
        public static ScoreBoardResponse from(ScoreBoard b) {
            return new ScoreBoardResponse(b.campaignId(), b.status(), b.computedAt(),
                    b.scores().stream().map(KocScoreResponse::from).toList());
        }
    }
}
