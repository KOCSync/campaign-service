package com.coreflows.campaign.core.domain.model;

import com.coreflows.campaign.core.domain.exception.DomainRuleViolationException;

import java.time.Instant;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Nhiệm vụ của KOC trong workspace. State Machine 2:
 * pending → in_progress → submitted → done; submitted → in_progress khi bị yêu cầu sửa;
 * chưa done mà quá deadline → overdue (BR-5.3), overdue → submitted khi KOC nộp trễ.
 */
public class Task {

    private static final Set<TaskStatus> CAN_GO_OVERDUE =
            EnumSet.of(TaskStatus.PENDING, TaskStatus.IN_PROGRESS, TaskStatus.SUBMITTED);

    private final UUID id;
    private final UUID workspaceId;
    private String title;
    private String description;
    private Instant deadline;
    private TaskStatus status;
    private final AuditInfo audit;

    private Task(UUID id, UUID workspaceId, String title, String description, Instant deadline, TaskStatus status,
                 AuditInfo audit) {
        this.id = Objects.requireNonNull(id, "id");
        this.workspaceId = Objects.requireNonNull(workspaceId, "workspaceId");
        this.title = requireTitle(title);
        this.description = description;
        this.deadline = deadline;
        this.status = Objects.requireNonNull(status, "status");
        this.audit = audit;
    }

    public static Task create(UUID workspaceId, String title, String description, Instant deadline) {
        return new Task(UUID.randomUUID(), workspaceId, title, description, deadline, TaskStatus.PENDING, null);
    }

    public static Task restore(UUID id, UUID workspaceId, String title, String description, Instant deadline,
                               TaskStatus status, AuditInfo audit) {
        return new Task(id, workspaceId, title, description, deadline, status, audit);
    }

    /** KOC bắt đầu làm. */
    public void start() {
        transition(TaskStatus.IN_PROGRESS, TaskStatus.PENDING);
    }

    /** KOC nộp — kể cả nộp trễ khi đã overdue. */
    public void submit() {
        transition(TaskStatus.SUBMITTED, TaskStatus.IN_PROGRESS, TaskStatus.OVERDUE);
    }

    /** Business yêu cầu làm lại. */
    public void requestRevision() {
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

    /** Job hệ thống gắn cờ quá hạn (BR-5.3). */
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

    public AuditInfo getAudit() {
        return audit;
    }
}
