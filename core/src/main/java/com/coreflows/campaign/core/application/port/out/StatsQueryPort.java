package com.coreflows.campaign.core.application.port.out;

import com.coreflows.campaign.core.domain.model.CampaignStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Truy vấn chỉ đọc cho số liệu thống kê (analytics-service). */
public interface StatsQueryPort {

    record CampaignRow(UUID id, String name, CampaignStatus status, BigDecimal budget, Instant createdAt,
                       LocalDate startDate, LocalDate endDate) {
    }

    /** Task thuộc campaign — analytics dùng taskId tra lệnh chi CAMPAIGN_TASK bên payment-service. */
    record TaskRow(UUID taskId, UUID campaignId, UUID kocId) {
    }

    /** Lời mời của campaign — analytics dùng invitationId tra lệnh chi CAMPAIGN_INVITATION (trả theo lời mời). */
    record InvitationRow(UUID invitationId, UUID campaignId, UUID kocId) {
    }

    /** Campaign KOC đã join (có workspace = đã nhận lời mời). joinedAt = lúc tạo workspace. */
    record JoinedRow(UUID campaignId, String name, CampaignStatus status, LocalDate endDate, Instant joinedAt) {
    }

    record ScoreRow(UUID campaignId, BigDecimal score, Instant computedAt) {
    }

    List<CampaignRow> campaignsOfBusiness(UUID businessId);

    List<TaskRow> tasksOfBusiness(UUID businessId);

    List<InvitationRow> invitationsOfBusiness(UUID businessId);

    List<JoinedRow> campaignsJoinedByKoc(UUID kocId);

    /** Mọi lần chấm điểm của KOC (mọi campaign). */
    List<ScoreRow> scoresOfKoc(UUID kocId);
}
