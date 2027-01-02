package com.coreflows.campaign.api.web.dto;

import com.coreflows.campaign.core.application.port.in.CampaignUseCase.CampaignSummary;
import com.coreflows.campaign.core.application.port.in.CollaborationUseCase;
import com.coreflows.campaign.core.application.port.in.CollaborationUseCase.WorkspaceView;
import com.coreflows.campaign.core.application.port.in.PageResult;
import com.coreflows.campaign.core.domain.model.Agreement;
import com.coreflows.campaign.core.domain.model.AgreementStatus;
import com.coreflows.campaign.core.domain.model.AuditInfo;
import com.coreflows.campaign.core.domain.model.Campaign;
import com.coreflows.campaign.core.domain.model.CampaignChildren.BudgetChange;
import com.coreflows.campaign.core.domain.model.CampaignChildren.Requirement;
import com.coreflows.campaign.core.domain.model.CampaignDetails;
import com.coreflows.campaign.core.domain.model.CampaignStatus;
import com.coreflows.campaign.core.domain.model.Invitation;
import com.coreflows.campaign.core.domain.model.InvitationStatus;
import com.coreflows.campaign.core.domain.model.Message;
import com.coreflows.campaign.core.domain.model.PaymentModel;
import com.coreflows.campaign.core.domain.model.Task;
import com.coreflows.campaign.core.domain.model.TaskStatus;
import com.coreflows.campaign.core.domain.model.Workspace;
import com.coreflows.campaign.core.domain.model.WorkspaceStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Future;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Request/response của REST API. created_* / updated_* chỉ trả ra, không bao giờ nhận từ request. */
public final class Dtos {

    private Dtos() {
    }

    // ------------------------------------------------------------------ request

    public record CampaignRequest(
            @NotBlank @Size(max = 255) String name,
            String objective,
            @PositiveOrZero BigDecimal budget,
            @Positive Integer requiredKocQty,
            PaymentModel paymentModel,
            LocalDate startDate,
            LocalDate endDate,
            List<String> platforms) {

        public CampaignDetails toDetails() {
            return new CampaignDetails(name, objective, budget, requiredKocQty, paymentModel, startDate, endDate, platforms);
        }
    }

    public record RequirementRequest(@Size(max = 1000) String mandatoryHashtags,
                                     @Size(max = 1000) String publicationSchedule,
                                     String brandGuidelines) {
    }

    public record ContentFormatsRequest(@NotNull List<@NotBlank @Size(max = 50) String> formats) {
    }

    public record KpiItem(@NotBlank @Size(max = 100) String kpiName,
                          @DecimalMin("0") @Digits(integer = 36, fraction = 2) BigDecimal targetValue) {
    }

    public record KpisRequest(@NotNull List<@Valid KpiItem> kpis) {
    }

    public record MilestoneItem(@NotBlank @Size(max = 255) String name, LocalDate dueDate,
                                @DecimalMin(value = "0", inclusive = false) @DecimalMax("100")
                                @Digits(integer = 3, fraction = 2) BigDecimal weightPercent) {
    }

    public record MilestonesRequest(@NotNull List<@Valid MilestoneItem> milestones) {
    }

    /** Business dừng campaign đang chạy: bắt buộc lý do 5..500 ký tự. */
    public record StopCampaignRequest(@NotBlank @Size(min = 5, max = 500) String reason) {
    }

    public record BudgetChangeRequest(@NotNull @PositiveOrZero BigDecimal newBudget, @NotBlank String reason) {
    }

    public record InviteRequest(@NotNull UUID kocId, @NotNull @Positive long offeredFee,
                             @NotNull @Future Instant responseDeadline) {
    }

    public record ReviseTermsRequest(@NotBlank @Size(max = 50) String termsVersion) {
    }

    /** {@code weightPercent}: bắt buộc khi campaign trả theo tỷ lệ task (task_weighted), bỏ qua khi giá cố định. */
    public record TaskRequest(@NotBlank @Size(max = 255) String title, String description,
                                 @NotNull(message = "deadline: bắt buộc — chọn hạn chót cho nhiệm vụ") Instant deadline,
                                 @DecimalMin(value = "0", inclusive = false) @DecimalMax("100")
                                 @Digits(integer = 3, fraction = 2) BigDecimal weightPercent,
                                 @Min(value = 1, message = "kpiTargetViews: mục tiêu lượt xem phải lớn hơn 0") Long kpiTargetViews,
                                 @Min(value = 1, message = "kpiTargetLikes: mục tiêu lượt like phải lớn hơn 0") Long kpiTargetLikes) {
    }

    /**
     * Business chỉnh tay % đạt KPI của task (0–100, tối đa 2 chữ số thập phân). {@code reason}: bắt buộc (trim 5–500
     * ký tự) khi thấp hơn % tự tính từ số đo hoặc chưa có số đo — domain kiểm (cần số đo hiện tại); ở đây chỉ
     * chặn chuỗi dài bất thường.
     */
    public record AchievedPercentRequest(@NotNull @DecimalMin("0") @DecimalMax("100")
                                         @Digits(integer = 3, fraction = 2) BigDecimal achievedPercent,
                                         @Size(max = 2000, message = "reason: lý do quá dài")
                                         String reason) {
    }

