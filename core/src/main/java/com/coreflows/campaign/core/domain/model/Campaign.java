package com.coreflows.campaign.core.domain.model;

import com.coreflows.campaign.core.domain.exception.DomainRuleViolationException;
import com.coreflows.campaign.core.domain.model.CampaignChildren.BudgetChange;
import com.coreflows.campaign.core.domain.model.CampaignChildren.ContentFormat;
import com.coreflows.campaign.core.domain.model.CampaignChildren.Kpi;
import com.coreflows.campaign.core.domain.model.CampaignChildren.Milestone;
import com.coreflows.campaign.core.domain.model.CampaignChildren.Requirement;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Aggregate root cua campaign-service: campaign + cau hinh con (requirements, formats, KPI, milestones).
 * State Machine 1: draft -> ready_to_recruit -> active -> completed; huy duoc khi chua ket thuc.
 */
public class Campaign {

    private final UUID id;
    private final String code;
    private final UUID businessId;
    private CampaignDetails details;
    private CampaignStatus status;
    private Requirement requirement;
    private List<ContentFormat> contentFormats;
    private List<Kpi> kpis;
    private List<Milestone> milestones;
    private final AuditInfo audit;
    /** Lý do Business dừng campaign đang chạy (ACTIVE → CANCELLED); null nếu không dừng giữa chừng. */
    private String stopReason;
    /**
     * Thù lao tối thiểu mỗi KOC (trước phí nền tảng) chốt lúc TẠO campaign; null = campaign tạo trước rule này — không
     * kiểm thù lao / ngân sách tối thiểu.
     */
    private Long minFeePerKoc;
    /**
     * Thời điểm campaign chuyển sang COMPLETED (mốc tính grace chốt KPI). null = chưa hoàn thành, hoặc dữ liệu hoàn
     * thành trước khi có cột này (bên dùng fallback về updatedAt).
     */
    private Instant completedAt;

    private Campaign(UUID id, String code, UUID businessId, CampaignDetails details, CampaignStatus status,
                     Requirement requirement, List<ContentFormat> contentFormats, List<Kpi> kpis,
                     List<Milestone> milestones, AuditInfo audit) {
        this.id = Objects.requireNonNull(id, "id");
        this.code = Objects.requireNonNull(code, "code");
        this.businessId = Objects.requireNonNull(businessId, "businessId");
        this.details = validDetails(details);
        this.status = Objects.requireNonNull(status, "status");
        this.requirement = requirement;
        this.contentFormats = List.copyOf(contentFormats);
        this.kpis = List.copyOf(kpis);
        this.milestones = List.copyOf(milestones);
        this.audit = audit;
    }

    /** CF1: Business tao campaign o trang thai nhap. */
    public static Campaign draft(UUID businessId, String code, CampaignDetails details) {
        return draft(businessId, code, details, null);
    }

    /** CF1: tạo nháp, chốt thù lao tối thiểu mỗi KOC (null = không áp) và kiểm ngân sách đủ cho số KOC. */
    public static Campaign draft(UUID businessId, String code, CampaignDetails details, Long minFeePerKoc) {
        if (minFeePerKoc != null && minFeePerKoc < 1) {
            throw new IllegalArgumentException("minFeePerKoc phải > 0");
        }
        Campaign c = new Campaign(UUID.randomUUID(), code, businessId, details, CampaignStatus.DRAFT, null,
                List.of(), List.of(), List.of(), null);
        c.minFeePerKoc = minFeePerKoc;
        c.requireMinBudget(c.details);
        return c;
    }

    /** Dung lai tu persistence. */
    public static Campaign restore(UUID id, String code, UUID businessId, CampaignDetails details, CampaignStatus status,
                                   Requirement requirement, List<ContentFormat> contentFormats, List<Kpi> kpis,
                                   List<Milestone> milestones, AuditInfo audit) {
        return new Campaign(id, code, businessId, details, status, requirement, contentFormats, kpis, milestones, audit);
    }

    /** Dung lai tu persistence, kem ly do dung campaign. */
    public static Campaign restore(UUID id, String code, UUID businessId, CampaignDetails details, CampaignStatus status,
                                   Requirement requirement, List<ContentFormat> contentFormats, List<Kpi> kpis,
                                   List<Milestone> milestones, String stopReason, AuditInfo audit) {
        Campaign c = new Campaign(id, code, businessId, details, status, requirement, contentFormats, kpis, milestones,
                audit);
        c.stopReason = stopReason;
        return c;
    }

