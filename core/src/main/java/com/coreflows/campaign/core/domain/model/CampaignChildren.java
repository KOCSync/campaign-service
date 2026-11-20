package com.coreflows.campaign.core.domain.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Các bảng con của campaign (cùng aggregate). Row mới tạo trong domain có audit = null,
 * JPA auditing điền lúc lưu.
 */
public final class CampaignChildren {

    private CampaignChildren() {
    }

    /** campaign_requirements — 1-1 với campaign (BR-4.2). */
    public record Requirement(UUID id, String mandatoryHashtags, String publicationSchedule,
                              String brandGuidelines, AuditInfo audit) {
    }

    /** campaign_target_platforms — 1 row = 1 nền tảng mục tiêu. */
    public record TargetPlatform(UUID id, String platform, AuditInfo audit) {
    }

    /** campaign_content_formats — 1 row = 1 định dạng được duyệt (BR-1.3). */
    public record ContentFormat(UUID id, String format, AuditInfo audit) {
    }

    /** campaign_kpis — KPI kỳ vọng (BR-1.1, BR-6.1). */
    public record Kpi(UUID id, String kpiName, BigDecimal targetValue, AuditInfo audit) {
    }

    /** campaign_milestones — mốc thanh toán theo tỷ trọng (BR-7.1). */
    public record Milestone(UUID id, String name, LocalDate dueDate, BigDecimal weightPercent, AuditInfo audit) {
    }

    /** campaign_budget_changes — log khi đổi ngân sách sau khi active (BR-1.4). Ai/lúc nào = audit.created*. */
    public record BudgetChange(UUID id, UUID campaignId, BigDecimal oldBudget, BigDecimal newBudget, String reason,
                               AuditInfo audit) {
    }
}
