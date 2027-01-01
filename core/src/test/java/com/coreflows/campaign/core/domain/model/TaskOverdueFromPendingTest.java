package com.coreflows.campaign.core.domain.model;

import com.coreflows.campaign.core.domain.exception.DomainRuleViolationException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Rule 18: task quá hạn khi KOC chưa từng bắt đầu (OVERDUE từ PENDING) sửa/xoá được như PENDING. */
class TaskOverdueFromPendingTest {

    private static final Instant NOW = Instant.parse("2027-01-01T10:00:00Z");
    private static final Instant DEADLINE = NOW.minusSeconds(60);

    private static Task pending() {
        return Task.create(UUID.randomUUID(), "Video", null, DEADLINE, new BigDecimal("40"), 1000L, null);
    }

    private static Task overdueFromPending() {
        Task t = pending();
        assertThat(t.markOverdueIfLate(NOW)).isTrue();
        return t;
    }

    private static Task overdueFromInProgress() {
        Task t = pending();
        t.start();
        assertThat(t.markOverdueIfLate(NOW)).isTrue();
        return t;
    }

    @Test
    void markOverdueRemembersPreviousStatus() {
        assertThat(overdueFromPending().getStatusBeforeOverdue()).isEqualTo(TaskStatus.PENDING);
        assertThat(overdueFromInProgress().getStatusBeforeOverdue()).isEqualTo(TaskStatus.IN_PROGRESS);
        assertThat(pending().getStatusBeforeOverdue()).isNull();
    }

    @Test
    void notStartedOnlyForPendingAndOverdueFromPending() {
        assertThat(pending().isNotStarted()).isTrue();
        assertThat(overdueFromPending().isNotStarted()).isTrue();
        assertThat(overdueFromInProgress().isNotStarted()).isFalse();
        Task inProgress = pending();
        inProgress.start();
        assertThat(inProgress.isNotStarted()).isFalse();
    }

    @Test
    void legacyOverdueWithoutOriginCountsAsStarted() {
        Task legacy = Task.restore(UUID.randomUUID(), UUID.randomUUID(), "V", null, DEADLINE, TaskStatus.OVERDUE,
                null, BigDecimal.TEN, null, Task.Kpi.NONE, null);
        assertThat(legacy.isNotStarted()).isFalse();
        assertThatThrownBy(legacy::requireNotStarted).hasMessageContaining("chưa bắt đầu");
        assertThatThrownBy(() -> legacy.edit("X", null, NOW.plusSeconds(60), NOW))
                .isInstanceOf(DomainRuleViolationException.class);
    }

    @Test
    void restoreIgnoresOriginWhenNotOverdue() {
        Task t = Task.restore(UUID.randomUUID(), UUID.randomUUID(), "V", null, DEADLINE, TaskStatus.IN_PROGRESS,
                TaskStatus.PENDING, BigDecimal.TEN, null, Task.Kpi.NONE, null);
        assertThat(t.getStatusBeforeOverdue()).isNull();
        assertThat(t.isNotStarted()).isFalse();
        Task o = Task.restore(UUID.randomUUID(), UUID.randomUUID(), "V", null, DEADLINE, TaskStatus.OVERDUE,
                TaskStatus.PENDING, BigDecimal.TEN, null, Task.Kpi.NONE, null);
        assertThat(o.isNotStarted()).isTrue();
    }

    @Test
    void editWithFutureDeadlineReturnsToPending() {
        Task t = overdueFromPending();
        t.edit("  Video mới ", "mô tả", NOW.plusSeconds(3600), NOW);
        assertThat(t.getStatus()).isEqualTo(TaskStatus.PENDING);
        assertThat(t.getStatusBeforeOverdue()).isNull();
        assertThat(t.getTitle()).isEqualTo("Video mới");
        assertThat(t.getDeadline()).isEqualTo(NOW.plusSeconds(3600));
        // về PENDING thì KOC bắt đầu lại được
        t.start();
        assertThat(t.getStatus()).isEqualTo(TaskStatus.IN_PROGRESS);
    }

