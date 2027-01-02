package com.coreflows.campaign.core.application.port.in;

import com.coreflows.campaign.core.domain.model.Campaign;
import com.coreflows.campaign.core.domain.model.CampaignChildren.BudgetChange;
import com.coreflows.campaign.core.domain.model.CampaignDetails;
import com.coreflows.campaign.core.domain.model.CampaignStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * CF1 — Business lên kế hoạch và điều khiển vòng đời campaign. Mọi thao tác ghi chỉ cho Business chủ campaign
 * (tenant = business_profile_id trong JWT, BR-8.3); Admin/Moderator chỉ xem.
 */
public interface CampaignUseCase {

    Campaign create(Actor actor, CampaignDetails details);

    Campaign get(Actor actor, UUID campaignId);

    /** Business: chỉ campaign của mình. Admin/Moderator: tất cả (lọc được theo businessId). */
    PageResult<Campaign> search(Actor actor, UUID businessId, CampaignStatus status, PageQuery page);

    Campaign updateDetails(Actor actor, UUID campaignId, CampaignDetails details);

    Campaign changeRequirement(Actor actor, UUID campaignId, RequirementCommand command);

    Campaign replaceContentFormats(Actor actor, UUID campaignId, List<String> formats);

    Campaign replaceKpis(Actor actor, UUID campaignId, List<KpiCommand> kpis);

    Campaign replaceMilestones(Actor actor, UUID campaignId, List<MilestoneCommand> milestones);

    /** draft → ready_to_recruit. */
    Campaign submitForRecruitment(Actor actor, UUID campaignId);

    /** ready_to_recruit → active, cần ≥ 1 KOC đã xác nhận điều khoản. */
    Campaign activate(Actor actor, UUID campaignId);

    /** active → completed, đóng mọi workspace. */
    Campaign complete(Actor actor, UUID campaignId);

    /** → cancelled, huỷ mọi workspace. */
    Campaign cancel(Actor actor, UUID campaignId);

    /**
     * Business dừng campaign đang chạy trước lịch: active → cancelled (bắt buộc lý do 5..500 ký tự). Chặn khi còn
     * nhiệm vụ đã nộp chờ duyệt. Workspace → cancelled, lời mời chờ / đã nhận → cancelled; KOC được trả theo phần
     * nhiệm vụ đã DONE (payment-service).
     */
    Campaign stop(Actor actor, UUID campaignId, String reason);

    /** BR-1.4: đổi ngân sách khi active, luôn ghi log. */
    BudgetChange changeBudget(Actor actor, UUID campaignId, BigDecimal newBudget, String reason);

    List<BudgetChange> budgetHistory(Actor actor, UUID campaignId);

    /** B-02: số campaign theo trạng thái và ngân sách của business đang đăng nhập. */
    CampaignSummary summary(Actor actor);

    record RequirementCommand(String mandatoryHashtags, String publicationSchedule, String brandGuidelines) {
    }

    record KpiCommand(String kpiName, BigDecimal targetValue) {
    }

    record MilestoneCommand(String name, LocalDate dueDate, BigDecimal weightPercent) {
    }

    record CampaignSummary(Map<String, Long> countsByStatus, BigDecimal activeBudget, BigDecimal committedFee) {
    }
}