    /** content-service báo số liệu KPI thực tế của task (tổng các bài VERIFIED, mốc đăng + 7 ngày). */
    public record KpiResultRequest(@NotNull @Min(0) Long views, @NotNull @Min(0) Long likes,
                                   @NotNull Instant measuredAt) {
    }

    public record TaskWeightRequest(@NotNull @DecimalMin(value = "0", inclusive = false) @DecimalMax("100")
                                    @Digits(integer = 3, fraction = 2) BigDecimal weightPercent) {
    }

    public record TaskScoreRequest(@NotNull @Min(0) @Max(10) Integer score) {
    }

    public record MessageRequest(@NotBlank String message) {
    }

    // ------------------------------------------------------------------ response

    public record Audit(Instant createdAt, UUID createdBy, Instant updatedAt, UUID updatedBy) {

        public static Audit from(AuditInfo a) {
            return a == null ? null : new Audit(a.createdAt(), a.createdBy(), a.updatedAt(), a.updatedBy());
        }
    }

    public record CampaignResponse(UUID id, String code, UUID businessId, String name, String objective, BigDecimal budget,
                                   Integer requiredKocQty, PaymentModel paymentModel, CampaignStatus status,
                                   LocalDate startDate, LocalDate endDate, RequirementResponse requirement,
                                   List<String> contentFormats, List<String> targetPlatforms, List<KpiResponse> kpis,
                                   List<MilestoneResponse> milestones, int acceptedKocQty, String stopReason,
                                   Long minFeePerKoc, Audit audit) {

        public static CampaignResponse from(Campaign c, int acceptedKocQty) {
            CampaignDetails d = c.getDetails();
            return new CampaignResponse(c.getId(), c.getCode(), c.getBusinessId(), d.name(), d.objective(), d.budget(),
                    d.requiredKocQty(), d.paymentModel(), c.getStatus(), d.startDate(), d.endDate(),
                    RequirementResponse.from(c.getRequirement()),
                    c.getContentFormats().stream().map(f -> f.format()).toList(),
                    c.getTargetPlatforms(),
                    c.getKpis().stream().map(k -> new KpiResponse(k.id(), k.kpiName(), k.targetValue())).toList(),
                    c.getMilestones().stream().map(m -> new MilestoneResponse(m.id(), m.name(), m.dueDate(),
                            m.weightPercent())).toList(),
                    acceptedKocQty,
                    c.getStopReason(),
                    c.getMinFeePerKoc(),
                    Audit.from(c.getAudit()));
        }
    }

    public record RequirementResponse(String mandatoryHashtags, String publicationSchedule, String brandGuidelines) {

        static RequirementResponse from(Requirement r) {
            return r == null ? null
                    : new RequirementResponse(r.mandatoryHashtags(), r.publicationSchedule(), r.brandGuidelines());
        }
    }

    public record KpiResponse(UUID id, String kpiName, BigDecimal targetValue) {
    }

    public record MilestoneResponse(UUID id, String name, LocalDate dueDate, BigDecimal weightPercent) {
    }

    public record BudgetChangeResponse(UUID id, BigDecimal oldBudget, BigDecimal newBudget, String reason,
                                       Instant changedAt, UUID changedBy) {

        public static BudgetChangeResponse from(BudgetChange b) {
            return new BudgetChangeResponse(b.id(), b.oldBudget(), b.newBudget(), b.reason(),
                    b.audit() == null ? null : b.audit().createdAt(),
                    b.audit() == null ? null : b.audit().createdBy());
        }
    }

    public record InvitationResponse(UUID id, UUID campaignId, UUID kocId, InvitationStatus status, Instant sentAt,
                                     Instant responseDeadline, Instant respondedAt, long offeredFee, Audit audit,
                                     UUID workspaceId, AgreementStatus agreementStatus, boolean available) {

        public static InvitationResponse from(Invitation i) {
            return from(i, null);
        }

        public static InvitationResponse from(Invitation i, Workspace ws) {
            return from(i, ws, true);
        }

        public static InvitationResponse from(Invitation i, Workspace ws, boolean available) {
            return new InvitationResponse(i.getId(), i.getCampaignId(), i.getKocId(), i.getStatus(), i.getSentAt(),
                    i.getResponseDeadline(), i.getRespondedAt(), i.getOfferedFee(), Audit.from(i.getAudit()),
                    ws == null ? null : ws.getId(),
                    ws == null ? null : ws.currentAgreement().map(Agreement::status).orElse(null), available);
        }
    }

    public record AgreementResponse(UUID id, String termsVersion, AgreementStatus status, Instant confirmedAt,
                                    Audit audit) {

        static AgreementResponse from(Agreement a) {
            return new AgreementResponse(a.id(), a.termsVersion(), a.status(), a.confirmedAt(), Audit.from(a.audit()));
        }
    }