    /** Dung lai tu persistence, kem ly do dung va thu lao toi thieu moi KOC da chot luc tao. */
    public static Campaign restore(UUID id, String code, UUID businessId, CampaignDetails details, CampaignStatus status,
                                   Requirement requirement, List<ContentFormat> contentFormats, List<Kpi> kpis,
                                   List<Milestone> milestones, String stopReason, Long minFeePerKoc,
                                   AuditInfo audit) {
        Campaign c = restore(id, code, businessId, details, status, requirement, contentFormats, kpis, milestones,
                stopReason, audit);
        c.minFeePerKoc = minFeePerKoc;
        return c;
    }

    /** Dung lai tu persistence, kem thoi diem hoan thanh (null = chua hoan thanh / du lieu cu). */
    public static Campaign restore(UUID id, String code, UUID businessId, CampaignDetails details, CampaignStatus status,
                                   Requirement requirement, List<ContentFormat> contentFormats, List<Kpi> kpis,
                                   List<Milestone> milestones, String stopReason, Long minFeePerKoc,
                                   Instant completedAt, AuditInfo audit) {
        Campaign c = restore(id, code, businessId, details, status, requirement, contentFormats, kpis, milestones,
                stopReason, minFeePerKoc, audit);
        c.completedAt = completedAt;
        return c;
    }

    public void updateDetails(CampaignDetails newDetails) {
        requireStatus(CampaignStatus.DRAFT);
        CampaignDetails valid = validDetails(newDetails);
        requireMinBudget(valid);
        this.details = valid;
    }

    /**
     * Campaign có thù lao tối thiểu (tạo sau rule): ngân sách (nếu nhập cùng số KOC) ≥ số KOC × mức tối thiểu, để chia
     * đều ngân sách cho KOC không dưới mức tối thiểu.
     */
    private void requireMinBudget(CampaignDetails d) {
        if (minFeePerKoc == null || d.budget() == null || d.requiredKocQty() == null) {
            return;
        }
        BigDecimal min = BigDecimal.valueOf(minFeePerKoc).multiply(BigDecimal.valueOf(d.requiredKocQty()));
        if (d.budget().compareTo(min) < 0) {
            throw new DomainRuleViolationException("Ngân sách tối thiểu " + min.toPlainString() + "đ cho "
                    + d.requiredKocQty() + " KOC (" + minFeePerKoc + "đ/KOC)");
        }
    }

    /** Lời mời của campaign có thù lao tối thiểu thì thù lao không dưới mức đó; campaign cũ (null) không kiểm. */
    public void requireOfferedFeeAtLeastMin(long offeredFee) {
        if (minFeePerKoc != null && offeredFee < minFeePerKoc) {
            throw new DomainRuleViolationException("Thù lao tối thiểu một lời mời là " + minFeePerKoc + "đ");
        }
    }

    public void changeRequirement(String mandatoryHashtags, String publicationSchedule, String brandGuidelines) {
        requireStatus(CampaignStatus.DRAFT);
        this.requirement = requirement == null
                ? new Requirement(UUID.randomUUID(), mandatoryHashtags, publicationSchedule, brandGuidelines, null)
                : new Requirement(requirement.id(), mandatoryHashtags, publicationSchedule, brandGuidelines,
                        requirement.audit());
    }

    /** Giu nguyen row cua dinh dang da co (unique campaign_id + format), chi them/bot phan khac. */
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

    /** Tong ty trong cac moc khong vuot 100% (BR-7.1). */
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

    /** CF1: du cau hinh bat buoc + it nhat 1 dinh dang noi dung moi sang tuyen KOC (BR-1.2, BR-1.3). */
    public void submitForRecruitment() {
        requireStatus(CampaignStatus.DRAFT);
        List<String> missing = new ArrayList<>();
        if (isBlank(details.objective())) missing.add("objective");
        if (details.budget() == null) missing.add("budget");
        if (details.requiredKocQty() == null) missing.add("requiredKocQty");
        if (details.paymentModel() == null) missing.add("paymentModel");
        if (details.startDate() == null) missing.add("startDate");
        if (details.endDate() == null) missing.add("endDate");
        if (details.platforms() == null || details.platforms().isEmpty()) missing.add("targetPlatforms");
        if (contentFormats.isEmpty()) missing.add("contentFormats");
        if (!missing.isEmpty()) {
            throw new DomainRuleViolationException("Campaign is missing required configuration: " + missing);
        }
        this.status = CampaignStatus.READY_TO_RECRUIT;
    }

