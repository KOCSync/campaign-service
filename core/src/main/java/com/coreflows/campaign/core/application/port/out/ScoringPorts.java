package com.coreflows.campaign.core.application.port.out;

import com.coreflows.campaign.core.domain.model.KocScore;
import com.coreflows.campaign.core.domain.model.ScoringSettings;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Outbound port cho chấm điểm KOC: lưu cấu hình + kết quả, và gọi hệ thống AI. */
public final class ScoringPorts {

    private ScoringPorts() {
    }

    public interface ScoringRepositoryPort {

        Optional<ScoringSettings> findSettings(UUID campaignId);

        ScoringSettings saveSettings(ScoringSettings settings);

        /** Sắp theo score giảm dần, KOC không có điểm xếp cuối. */
        List<KocScore> findScores(UUID campaignId);

        /** Ghi đè điểm của các KOC trong danh sách, giữ nguyên KOC khác của campaign. */
        void upsertScores(UUID campaignId, List<KocScore> scores);
    }

    /**
     * Hệ thống AI chấm điểm KOC (VPS riêng, {@code POST /api/v1/score}, header X-Api-Key).
     * Lỗi mạng / timeout / 4xx / 5xx → {@link AiScoringUnavailableException}.
     */
    public interface AiScoringPort {

        boolean isConfigured();

        List<AiKocScore> score(ScoreRequest request);

        record ScoreRequest(UUID campaignId, List<String> niches, Map<String, BigDecimal> weights,
                            boolean missingAsZero, List<UUID> kocIds) {
        }

        record AiKocScore(UUID kocId, BigDecimal score, Map<String, BigDecimal> contributions,
                          BigDecimal contentFit, BigDecimal fraudRisk, List<String> flags) {
        }

        class AiScoringUnavailableException extends RuntimeException {
            public AiScoringUnavailableException(String message, Throwable cause) {
                super(message, cause);
            }
        }

        AiScoringPort NOT_CONFIGURED = new AiScoringPort() {
            @Override
            public boolean isConfigured() {
                return false;
            }

            @Override
            public List<AiKocScore> score(ScoreRequest request) {
                throw new AiScoringUnavailableException("AI scoring chưa cấu hình (AI_SCORING_URL)", null);
            }
        };
    }
}
