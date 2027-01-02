package com.coreflows.campaign.infra.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Bang cua aggregate campaign -- schema: database-migration/changelog/campaign/.
 * Khong khai quan he JPA (@OneToMany...): adapter tu load/ghi theo campaign_id cho de kiem soat.
 */
public final class CampaignEntities {

    private CampaignEntities() {
    }

    @Entity(name = "CampaignJpaEntity")
    @Table(name = "campaigns")
    @Getter
    @Setter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class CampaignJpaEntity extends AuditableJpaEntity {

        @Id
        private UUID id;

        @Column(name = "code", nullable = false, unique = true)
        private String code;

        @Column(name = "business_id", nullable = false, updatable = false)
        private UUID businessId;

        @Column(name = "payment_model")
        private String paymentModel;

        @Column(nullable = false)
        private String name;

        private String objective;

        private BigDecimal budget;

        @Column(name = "required_koc_qty")
        private Integer requiredKocQty;

        @Column(nullable = false)
        private String status;

        @Column(name = "start_date")
        private LocalDate startDate;

        @Column(name = "end_date")
        private LocalDate endDate;

        @Column(name = "target_platforms")
        private String targetPlatforms;

        /** Lý do Business dừng campaign đang chạy (ACTIVE → CANCELLED). */
        @Column(name = "stop_reason", length = 500)
        private String stopReason;

        /** Thù lao tối thiểu mỗi KOC chốt lúc tạo; null = campaign tạo trước rule. */
        @Column(name = "min_fee_per_koc")
        private Long minFeePerKoc;

        /** Thời điểm chuyển COMPLETED; null = chưa hoàn thành / dữ liệu cũ. */
        @Column(name = "completed_at")
        private java.time.Instant completedAt;

        public CampaignJpaEntity(UUID id, UUID businessId) {
            this.id = id;
            this.businessId = businessId;
        }
    }

    @Entity(name = "RequirementJpaEntity")
    @Table(name = "campaign_requirements")
    @Getter
    @Setter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class RequirementJpaEntity extends AuditableJpaEntity {

        @Id
        private UUID id;

        @Column(name = "campaign_id", nullable = false, updatable = false)
        private UUID campaignId;

        @Column(name = "mandatory_hashtags")
        private String mandatoryHashtags;

        @Column(name = "publication_schedule")
        private String publicationSchedule;

        @Column(name = "brand_guidelines")
        private String brandGuidelines;

        public RequirementJpaEntity(UUID id, UUID campaignId) {
            this.id = id;
            this.campaignId = campaignId;
        }
    }

    @Entity(name = "ContentFormatJpaEntity")
    @Table(name = "campaign_content_formats")
    @Getter
    @Setter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class ContentFormatJpaEntity extends AuditableJpaEntity {

        @Id
        private UUID id;

        @Column(name = "campaign_id", nullable = false, updatable = false)
        private UUID campaignId;

        @Column(nullable = false)
        private String format;

        public ContentFormatJpaEntity(UUID id, UUID campaignId) {
            this.id = id;
            this.campaignId = campaignId;
        }
    }

    @Entity(name = "KpiJpaEntity")
    @Table(name = "campaign_kpis")
    @Getter
    @Setter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class KpiJpaEntity extends AuditableJpaEntity {

        @Id
        private UUID id;

        @Column(name = "campaign_id", nullable = false, updatable = false)
        private UUID campaignId;

        @Column(name = "kpi_name", nullable = false)
        private String kpiName;

        @Column(name = "target_value")
        private BigDecimal targetValue;

        public KpiJpaEntity(UUID id, UUID campaignId) {
            this.id = id;
            this.campaignId = campaignId;
        }
    }

    @Entity(name = "MilestoneJpaEntity")
    @Table(name = "campaign_milestones")
    @Getter
    @Setter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class MilestoneJpaEntity extends AuditableJpaEntity {

        @Id
        private UUID id;

        @Column(name = "campaign_id", nullable = false, updatable = false)
        private UUID campaignId;

        @Column(nullable = false)
        private String name;

        @Column(name = "due_date")
        private LocalDate dueDate;

        @Column(name = "weight_percent")
        private BigDecimal weightPercent;

        public MilestoneJpaEntity(UUID id, UUID campaignId) {
            this.id = id;
            this.campaignId = campaignId;
        }
    }

    @Entity(name = "BudgetChangeJpaEntity")
    @Table(name = "campaign_budget_changes")
    @Getter
    @Setter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class BudgetChangeJpaEntity extends AuditableJpaEntity {

        @Id
        private UUID id;

        @Column(name = "campaign_id", nullable = false, updatable = false)
        private UUID campaignId;

        @Column(name = "old_budget")
        private BigDecimal oldBudget;

        @Column(name = "new_budget", nullable = false)
        private BigDecimal newBudget;

        @Column(nullable = false)
        private String reason;

        public BudgetChangeJpaEntity(UUID id, UUID campaignId) {
            this.id = id;
            this.campaignId = campaignId;
        }
    }
}