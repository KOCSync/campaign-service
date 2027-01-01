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
import java.time.Instant;
import java.util.UUID;

/** Bảng tuyển KOC + workspace — schema: database-migration/changelog/campaign/. */
public final class CollaborationEntities {

    private CollaborationEntities() {
    }

    @Entity(name = "InvitationJpaEntity")
    @Table(name = "invitations")
    @Getter
    @Setter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class InvitationJpaEntity extends AuditableJpaEntity {

        @Id
        private UUID id;

        @Column(name = "campaign_id", nullable = false, updatable = false)
        private UUID campaignId;

        @Column(name = "koc_id", nullable = false, updatable = false)
        private UUID kocId;

        @Column(name = "offered_fee", nullable = false)
        private long offeredFee;

        @Column(nullable = false)
        private String status;

        @Column(name = "sent_at", nullable = false, updatable = false)
        private Instant sentAt;

        @Column(name = "response_deadline", nullable = false)
        private Instant responseDeadline;

        @Column(name = "responded_at")
        private Instant respondedAt;

        public InvitationJpaEntity(UUID id, UUID campaignId, UUID kocId, long offeredFee) {
            this.id = id;
            this.campaignId = campaignId;
            this.kocId = kocId;
            this.offeredFee = offeredFee;
        }
    }

    @Entity(name = "WorkspaceJpaEntity")
    @Table(name = "collaboration_workspaces")
    @Getter
    @Setter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class WorkspaceJpaEntity extends AuditableJpaEntity {

        @Id
        private UUID id;

        @Column(name = "invitation_id", nullable = false, updatable = false)
        private UUID invitationId;

        @Column(nullable = false)
        private String status;

        @Column(name = "scores_finalized_at")
        private Instant scoresFinalizedAt;

        public WorkspaceJpaEntity(UUID id, UUID invitationId) {
            this.id = id;
            this.invitationId = invitationId;
        }
    }

    @Entity(name = "AgreementJpaEntity")
    @Table(name = "collaboration_agreements")
    @Getter
    @Setter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class AgreementJpaEntity extends AuditableJpaEntity {

        @Id
        private UUID id;

        @Column(name = "workspace_id", nullable = false, updatable = false)
        private UUID workspaceId;

        @Column(name = "terms_version", nullable = false, updatable = false)
        private String termsVersion;

        @Column(nullable = false)
        private String status;

        @Column(name = "confirmed_at")
        private Instant confirmedAt;

        public AgreementJpaEntity(UUID id, UUID workspaceId, String termsVersion) {
            this.id = id;
            this.workspaceId = workspaceId;
            this.termsVersion = termsVersion;
        }
    }

    @Entity(name = "TaskJpaEntity")
    @Table(name = "tasks")
    @Getter
    @Setter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class TaskJpaEntity extends AuditableJpaEntity {

        @Id
        private UUID id;

        @Column(name = "workspace_id", nullable = false, updatable = false)
        private UUID workspaceId;

        @Column(nullable = false)
        private String title;

        private String description;

        private Instant deadline;

        @Column(nullable = false)
        private String status;

        @Column(name = "weight_percent", precision = 5, scale = 2)
        private BigDecimal weightPercent;

        private Integer score;

        @Column(name = "kpi_target_views")
        private Long kpiTargetViews;

        @Column(name = "kpi_target_likes")
        private Long kpiTargetLikes;

        @Column(name = "kpi_actual_views")
        private Long kpiActualViews;

        @Column(name = "kpi_actual_likes")
        private Long kpiActualLikes;

        @Column(name = "kpi_measured_at")
        private Instant kpiMeasuredAt;

        @Column(name = "achieved_percent", precision = 5, scale = 2)
        private BigDecimal achievedPercent;

        @Column(name = "achieved_percent_overridden")
        private Boolean achievedPercentOverridden;

        @Column(name = "achieved_percent_reason", length = 500)
        private String achievedPercentReason;

        @Column(name = "status_before_overdue", length = 20)
        private String statusBeforeOverdue;

        public TaskJpaEntity(UUID id, UUID workspaceId) {
            this.id = id;
            this.workspaceId = workspaceId;
        }
    }

    /** Bất biến (BR-3.4) — không có setter, chỉ insert. */
    @Entity(name = "MessageJpaEntity")
    @Table(name = "message_logs")
    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class MessageJpaEntity extends AuditableJpaEntity {

        @Id
        private UUID id;

        @Column(name = "workspace_id", nullable = false, updatable = false)
        private UUID workspaceId;

        @Column(name = "sender_id", nullable = false, updatable = false)
        private UUID senderId;

        @Column(nullable = false, updatable = false)
        private String message;

        @Column(name = "sent_at", nullable = false, updatable = false)
        private Instant sentAt;

        @Setter
        @Column(name = "notified_at")
        private Instant notifiedAt;

        public MessageJpaEntity(UUID id, UUID workspaceId, UUID senderId, String message, Instant sentAt) {
            this.id = id;
            this.workspaceId = workspaceId;
            this.senderId = senderId;
            this.message = message;
            this.sentAt = sentAt;
        }
    }
}
