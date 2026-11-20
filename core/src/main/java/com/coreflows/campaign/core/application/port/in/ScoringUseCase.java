package com.coreflows.campaign.core.application.port.in;

import com.coreflows.campaign.core.domain.model.KocScore;
import com.coreflows.campaign.core.domain.model.ScoringSettings;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Chấm điểm mức độ phù hợp của KOC cho campaign. Business chủ campaign cấu hình + yêu cầu chấm;
 * Admin/Moderator chỉ xem. Điểm do hệ thống AI tính, lưu lại để giao diện đọc không phải chờ AI.
 */
public interface ScoringUseCase {

    int MAX_KOCS_PER_REQUEST = 500;

    /** Chưa cấu hình → trả cấu hình mặc định (chưa lưu). */
    ScoringSettings getSettings(Actor actor, UUID campaignId);

    ScoringSettings updateSettings(Actor actor, UUID campaignId, SettingsCommand command);

    /**
     * Gọi AI chấm các KOC rồi lưu. {@code kocIds} trống = mọi KOC đã được mời vào campaign.
     * AI lỗi / chưa cấu hình → không ném lỗi, trả điểm đã lưu lần trước kèm trạng thái tương ứng.
     */
    ScoreBoard computeScores(Actor actor, UUID campaignId, List<UUID> kocIds);

    ScoreBoard getScores(Actor actor, UUID campaignId);

    record SettingsCommand(List<String> niches, Map<String, BigDecimal> weights, boolean missingAsZero) {
    }

    enum ScoreStatus {
        /** Vừa chấm xong / đang có điểm. */
        OK,
        /** Chưa chấm lần nào. */
        NOT_COMPUTED,
        /** Gọi AI lỗi lần này; scores là kết quả lần trước. */
        AI_UNAVAILABLE,
        /** Chưa cấu hình AI_SCORING_URL. */
        AI_NOT_CONFIGURED
    }

    record ScoreBoard(UUID campaignId, ScoreStatus status, Instant computedAt, List<KocScore> scores) {
    }
}
