package com.coreflows.campaign.core.domain.model;

import com.coreflows.campaign.core.domain.exception.DomainRuleViolationException;

import java.math.BigDecimal;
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
    private final AuditInfo audit;

    public static final int MAX_SCORE = 10;
    public static final BigDecimal FULL_WEIGHT = BigDecimal.valueOf(100);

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

    public static Task create(UUID workspaceId, String title, String description, Instant deadline) {
        return create(workspaceId, title, description, deadline, null);
    }

    /** {@code weightPercent} null với campaign trả giá cố định. */
    public static Task create(UUID workspaceId, String title, String description, Instant deadline,
                              BigDecimal weightPercent) {
        return new Task(UUID.randomUUID(), workspaceId, title, description, deadline, TaskStatus.PENDING,
                weightPercent == null ? null : validWeight(weightPercent), null, null);
    }

    public static Task restore(UUID id, UUID workspaceId, String title, String description, Instant deadline,
                               TaskStatus status, AuditInfo audit) {
        return restore(id, workspaceId, title, description, deadline, status, null, null, audit);
    }

    public static Task restore(UUID id, UUID workspaceId, String title, String description, Instant deadline,
                               TaskStatus status, BigDecimal weightPercent, Integer score, AuditInfo audit) {
        return new Task(id, workspaceId, title, description, deadline, status, weightPercent, score, audit);
    }

    /** Business sửa tiêu đề, mô tả, hạn chót — chỉ khi KOC chưa bắt đầu (PENDING). */
    public void edit(String newTitle, String newDescription, Instant newDeadline) {
        requireNotStarted();
        this.title = requireTitle(newTitle);
        this.description = newDescription;
        this.deadline = Objects.requireNonNull(newDeadline, "deadline");
    }

    /** Chỉ sửa/xoá được nhiệm vụ KOC chưa bắt đầu. */
    public void requireNotStarted() {
        if (status != TaskStatus.PENDING) {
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
        if (status != TaskStatus.PENDING && weightPercent != null && weight.compareTo(weightPercent) < 0) {
            throw new DomainRuleViolationException(
                    "Nhiệm vụ KOC đã bắt đầu chỉ được tăng tỷ lệ %, không được giảm (hiện " + weightPercent.stripTrailingZeros().toPlainString() + "%)");
        }
        this.weightPercent = weight;
    }

    /** Business chấm điểm (số nguyên 0–10) cho task đã DONE; chấm lại được tới khi chốt điểm. */
    public void score(int newScore) {
        if (status != TaskStatus.DONE) {
            throw new DomainRuleViolationException("Chỉ chấm điểm được task đã hoàn thành");
        }
        if (newScore < 0 || newScore > MAX_SCORE) {
            throw new DomainRuleViolationException("Điểm phải là số nguyên từ 0 đến " + MAX_SCORE);
        }
        this.score = newScore;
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
        status = TaskStatus.IN_PROGRESS;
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
        this.status = TaskStatus.OVERDUE;
        return true;
    }

    private void transition(TaskStatus to, TaskStatus... allowedFrom) {
        if (!EnumSet.of(allowedFrom[0], allowedFrom).contains(status)) {
            throw new DomainRuleViolationException("Task cannot go from " + status.code() + " to " + to.code());
        }
        this.status = to;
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

    public AuditInfo getAudit() {
        return audit;
    }
}
