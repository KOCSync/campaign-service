package com.coreflows.campaign.core.domain.model;

import com.coreflows.campaign.core.domain.exception.DomainRuleViolationException;
import com.coreflows.campaign.core.domain.model.CampaignChildren.BudgetChange;
import com.coreflows.campaign.core.domain.model.CampaignChildren.ContentFormat;
import com.coreflows.campaign.core.domain.model.CampaignChildren.Kpi;
import com.coreflows.campaign.core.domain.model.CampaignChildren.Milestone;
import com.coreflows.campaign.core.domain.model.CampaignChildren.Requirement;
import com.coreflows.campaign.core.domain.model.CampaignChildren.TargetPlatform;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Aggregate root của campaign-service: campaign + cấu hình con (requirements, formats, KPI, milestones).
 * State Machine 1: draft → ready_to_recruit → active → completed; huỷ được khi chưa kết thúc.
 */
public class Campaign {

    private final UUID id;
    private final UUID businessId;
    private CampaignDetails details;
    private CampaignStatus status;
    private Requirement requirement;
    private List<ContentFormat> contentFormats;
    private List<TargetPlatform> targetPlatforms;
    private List<Kpi> kpis;
    private List<Milestone> milestones;
    private final AuditInfo audit;
private Campaign(UUID id, UUID businessId, CampaignDetails details, CampaignStatus status,
                     Requirement requirement, List<ContentFormat> contentFormats, List<TargetPlatform> targetPlatforms,
                     List<Kpi> kpis,
                     List<Milestone> milestones, AuditInfo audit) {
        this.id = Objects.requireNonNull(id, "id");
        this.businessId = Objects.requireNonNull(businessId, "businessId");
        this.details = validDetails(details);
        this.status = Objects.requireNonNull(status, "status");
        this.requirement = requirement;
        this.contentFormats = List.copyOf(contentFormats);
        this.targetPlatforms = List.copyOf(targetPlatforms);
        this.kpis = List.copyOf(kpis);
        this.milestones = List.copyOf(milestones);
        this.audit = audit;
    }

    /** CF1: Business tạo campaign ở trạng thái nháp. */
    public static Campaign draft(UUID businessId, CampaignDetails details) {
        List<TargetPlatform> platforms = details.platforms() == null ? List.of()
                : details.platforms().stream()
                    .map(p -> new TargetPlatform(UUID.randomUUID(), p.trim().toLowerCase(Locale.ROOT), null))
                    .toList();
        return new Campaign(UUID.randomUUID(), businessId, details, CampaignStatus.DRAFT, null,
                List.of(), platforms, List.of(), List.of(), null);
    }

    /** Dựng lại từ persistence. */
    public static Campaign restore(UUID id, UUID businessId, CampaignDetails details, CampaignStatus status,
                                   Requirement requirement, List<ContentFormat> contentFormats,
                                   List<TargetPlatform> targetPlatforms, List<Kpi> kpis,
                                   List<Milestone> milestones, AuditInfo audit) {
        return new Campaign(id, businessId, details, status, requirement, contentFormats, targetPlatforms, kpis, milestones, audit);
    }

    public void updateDetails(CampaignDetails newDetails) {
        requireStatus(CampaignStatus.DRAFT);
        this.details = validDetails(newDetails);
        if (newDetails.platforms() != null) {
            replaceTargetPlatforms(newDetails.platforms());
        }
    }

    public void changeRequirement(String mandatoryHashtags, String publicationSchedule, String brandGuidelines) {
        requireStatus(CampaignStatus.DRAFT);
        this.requirement = requirement == null
                ? new Requirement(UUID.randomUUID(), mandatoryHashtags, publicationSchedule, brandGuidelines, null)
                : new Requirement(requirement.id(), mandatoryHashtags, publicationSchedule, brandGuidelines,
                        requirement.audit());
    }

    /** Giữ nguyên row của định dạng đã có (unique campaign_id + format), chỉ thêm/bớt phần khác. */
    public void replaceContentFormats(Collection<String> formats) {
        requireStatus(CampaignStatus.DRAFT);
        Map<String, ContentFormat> existing = new LinkedHashMap<>();
        contentFormats.forEach(f -> existing.put(f.format(), f));
        Map<String, ContentFormat> result = new LinkedHashMap<>();
        for (String raw : formats) {
            String format = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
            if (!format.isEmpty()) {
                result.putIfAbsent(format, existing.getOrDefault(format,
                        new ContentFormat(UUID.randomUUID(), format, null)));
            }
        }
        this.contentFormats = List.copyOf(result.values());
    }

    public void replaceKpis(List<Kpi> newKpis) {
        requireStatus(CampaignStatus.DRAFT);
        this.kpis = List.copyOf(newKpis);
    }

    /** Tổng tỷ trọng các mốc không vượt 100% (BR-7.1). */
    public void replaceMilestones(List<Milestone> newMilestones) {
        requireStatus(CampaignStatus.DRAFT);
        BigDecimal total = newMilestones.stream()
                .map(Milestone::weightPercent)
                .filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (total.compareTo(BigDecimal.valueOf(100)) > 0) {
            throw new DomainRuleViolationException("Total milestone weight must not exceed 100%");
        }
        this.milestones = List.copyOf(newMilestones);
    }

