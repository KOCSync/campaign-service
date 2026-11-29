package com.coreflows.campaign.core.application.port.in;

import com.coreflows.campaign.core.application.port.out.StatsQueryPort.CampaignRow;
import com.coreflows.campaign.core.application.port.out.StatsQueryPort.JoinedRow;
import com.coreflows.campaign.core.application.port.out.StatsQueryPort.TaskRow;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Số liệu chỉ đọc cho dashboard (analytics-service chuyển tiếp JWT của người xem). */
public interface StatsUseCase {

    record BusinessStats(List<CampaignRow> campaigns, List<TaskRow> tasks,
                         List<com.coreflows.campaign.core.application.port.out.StatsQueryPort.InvitationRow>
                                 invitations) {
    }

    /** Điểm mới nhất của KOC ở một campaign đã join. */
    record LatestScore(UUID campaignId, BigDecimal score, Instant computedAt) {
    }

    record KocStats(List<JoinedRow> joined, List<LatestScore> latestScores) {
    }

    /** Campaign + task của business gọi (claim business_profile_id). */
    BusinessStats business(Actor actor);

    /** Campaign đã join + điểm mới nhất từng campaign của KOC gọi (claim koc_profile_id). */
    KocStats koc(Actor actor);
}