    /** {@code scoresFinalizedAt}: thời điểm chốt điểm (task_weighted) — sau đó không sửa tỷ lệ / điểm task. */
    public record WorkspaceResponse(UUID id, UUID invitationId, UUID campaignId, UUID kocId, WorkspaceStatus status,
                                    boolean kocOnboarded, List<AgreementResponse> agreements,
                                    Instant scoresFinalizedAt, Audit audit) {

        public static WorkspaceResponse from(WorkspaceView v) {
            return new WorkspaceResponse(v.workspace().getId(), v.invitation().getId(), v.invitation().getCampaignId(),
                    v.invitation().getKocId(), v.workspace().getStatus(), v.workspace().isKocOnboarded(),
                    v.workspace().getAgreements().stream().map(AgreementResponse::from).toList(),
                    v.workspace().getScoresFinalizedAt(), Audit.from(v.workspace().getAudit()));
        }
    }

    /**
     * {@code weightPercent} / {@code score}: chỉ có ở campaign trả theo tỷ lệ task; score null = chưa chấm.
     * {@code kpiMeasuredPercent}: % tự tính từ số đo (null = chưa có số đo) — chỉnh tay thấp hơn thì cần lý do.
     * {@code editable}: KOC chưa bắt đầu (PENDING hoặc OVERDUE từ PENDING) → Business sửa/xoá được.
     */
    public record TaskResponse(UUID id, UUID workspaceId, String title, String description, Instant deadline,
                               TaskStatus status, BigDecimal weightPercent, Integer score,
                               Long kpiTargetViews, Long kpiTargetLikes, Long kpiActualViews, Long kpiActualLikes,
                               Instant kpiMeasuredAt, BigDecimal achievedPercent, boolean achievedPercentOverridden,
                               BigDecimal kpiMeasuredPercent, String achievedPercentReason,
                               TaskStatus statusBeforeOverdue, boolean editable, Audit audit) {

        public static TaskResponse from(Task t) {
            return new TaskResponse(t.getId(), t.getWorkspaceId(), t.getTitle(), t.getDescription(), t.getDeadline(),
                    t.getStatus(), t.getWeightPercent(), t.getScore(),
                    t.getKpiTargetViews(), t.getKpiTargetLikes(), t.getKpiActualViews(), t.getKpiActualLikes(),
                    t.getKpiMeasuredAt(), t.getAchievedPercent(), t.isAchievedPercentOverridden(),
                    t.measuredPercent(), t.getAchievedPercentReason(), t.getStatusBeforeOverdue(), t.isNotStarted(),
                    Audit.from(t.getAudit()));
        }
    }

    /** Task OVERDUE kèm context chiến dịch — FE cần campaignId/campaignName để hiển thị ở B-02. */
    public record TaskWithCampaignResponse(UUID id, UUID workspaceId, String title, String description,
                                           Instant deadline, TaskStatus status, BigDecimal weightPercent,
                                           Integer score,
                                           Long kpiTargetViews, Long kpiTargetLikes, Long kpiActualViews,
                                           Long kpiActualLikes, Instant kpiMeasuredAt, BigDecimal achievedPercent,
                                           boolean achievedPercentOverridden, BigDecimal kpiMeasuredPercent,
                                           String achievedPercentReason, TaskStatus statusBeforeOverdue, boolean editable, Audit audit,
                                           UUID campaignId, String campaignName, UUID kocId) {

        public static TaskWithCampaignResponse from(CollaborationUseCase.TaskWithContext twc) {
            Task t = twc.task();
            return new TaskWithCampaignResponse(t.getId(), t.getWorkspaceId(), t.getTitle(), t.getDescription(),
                    t.getDeadline(), t.getStatus(), t.getWeightPercent(), t.getScore(),
                    t.getKpiTargetViews(), t.getKpiTargetLikes(), t.getKpiActualViews(), t.getKpiActualLikes(),
                    t.getKpiMeasuredAt(), t.getAchievedPercent(), t.isAchievedPercentOverridden(),
                    t.measuredPercent(), t.getAchievedPercentReason(), t.getStatusBeforeOverdue(), t.isNotStarted(),
                    Audit.from(t.getAudit()), twc.campaignId(), twc.campaignName(), twc.kocId());
        }
    }

    public record MessageResponse(UUID id, UUID senderId, String message, Instant sentAt) {

        public static MessageResponse from(Message m) {
            return new MessageResponse(m.id(), m.senderId(), m.message(), m.sentAt());
        }
    }

    public record PageResponse<T>(List<T> items, int page, int size, long totalElements) {

        public static <T> PageResponse<T> from(PageResult<T> result) {
            return new PageResponse<>(result.items(), result.page(), result.size(), result.totalElements());
        }
    }

    /** GET /campaigns/limits: {@code budgetMax} (VND), {@code minFeePerKoc} (VND, trước phí nền tảng). */
    public record CampaignLimitsResponse(java.math.BigDecimal budgetMax, long minFeePerKoc) {
    }

    public record CampaignSummaryResponse(Map<String, Long> countsByStatus, BigDecimal activeBudget, BigDecimal committedFee) {

        public static CampaignSummaryResponse from(CampaignSummary s) {
            return new CampaignSummaryResponse(s.countsByStatus(), s.activeBudget(), s.committedFee());
        }
    }
}