    /** CF1: đủ cấu hình bắt buộc + ít nhất 1 định dạng nội dung mới sang tuyển KOC (BR-1.2, BR-1.3). */
    public void submitForRecruitment() {
        requireStatus(CampaignStatus.DRAFT);
        List<String> missing = new ArrayList<>();
        if (isBlank(details.objective())) missing.add("objective");
        if (details.budget() == null) missing.add("budget");
        if (details.requiredKocQty() == null) missing.add("requiredKocQty");
        if (details.paymentModel() == null) missing.add("paymentModel");
        if (details.startDate() == null) missing.add("startDate");
        if (details.endDate() == null) missing.add("endDate");
        if (targetPlatforms.isEmpty()) missing.add("targetPlatforms");
        if (contentFormats.isEmpty()) missing.add("contentFormats");
        if (!missing.isEmpty()) {
            throw new DomainRuleViolationException("Campaign is missing required configuration: " + missing);
        }
        this.status = CampaignStatus.READY_TO_RECRUIT;
    }

    /** Chạy campaign khi đã có ít nhất 1 KOC chính thức — đã xác nhận điều khoản (BR-10.1). */
    public void activate(boolean hasOfficialKoc) {
        requireStatus(CampaignStatus.READY_TO_RECRUIT);
        if (!hasOfficialKoc) {
            throw new DomainRuleViolationException("Campaign needs at least one KOC with a confirmed agreement");
        }
        this.status = CampaignStatus.ACTIVE;
    }

    public void complete() {
        requireStatus(CampaignStatus.ACTIVE);
        this.status = CampaignStatus.COMPLETED;
    }

    public void cancel() {
        if (isFinished()) {
            throw new DomainRuleViolationException("Campaign is already " + status.code());
        }
        this.status = CampaignStatus.CANCELLED;
    }

    /** BR-1.4: ngân sách khoá khi active, chỉ đổi qua đây và luôn kèm log. */
    public BudgetChange changeBudget(BigDecimal newBudget, String reason) {
        requireStatus(CampaignStatus.ACTIVE);
        if (newBudget == null || newBudget.signum() < 0) {
            throw new DomainRuleViolationException("Budget must be >= 0");
        }
        if (isBlank(reason)) {
            throw new DomainRuleViolationException("Reason is required when changing budget of an active campaign");
        }
        BigDecimal old = details.budget();
        this.details = details.withBudget(newBudget);
        return new BudgetChange(UUID.randomUUID(), id, old, newBudget, reason.trim(), null);
    }

    /** Mời KOC được khi đã chốt cấu hình và campaign chưa kết thúc. */
    public boolean isRecruiting() {
        return status == CampaignStatus.READY_TO_RECRUIT || status == CampaignStatus.ACTIVE;
    }

    public boolean isFinished() {
        return status == CampaignStatus.COMPLETED || status == CampaignStatus.CANCELLED;
    }

    private void requireStatus(CampaignStatus expected) {
        if (status != expected) {
            throw new DomainRuleViolationException(
                    "Campaign must be " + expected.code() + " but is " + status.code());
        }
    }

    private static CampaignDetails validDetails(CampaignDetails d) {
        Objects.requireNonNull(d, "details");
        if (isBlank(d.name())) {
            throw new DomainRuleViolationException("Campaign name is required");
        }
        if (d.budget() != null && d.budget().signum() < 0) {
            throw new DomainRuleViolationException("Budget must be >= 0");
        }
        if (d.requiredKocQty() != null && d.requiredKocQty() <= 0) {
            throw new DomainRuleViolationException("requiredKocQty must be > 0");
        }
        if (d.startDate() != null && d.endDate() != null && d.endDate().isBefore(d.startDate())) {
            throw new DomainRuleViolationException("endDate must be on or after startDate");
        }
        return d;
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    public UUID getId() {
        return id;
    }

    public UUID getBusinessId() {
        return businessId;
    }

    public CampaignDetails getDetails() {
        return details;
    }

    public CampaignStatus getStatus() {
        return status;
    }

    public Requirement getRequirement() {
        return requirement;
    }

    public List<ContentFormat> getContentFormats() {
        return contentFormats;
    }

    public List<Kpi> getKpis() {
        return kpis;
    }

    public void replaceTargetPlatforms(Collection<String> platforms) {
        requireStatus(CampaignStatus.DRAFT);
        Map<String, TargetPlatform> existing = new LinkedHashMap<>();
        targetPlatforms.forEach(p -> existing.put(p.platform(), p));
        Map<String, TargetPlatform> result = new LinkedHashMap<>();
        for (String raw : platforms) {
            String platform = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
            if (!platform.isEmpty()) {
                result.putIfAbsent(platform, existing.getOrDefault(platform,
                        new TargetPlatform(UUID.randomUUID(), platform, null)));
            }
        }
        this.targetPlatforms = List.copyOf(result.values());
    }

    public List<TargetPlatform> getTargetPlatforms() {
        return targetPlatforms;
    }

    public List<Milestone> getMilestones() {
        return milestones;
    }

    public AuditInfo getAudit() {
        return audit;
    }
}