    @Test
    void editKeepingPastOrNowDeadlineStaysOverdue() {
        Task t = overdueFromPending();
        t.edit("Sửa tên", null, DEADLINE, NOW);
        assertThat(t.getStatus()).isEqualTo(TaskStatus.OVERDUE);
        assertThat(t.isNotStarted()).isTrue(); // vẫn sửa/xoá tiếp được
        t.edit("Sửa tên", null, NOW, NOW); // đúng thời điểm hiện tại = chưa phải tương lai
        assertThat(t.getStatus()).isEqualTo(TaskStatus.OVERDUE);
        t.edit("Sửa tên", null, NOW.plusNanos(1), NOW);
        assertThat(t.getStatus()).isEqualTo(TaskStatus.PENDING);
    }

    @Test
    void editPendingTaskDoesNotChangeStatus() {
        Task t = Task.create(UUID.randomUUID(), "V", null, NOW.plusSeconds(60), BigDecimal.TEN);
        t.edit("V2", null, NOW.plusSeconds(120), NOW);
        assertThat(t.getStatus()).isEqualTo(TaskStatus.PENDING);
    }

    @Test
    void overdueFromInProgressCannotBeEditedOrDeleted() {
        Task t = overdueFromInProgress();
        assertThatThrownBy(() -> t.edit("X", null, NOW.plusSeconds(60), NOW)).hasMessageContaining("chưa bắt đầu");
        assertThatThrownBy(t::requireNotStarted).hasMessageContaining("chưa bắt đầu");
        assertThatThrownBy(() -> t.changeKpiTargets(10L, null)).hasMessageContaining("chưa bắt đầu");
        assertThat(t.getStatus()).isEqualTo(TaskStatus.OVERDUE);
        assertThat(t.getTitle()).isEqualTo("Video");
    }

    @Test
    void overdueFromPendingAllowsKpiAndWeightDecrease() {
        Task t = overdueFromPending();
        t.changeKpiTargets(500L, 20L);
        assertThat(t.getKpiTargetViews()).isEqualTo(500L);
        t.changeWeight(new BigDecimal("10")); // giảm được như PENDING
        assertThat(t.getWeightPercent()).isEqualByComparingTo("10");

        Task started = overdueFromInProgress();
        assertThatThrownBy(() -> started.changeWeight(new BigDecimal("10"))).hasMessageContaining("chỉ được tăng");
    }

    @Test
    void leavingOverdueClearsOrigin() {
        Task submitted = overdueFromPending();
        submitted.submit(); // KOC nộp trễ
        assertThat(submitted.getStatus()).isEqualTo(TaskStatus.SUBMITTED);
        assertThat(submitted.getStatusBeforeOverdue()).isNull();
        assertThat(submitted.isNotStarted()).isFalse();

        Task extended = overdueFromPending();
        extended.extendOverdue(NOW.plusSeconds(3600), NOW); // gia hạn giữ như cũ → IN_PROGRESS
        assertThat(extended.getStatus()).isEqualTo(TaskStatus.IN_PROGRESS);
        assertThat(extended.getStatusBeforeOverdue()).isNull();
        assertThat(extended.isNotStarted()).isFalse();

        Task reconciled = overdueFromPending();
        reconciled.completeApprovedDraft();
        assertThat(reconciled.getStatusBeforeOverdue()).isNull();
    }

    @Test
    void reOverdueAfterExtendRemembersInProgress() {
        Task t = overdueFromPending();
        t.extendOverdue(NOW.plusSeconds(60), NOW);
        assertThat(t.markOverdueIfLate(NOW.plusSeconds(61))).isTrue();
        assertThat(t.getStatusBeforeOverdue()).isEqualTo(TaskStatus.IN_PROGRESS);
        assertThat(t.isNotStarted()).isFalse();
    }

    @Test
    void reOverdueAfterEditRemembersPendingAgain() {
        Task t = overdueFromPending();
        t.edit("V", null, NOW.plusSeconds(60), NOW);
        assertThat(t.markOverdueIfLate(NOW.plusSeconds(61))).isTrue();
        assertThat(t.getStatusBeforeOverdue()).isEqualTo(TaskStatus.PENDING);
        assertThat(t.isNotStarted()).isTrue();
    }

    @Test
    void kocCannotStartOverdueTask() {
        Task t = overdueFromPending();
        assertThatThrownBy(t::start).isInstanceOf(DomainRuleViolationException.class);
    }
}
