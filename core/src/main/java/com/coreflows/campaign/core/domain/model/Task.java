package com.coreflows.campaign.core.domain.model;

import com.coreflows.campaign.core.domain.exception.DomainRuleViolationException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Nhiệm vụ của KOC trong workspace. State Machine 2:
 * pending → in_progress → submitted → done; submitted → in_progress khi bị yêu cầu sửa;
 * chưa nộp (pending / in_progress) mà quá deadline → overdue (BR-5.3), overdue → submitted khi KOC nộp trễ.
 * Đã submitted thì không bị overdue: KOC đã nộp đúng hạn, đang chờ Business duyệt (thứ tự SM2: DONE > SUBMITTED > OVERDUE).
 * <p>Mô hình chi trả theo task ({@link PaymentModel#TASK_WEIGHTED}): {@code weightPercent} là tỷ lệ % thù lao
 * của task, {@code score} là điểm 0–10 Business chấm sau khi task DONE.
 * <p>Task có mục tiêu KPI ({@link #hasKpi()}: lượt xem và/hoặc lượt like) thay điểm bằng {@code achievedPercent}
 * 0–100: content-service báo số liệu thực tế tại mốc đăng + 7 ngày ({@link #recordKpiResult}), Business chỉnh tay
 * được ({@link #overrideAchievedPercent}) trước khi chốt điểm.
 */
public class Task {

    private static final Set<TaskStatus> CAN_GO_OVERDUE = EnumSet.of(TaskStatus.PENDING, TaskStatus.IN_PROGRESS);

    private final UUID id;
    private final UUID workspaceId;
    private String title;
    private String description;
    private Instant deadline;
    private TaskStatus status;
    private BigDecimal weightPercent;
    private Integer score;
    private Long kpiTargetViews;
    private Long kpiTargetLikes;
    private Long kpiActualViews;
    private Long kpiActualLikes;
    private Instant kpiMeasuredAt;
    private BigDecimal achievedPercent;
    private boolean achievedPercentOverridden;
    private String achievedPercentReason;
    /** Trạng thái ngay trước khi bị gắn cờ OVERDUE; null = không quá hạn hoặc dữ liệu cũ (coi như IN_PROGRESS). */
    private TaskStatus statusBeforeOverdue;
    private final AuditInfo audit;

    public static final int MAX_SCORE = 10;
    public static final BigDecimal FULL_WEIGHT = BigDecimal.valueOf(100);
    public static final BigDecimal FULL_ACHIEVEMENT = BigDecimal.valueOf(100);
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    public static final int REASON_MIN_LENGTH = 5;
    public static final int REASON_MAX_LENGTH = 500;
    /** Lý do hệ thống ghi khi tự tính 0% cho task KPI không có số đo lúc chiến dịch kết thúc. */
    public static final String UNMEASURED_SETTLE_REASON = "Không có số đo khi chiến dịch kết thúc";

    /** Mục tiêu + kết quả KPI lưu trong DB (dùng khi restore). {@link #NONE}: task không có KPI. */
    public record Kpi(Long targetViews, Long targetLikes, Long actualViews, Long actualLikes, Instant measuredAt,
                      BigDecimal achievedPercent, boolean achievedPercentOverridden, String achievedPercentReason) {
        public static final Kpi NONE = new Kpi(null, null, null, null, null, null, false, null);

        public Kpi(Long targetViews, Long targetLikes, Long actualViews, Long actualLikes, Instant measuredAt,
                   BigDecimal achievedPercent, boolean achievedPercentOverridden) {
            this(targetViews, targetLikes, actualViews, actualLikes, measuredAt, achievedPercent,
                    achievedPercentOverridden, null);
        }

        public static Kpi targets(Long views, Long likes) {
            return new Kpi(views, likes, null, null, null, null, false, null);
        }
    }

    private Task(UUID id, UUID workspaceId, String title, String description, Instant deadline, TaskStatus status,
                 BigDecimal weightPercent, Integer score, AuditInfo audit) {
        this.id = Objects.requireNonNull(id, "id");
        this.workspaceId = Objects.requireNonNull(workspaceId, "workspaceId");
        this.title = requireTitle(title);
        this.description = description;
        this.deadline = deadline;
        this.status = Objects.requireNonNull(status, "status");
        this.weightPercent = weightPercent;
        this.score = score;
        this.audit = audit;
    }

    private Task withKpi(Kpi kpi) {
        Kpi k = kpi == null ? Kpi.NONE : kpi;
        this.kpiTargetViews = k.targetViews();
        this.kpiTargetLikes = k.targetLikes();
        this.kpiActualViews = k.actualViews();
        this.kpiActualLikes = k.actualLikes();
        this.kpiMeasuredAt = k.measuredAt();
        this.achievedPercent = k.achievedPercent();
        this.achievedPercentOverridden = k.achievedPercentOverridden();
        this.achievedPercentReason = k.achievedPercentReason();
        return this;
    }

    public static Task create(UUID workspaceId, String title, String description, Instant deadline) {
        return create(workspaceId, title, description, deadline, null);
    }

    /** {@code weightPercent} null với campaign trả giá cố định. */
    public static Task create(UUID workspaceId, String title, String description, Instant deadline,
                              BigDecimal weightPercent) {
        return new Task(UUID.randomUUID(), workspaceId, title, description, deadline, TaskStatus.PENDING,
                weightPercent == null ? null : validWeight(weightPercent), null, null);
    }

    /** Kèm mục tiêu KPI (mỗi chỉ số null = không đặt, hoặc &gt; 0). Cả hai null = chấm điểm tay như cũ. */
    public static Task create(UUID workspaceId, String title, String description, Instant deadline,
                              BigDecimal weightPercent, Long kpiTargetViews, Long kpiTargetLikes) {
        return create(workspaceId, title, description, deadline, weightPercent)
                .withKpi(Kpi.targets(validTarget(kpiTargetViews, "lượt xem"), validTarget(kpiTargetLikes, "lượt like")));
    }

    public static Task restore(UUID id, UUID workspaceId, String title, String description, Instant deadline,
                               TaskStatus status, AuditInfo audit) {
        return restore(id, workspaceId, title, description, deadline, status, null, null, audit);
    }

    public static Task restore(UUID id, UUID workspaceId, String title, String description, Instant deadline,
                               TaskStatus status, BigDecimal weightPercent, Integer score, AuditInfo audit) {
        return new Task(id, workspaceId, title, description, deadline, status, weightPercent, score, audit);
    }

    public static Task restore(UUID id, UUID workspaceId, String title, String description, Instant deadline,
                               TaskStatus status, BigDecimal weightPercent, Integer score, Kpi kpi, AuditInfo audit) {
        return new Task(id, workspaceId, title, description, deadline, status, weightPercent, score, audit).withKpi(kpi);
    }

    /** {@code statusBeforeOverdue}: chỉ giữ khi task đang OVERDUE (trạng thái khác thì bỏ qua). */
    public static Task restore(UUID id, UUID workspaceId, String title, String description, Instant deadline,
                               TaskStatus status, TaskStatus statusBeforeOverdue, BigDecimal weightPercent,
                               Integer score, Kpi kpi, AuditInfo audit) {
        Task t = restore(id, workspaceId, title, description, deadline, status, weightPercent, score, kpi, audit);
        t.statusBeforeOverdue = status == TaskStatus.OVERDUE ? statusBeforeOverdue : null;
        return t;
    }

    /**
     * Business sửa tiêu đề, mô tả, hạn chót — chỉ khi KOC chưa bắt đầu ({@link #isNotStarted()}).
     * Task quá hạn khi còn PENDING mà được dời hạn sang tương lai thì trở về PENDING.
     */
    public void edit(String newTitle, String newDescription, Instant newDeadline, Instant now) {
        requireNotStarted();
        this.title = requireTitle(newTitle);
        this.description = newDescription;
        this.deadline = Objects.requireNonNull(newDeadline, "deadline");
        if (status == TaskStatus.OVERDUE && newDeadline.isAfter(Objects.requireNonNull(now, "now"))) {
            this.status = TaskStatus.PENDING;
            this.statusBeforeOverdue = null;
        }
    }

    /**
     * KOC chưa bắt đầu: PENDING, hoặc OVERDUE mà trước khi quá hạn vẫn PENDING (KOC chưa từng bắt đầu).
     * OVERDUE từ IN_PROGRESS hoặc dữ liệu cũ không rõ nguồn gốc → coi như đã bắt đầu.
     */
    public boolean isNotStarted() {
        return status == TaskStatus.PENDING
                || (status == TaskStatus.OVERDUE && statusBeforeOverdue == TaskStatus.PENDING);
    }

    /** Chỉ sửa/xoá được nhiệm vụ KOC chưa bắt đầu. */
    public void requireNotStarted() {
        if (!isNotStarted()) {
            throw new DomainRuleViolationException("Chỉ sửa hoặc xoá được nhiệm vụ KOC chưa bắt đầu");
        }
    }

    /**
     * Đổi tỷ lệ % (service kiểm tổng các task ≤ 100% và workspace chưa chốt điểm).
     *
     * <p>Task KOC đã bắt đầu (khác PENDING) chỉ được TĂNG tỷ lệ: tổng luôn ≤ 100% nên tăng chỉ làm KOC nhận thêm,
     * còn giảm thì Business có thể dồn % khỏi task KOC làm tốt sau khi đã chấm điểm để trả ít hơn. Vẫn cho tăng
     * để bù tổng lên đủ 100% khi mọi task đã DONE (nếu không, workspace không bao giờ chốt được).
     */
    public void changeWeight(BigDecimal newWeight) {
        BigDecimal weight = validWeight(newWeight);
        if (!isNotStarted() && weightPercent != null && weight.compareTo(weightPercent) < 0) {
            throw new DomainRuleViolationException(
                    "Nhiệm vụ KOC đã bắt đầu chỉ được tăng tỷ lệ %, không được giảm (hiện " + weightPercent.stripTrailingZeros().toPlainString() + "%)");
        }
        this.weightPercent = weight;
    }

    /** Business chấm điểm (số nguyên 0–10) cho task đã DONE; chấm lại được tới khi chốt điểm. */
    public void score(int newScore) {
        if (hasKpi()) {
            throw new DomainRuleViolationException("Nhiệm vụ theo KPI: chỉnh % đạt thay vì chấm điểm");
        }
        if (status != TaskStatus.DONE) {
            throw new DomainRuleViolationException("Chỉ chấm điểm được task đã hoàn thành");
        }
        if (newScore < 0 || newScore > MAX_SCORE) {
            throw new DomainRuleViolationException("Điểm phải là số nguyên từ 0 đến " + MAX_SCORE);
        }
        this.score = newScore;
    }

    /** Có mục tiêu KPI (lượt xem và/hoặc lượt like) → trả theo % đạt thay vì điểm. */
    public boolean hasKpi() {
        return kpiTargetViews != null || kpiTargetLikes != null;
    }

    /** Đổi mục tiêu KPI — cùng luật sửa task: chỉ khi KOC chưa bắt đầu (PENDING). */
    public void changeKpiTargets(Long views, Long likes) {
        requireNotStarted();
        Long v = validTarget(views, "lượt xem");
        Long l = validTarget(likes, "lượt like");
        this.kpiTargetViews = v;
        this.kpiTargetLikes = l;
        // Task chưa bắt đầu thì chưa có bài đăng nên chưa có số đo; xoá cho chắc để % đạt luôn khớp mục tiêu hiện tại.
        this.kpiActualViews = null;
        this.kpiActualLikes = null;
        this.kpiMeasuredAt = null;
        this.achievedPercent = null;
        this.achievedPercentOverridden = false;
        this.achievedPercentReason = null;
    }

    /**
     * Số liệu thực tế tại mốc đăng + 7 ngày (content-service báo). Gọi lại thì ghi đè số liệu (idempotent).
     * % đạt chỉ tự cập nhật khi Business chưa chỉnh tay, hoặc đã chỉnh tay không lý do mà giờ thấp hơn số đo mới.
     */
    public void recordKpiResult(long views, long likes, Instant measuredAt) {
        if (!hasKpi()) {
            throw new DomainRuleViolationException("Nhiệm vụ không có mục tiêu KPI");
        }
        if (views < 0 || likes < 0) {
            throw new DomainRuleViolationException("Lượt xem / lượt like không được âm");
        }
        this.kpiActualViews = views;
        this.kpiActualLikes = likes;
        this.kpiMeasuredAt = Objects.requireNonNull(measuredAt, "measuredAt");
        BigDecimal computed = computeAchievedPercent(kpiTargetViews, kpiTargetLikes, views, likes);
        // Đã chỉnh tay không kèm lý do (lúc đó ≥ số đo) mà số đo mới cao hơn → chỉnh tay đó thành "hạ thấp không lý do":
        // bỏ chỉnh tay, về % theo số đo (KOC không bị trả thấp hơn số đo khi Business chưa giải thích).
        boolean overrideNowBelowWithoutReason = achievedPercentOverridden && achievedPercentReason == null
                && achievedPercent != null && achievedPercent.compareTo(computed) < 0;
        if (!achievedPercentOverridden || overrideNowBelowWithoutReason) {
            this.achievedPercent = computed;
            this.achievedPercentOverridden = false;
            this.achievedPercentReason = null; // % theo số đo, không còn là 0% hệ thống tự gán
        }
    }

    /**
     * Business chỉnh tay % đạt (0–100, tối đa 2 chữ số thập phân) cho task KPI đã DONE.
     * <p>Thấp hơn % tự tính từ số đo, hoặc chưa có số đo → bắt buộc {@code reason} (trim, 5–500 ký tự).
     * Bằng hoặc cao hơn số đo thì tuỳ chọn (có nhập vẫn kiểm độ dài). Mỗi lần chỉnh ghi đè lý do cũ.
     */
    public void overrideAchievedPercent(BigDecimal percent, String reason) {
        if (!hasKpi()) {
            throw new DomainRuleViolationException("Nhiệm vụ không có mục tiêu KPI — chấm điểm thay vì chỉnh % đạt");
        }
        if (status != TaskStatus.DONE) {
            throw new DomainRuleViolationException("Chỉ chỉnh % đạt được task đã hoàn thành");
        }
        if (percent == null || percent.signum() < 0 || percent.compareTo(FULL_ACHIEVEMENT) > 0) {
            throw new DomainRuleViolationException("% đạt phải từ 0 đến 100");
        }
        if (percent.stripTrailingZeros().scale() > 2) {
            throw new DomainRuleViolationException("% đạt tối đa 2 chữ số thập phân");
        }
        BigDecimal value = percent.setScale(2, RoundingMode.UNNECESSARY);
        String trimmed = reason == null || reason.isBlank() ? null : reason.trim();
        BigDecimal measured = measuredPercent();
        if (trimmed == null && (measured == null || value.compareTo(measured) < 0)) {
            throw new DomainRuleViolationException(measured == null
                    ? "Chưa có số đo KPI — nhập lý do khi chỉnh % đạt"
                    : "% đạt thấp hơn số đo (" + measured.stripTrailingZeros().toPlainString() + "%) — nhập lý do");
        }
        if (trimmed != null && (trimmed.length() < REASON_MIN_LENGTH || trimmed.length() > REASON_MAX_LENGTH)) {
            throw new DomainRuleViolationException(
                    "Lý do phải từ " + REASON_MIN_LENGTH + " đến " + REASON_MAX_LENGTH + " ký tự");
        }
        this.achievedPercent = value;
        this.achievedPercentOverridden = true;
        this.achievedPercentReason = trimmed;
    }

    /** % tự tính từ số đo đã ghi nhận (không phụ thuộc chỉnh tay); null = chưa có số đo. */
    public BigDecimal measuredPercent() {
        if (!hasKpi() || kpiActualViews == null || kpiActualLikes == null) {
            return null;
        }
        return computeAchievedPercent(kpiTargetViews, kpiTargetLikes, kpiActualViews, kpiActualLikes);
    }

    /**
     * Task KPI đã DONE mà không bao giờ có số đo (chiến dịch đã kết thúc): tính 0% đạt để chốt được.
     * Không phải chỉnh tay. Trả true khi có đổi.
     */
    public boolean settleUnmeasuredKpi() {
        if (status != TaskStatus.DONE || !hasKpi() || achievedPercent != null) {
            return false;
        }
        this.achievedPercent = BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY);
        this.achievedPercentOverridden = false;
        this.achievedPercentReason = UNMEASURED_SETTLE_REASON;
        return true;
    }

    /**
     * Trung bình cộng trên các chỉ số CÓ mục tiêu của min(100, thực tế × 100 / mục tiêu), làm tròn xuống 2 chữ số.
     * Tính chính xác bằng phân số rồi mới chia một lần, để không lệch do làm tròn từng chỉ số.
     */
    public static BigDecimal computeAchievedPercent(Long targetViews, Long targetLikes, long actualViews, long actualLikes) {
        BigDecimal numerator = BigDecimal.ZERO;
        BigDecimal denominator = BigDecimal.ONE;
        int metrics = 0;
        long[][] pairs = {
                {targetViews == null ? 0 : targetViews, actualViews},
                {targetLikes == null ? 0 : targetLikes, actualLikes}};
        for (long[] p : pairs) {
            if (p[0] <= 0) continue;
            BigDecimal target = BigDecimal.valueOf(p[0]);
            BigDecimal capped = BigDecimal.valueOf(Math.min(p[1], p[0])).multiply(HUNDRED);
            // a/b + c/d = (a·d + c·b) / (b·d)
            numerator = numerator.multiply(target).add(capped.multiply(denominator));
            denominator = denominator.multiply(target);
            metrics++;
        }
        if (metrics == 0) {
            throw new DomainRuleViolationException("Nhiệm vụ không có mục tiêu KPI");
        }
        return numerator.divide(denominator.multiply(BigDecimal.valueOf(metrics)), 2, RoundingMode.DOWN);
    }

    private static Long validTarget(Long target, String label) {
        if (target != null && target <= 0) {
            throw new DomainRuleViolationException("Mục tiêu " + label + " phải lớn hơn 0 (để trống nếu không đặt)");
        }
        return target;
    }

    public static BigDecimal validWeight(BigDecimal weight) {
        if (weight == null || weight.signum() <= 0 || weight.compareTo(FULL_WEIGHT) > 0) {
            throw new DomainRuleViolationException("Tỷ lệ của task phải lớn hơn 0% và không quá 100%");
        }
        BigDecimal normalized = weight.stripTrailingZeros();
        if (normalized.scale() > 2) {
            throw new DomainRuleViolationException("Tỷ lệ của task tối đa 2 chữ số thập phân");
        }
        return normalized.setScale(2);
    }

    /** KOC bắt đầu làm. */
    public void start() {
        transition(TaskStatus.IN_PROGRESS, TaskStatus.PENDING);
    }

    /** KOC nộp — kể cả nộp trễ khi đã overdue. */
    public void submit() {
        transition(TaskStatus.SUBMITTED, TaskStatus.IN_PROGRESS, TaskStatus.OVERDUE);
    }

    /**
     * Business yêu cầu làm lại, giữ hạn hiện tại. Hạn đã qua thì phải đặt hạn nộp lại mới ({@link #reopenForRevision}),
     * nếu không task về IN_PROGRESS với hạn cũ và bị job gắn cờ quá hạn ngay dù KOC đã nộp đúng hạn.
     */
    public void requestRevision(Instant now) {
        if (deadline != null && now.isAfter(deadline)) {
            throw new DomainRuleViolationException("Hạn nhiệm vụ đã qua — đặt hạn nộp lại mới khi yêu cầu sửa");
        }
        transition(TaskStatus.IN_PROGRESS, TaskStatus.SUBMITTED);
    }

    public void reopenForRevision(Instant newDeadline, Instant now) {
        if (newDeadline == null || !newDeadline.isAfter(now)
                || (deadline != null && !newDeadline.isAfter(deadline))) {
            throw new DomainRuleViolationException("Hạn nộp lại phải sau thời điểm hiện tại và hạn đang áp dụng");
        }
        transition(TaskStatus.IN_PROGRESS, TaskStatus.SUBMITTED, TaskStatus.OVERDUE, TaskStatus.IN_PROGRESS);
        deadline = newDeadline;
    }

    public void extendOverdue(Instant newDeadline, Instant now) {
        if (status != TaskStatus.OVERDUE || deadline == null || !deadline.isBefore(now)
                || newDeadline == null || !newDeadline.isAfter(now) || !newDeadline.isAfter(deadline)) {
            throw new DomainRuleViolationException("Chỉ được gia hạn nhiệm vụ quá hạn với hạn mới trong tương lai");
        }
        deadline = newDeadline;
        // Giữ như cũ: gia hạn → IN_PROGRESS (kể cả task quá hạn từ PENDING). Muốn task về PENDING thì sửa task
        // với hạn mới trong tương lai (edit).
        status = TaskStatus.IN_PROGRESS;
        statusBeforeOverdue = null;
    }

    /** Business xác nhận hoàn thành (bài đăng hợp lệ — BR-4.3). */
    public void complete() {
        transition(TaskStatus.DONE, TaskStatus.SUBMITTED);
    }

    /** Reconcile only after the application verifies the latest draft was approved. */
    public void completeApprovedDraft() {
        if (status == TaskStatus.DONE) return;
        transition(TaskStatus.DONE, TaskStatus.PENDING, TaskStatus.IN_PROGRESS, TaskStatus.SUBMITTED, TaskStatus.OVERDUE);
    }

    /** Job hệ thống gắn cờ quá hạn (BR-5.3) — chỉ task chưa nộp; task đang chờ duyệt (SUBMITTED) giữ nguyên. */
    public boolean markOverdueIfLate(Instant now) {
        if (deadline == null || !now.isAfter(deadline) || !CAN_GO_OVERDUE.contains(status)) {
            return false;
        }
        this.statusBeforeOverdue = status;
        this.status = TaskStatus.OVERDUE;
        return true;
    }

    private void transition(TaskStatus to, TaskStatus... allowedFrom) {
        if (!EnumSet.of(allowedFrom[0], allowedFrom).contains(status)) {
            throw new DomainRuleViolationException("Task cannot go from " + status.code() + " to " + to.code());
        }
        this.status = to;
        this.statusBeforeOverdue = null;
    }

    private static String requireTitle(String title) {
        if (title == null || title.isBlank()) {
            throw new DomainRuleViolationException("Task title is required");
        }
        return title.trim();
    }

    public UUID getId() {
        return id;
    }

    public UUID getWorkspaceId() {
        return workspaceId;
    }

    public String getTitle() {
        return title;
    }

    public String getDescription() {
        return description;
    }

    public Instant getDeadline() {
        return deadline;
    }

    public TaskStatus getStatus() {
        return status;
    }

    public BigDecimal getWeightPercent() {
        return weightPercent;
    }

    public Integer getScore() {
        return score;
    }

    public Long getKpiTargetViews() {
        return kpiTargetViews;
    }

    public Long getKpiTargetLikes() {
        return kpiTargetLikes;
    }

    public Long getKpiActualViews() {
        return kpiActualViews;
    }

    public Long getKpiActualLikes() {
        return kpiActualLikes;
    }

    public Instant getKpiMeasuredAt() {
        return kpiMeasuredAt;
    }

    public BigDecimal getAchievedPercent() {
        return achievedPercent;
    }

    public boolean isAchievedPercentOverridden() {
        return achievedPercentOverridden;
    }

    public String getAchievedPercentReason() {
        return achievedPercentReason;
    }

    public TaskStatus getStatusBeforeOverdue() {
        return statusBeforeOverdue;
    }

    /** Task DONE nhưng chưa có kết quả để tính tiền: KPI → chưa có % đạt; không KPI → chưa chấm điểm. */
    public boolean isUnrated() {
        return status == TaskStatus.DONE && (hasKpi() ? achievedPercent == null : score == null);
    }

    public AuditInfo getAudit() {
        return audit;
    }
}