    /** Chay campaign khi da co it nhat 1 KOC chinh thuc -- da xac nhan dieu khoan (BR-10.1). */
    public void activate(boolean hasOfficialKoc) {
        requireStatus(CampaignStatus.READY_TO_RECRUIT);
        if (!hasOfficialKoc) {
            throw new DomainRuleViolationException("Campaign needs at least one KOC with a confirmed agreement");
        }
        this.status = CampaignStatus.ACTIVE;
    }

    /** ACTIVE → COMPLETED, ghi mốc hoàn thành (grace chốt KPI tính từ đây). */
    public void complete(Instant now) {
        requireStatus(CampaignStatus.ACTIVE);
        this.status = CampaignStatus.COMPLETED;
        this.completedAt = Objects.requireNonNull(now, "now");
    }

    public void cancel() {
        if (isFinished()) {
            throw new DomainRuleViolationException("Campaign is already " + status.code());
        }
        if (status == CampaignStatus.ACTIVE) {
            throw new DomainRuleViolationException("Cannot cancel an active campaign with KOC already onboarded");
        }
        this.status = CampaignStatus.CANCELLED;
    }

    public static final int STOP_REASON_MIN = 5;
    public static final int STOP_REASON_MAX = 500;

    /**
     * Business dung campaign dang chay truoc lich (ACTIVE → CANCELLED), bat buoc ly do 5..500 ky tu. KOC duoc tra theo
     * phan nhiem vu da DONE (payment-service); task chua xong khong lam tiep duoc nua.
     */
    public void stop(String reason) {
        requireStatus(CampaignStatus.ACTIVE);
        String r = reason == null ? "" : reason.trim();
        if (r.length() < STOP_REASON_MIN || r.length() > STOP_REASON_MAX) {
            throw new DomainRuleViolationException("Lý do dừng chiến dịch phải dài " + STOP_REASON_MIN + "–"
                    + STOP_REASON_MAX + " ký tự");
        }
        this.stopReason = r;
        this.status = CampaignStatus.CANCELLED;
    }

    /**
     * BR-1.4: sau khi mở tuyển (READY_TO_RECRUIT) hoặc đang chạy (ACTIVE), ngân sách chỉ đổi qua đây và luôn kèm log.
     * Campaign có thù lao tối thiểu: ngân sách mới vẫn ≥ số KOC × mức tối thiểu. Các rule cần dữ liệu ngoài aggregate
     * (tổng thù lao KOC đã nhận lời, đã nạp tiền) kiểm ở CampaignService.
     */
    public BudgetChange changeBudget(BigDecimal newBudget, String reason) {
        if (status != CampaignStatus.READY_TO_RECRUIT && status != CampaignStatus.ACTIVE) {
            throw new DomainRuleViolationException("Chỉ đổi ngân sách khi chiến dịch đang tuyển KOC hoặc đang chạy"
                    + " (trạng thái hiện tại " + status.code() + ")");
        }
        if (newBudget == null || newBudget.signum() < 0) {
            throw new DomainRuleViolationException("Budget must be >= 0");
        }
        if (isBlank(reason)) {
            throw new DomainRuleViolationException("Reason is required when changing budget of a started campaign");
        }
        BigDecimal old = details.budget();
        if (old != null && old.compareTo(newBudget) == 0) {
            throw new DomainRuleViolationException("Ngân sách mới phải khác ngân sách hiện tại");
        }
        CampaignDetails changed = details.withBudget(newBudget);
        requireMinBudget(changed);
        this.details = changed;
        return new BudgetChange(UUID.randomUUID(), id, old, newBudget, reason.trim(), null);
    }

    /**
     * Chỉ mời / nhận lời mời KOC khi campaign đang tuyển (READY_TO_RECRUIT). Đã bắt đầu (ACTIVE) thì không thêm KOC:
     * lời mời chưa trả lời bị huỷ lúc start.
     */
    public boolean isRecruiting() {
        return status == CampaignStatus.READY_TO_RECRUIT;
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

    public String getCode() {
        return code;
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

    public List<String> getTargetPlatforms() {
        return details.platforms();
    }

    public List<Kpi> getKpis() {
        return kpis;
    }

    public List<Milestone> getMilestones() {
        return milestones;
    }

    public String getStopReason() {
        return stopReason;
    }

    public Long getMinFeePerKoc() {
        return minFeePerKoc;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }

    public AuditInfo getAudit() {
        return audit;
    }
}