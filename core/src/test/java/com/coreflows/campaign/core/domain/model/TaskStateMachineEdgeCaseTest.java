package com.coreflows.campaign.core.domain.model;

import com.coreflows.campaign.core.domain.exception.DomainRuleViolationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Biên của State Machine 2 (Task): chuyển trạng thái sai, deadline đúng bằng now, tỷ lệ %, điểm 0–10. */
class TaskStateMachineEdgeCaseTest {

    private static final Instant NOW = Instant.parse("2026-12-08T10:00:00Z");
    private static final Instant DEADLINE = NOW.plusSeconds(3600);

    private static Task task(TaskStatus status) {
        return Task.restore(UUID.randomUUID(), UUID.randomUUID(), "Video", null, DEADLINE, status,
                new BigDecimal("40.00"), null, null);
    }

    // ---------------------------------------------------------------- chuyển trạng thái

    @ParameterizedTest
    @EnumSource(value = TaskStatus.class, names = "PENDING", mode = EnumSource.Mode.EXCLUDE)
    void startOnlyFromPending(TaskStatus from) {
        Task t = task(from);
        assertThatThrownBy(t::start).isInstanceOf(DomainRuleViolationException.class);
        assertThat(t.getStatus()).isEqualTo(from);
    }

    @ParameterizedTest
    @EnumSource(value = TaskStatus.class, names = {"PENDING", "SUBMITTED", "DONE"})
    void submitOnlyFromInProgressOrOverdue(TaskStatus from) {
        Task t = task(from);
        assertThatThrownBy(t::submit).isInstanceOf(DomainRuleViolationException.class);
        assertThat(t.getStatus()).isEqualTo(from);
    }

    @ParameterizedTest
    @EnumSource(value = TaskStatus.class, names = "SUBMITTED", mode = EnumSource.Mode.EXCLUDE)
    void completeOnlyFromSubmitted(TaskStatus from) {
        Task t = task(from);
        assertThatThrownBy(t::complete).isInstanceOf(DomainRuleViolationException.class);
        assertThat(t.getStatus()).isEqualTo(from);
    }

    @Test
    void lateSubmissionFromOverdueGoesToSubmittedThenDone() {
        Task t = task(TaskStatus.OVERDUE);
        t.submit();
        assertThat(t.getStatus()).isEqualTo(TaskStatus.SUBMITTED);
        t.complete();
        assertThat(t.getStatus()).isEqualTo(TaskStatus.DONE);
    }

    // ---------------------------------------------------------------- overdue (BR-5.3, B3)

    @Test
    void deadlineExactlyNowIsNotOverdueYet() {
        Task t = task(TaskStatus.PENDING);
        assertThat(t.markOverdueIfLate(DEADLINE)).isFalse();
        assertThat(t.getStatus()).isEqualTo(TaskStatus.PENDING);
        assertThat(t.markOverdueIfLate(DEADLINE.plusNanos(1))).isTrue();
        assertThat(t.getStatus()).isEqualTo(TaskStatus.OVERDUE);
    }

    @ParameterizedTest
    @EnumSource(value = TaskStatus.class, names = {"PENDING", "IN_PROGRESS"})
    void onlyUnsubmittedTasksGoOverdue(TaskStatus from) {
        Task t = task(from);
        assertThat(t.markOverdueIfLate(DEADLINE.plusSeconds(1))).isTrue();
        assertThat(t.getStatus()).isEqualTo(TaskStatus.OVERDUE);
    }

    @ParameterizedTest
    @EnumSource(value = TaskStatus.class, names = {"SUBMITTED", "DONE", "OVERDUE"})
    void submittedDoneOrAlreadyOverdueAreNeverFlagged(TaskStatus from) {
        Task t = task(from);
        assertThat(t.markOverdueIfLate(DEADLINE.plusSeconds(86_400))).isFalse();
        assertThat(t.getStatus()).isEqualTo(from);
    }

    @Test
    void taskWithoutDeadlineNeverGoesOverdue() {
        Task t = Task.create(UUID.randomUUID(), "Không hạn", null, null);
        assertThat(t.markOverdueIfLate(Instant.MAX)).isFalse();
        assertThat(t.getStatus()).isEqualTo(TaskStatus.PENDING);
    }

    // ---------------------------------------------------------------- yêu cầu sửa

    @Test
    void requestRevisionAtExactlyDeadlineIsStillAllowed() {
        Task t = task(TaskStatus.SUBMITTED);
        t.requestRevision(DEADLINE);
        assertThat(t.getStatus()).isEqualTo(TaskStatus.IN_PROGRESS);
        assertThat(t.getDeadline()).isEqualTo(DEADLINE);
    }

    @Test
    void requestRevisionOneNanoAfterDeadlineIsRejectedAndKeepsSubmitted() {
        Task t = task(TaskStatus.SUBMITTED);
        assertThatThrownBy(() -> t.requestRevision(DEADLINE.plusNanos(1)))
                .isInstanceOf(DomainRuleViolationException.class).hasMessageContaining("hạn nộp lại mới");
        assertThat(t.getStatus()).isEqualTo(TaskStatus.SUBMITTED);
    }

    @ParameterizedTest
    @EnumSource(value = TaskStatus.class, names = "SUBMITTED", mode = EnumSource.Mode.EXCLUDE)
    void requestRevisionOnlyFromSubmitted(TaskStatus from) {
        Task t = task(from);
        assertThatThrownBy(() -> t.requestRevision(NOW)).isInstanceOf(DomainRuleViolationException.class);
        assertThat(t.getStatus()).isEqualTo(from);
    }

    @Test
    void requestRevisionWithoutDeadlineAllowedAnyTime() {
        Task t = Task.restore(UUID.randomUUID(), UUID.randomUUID(), "X", null, null, TaskStatus.SUBMITTED, null);
        t.requestRevision(Instant.MAX);
        assertThat(t.getStatus()).isEqualTo(TaskStatus.IN_PROGRESS);
    }

    @Test
    void reopenForRevisionNeedsDeadlineStrictlyAfterNowAndCurrentDeadline() {
        Task t = task(TaskStatus.SUBMITTED);
        Instant later = DEADLINE.plusSeconds(60);
        assertThatThrownBy(() -> t.reopenForRevision(null, NOW)).isInstanceOf(DomainRuleViolationException.class);
        assertThatThrownBy(() -> t.reopenForRevision(later, later)) // = now
                .isInstanceOf(DomainRuleViolationException.class);
        assertThatThrownBy(() -> t.reopenForRevision(DEADLINE, NOW)) // = hạn hiện tại
                .isInstanceOf(DomainRuleViolationException.class);
        assertThat(t.getStatus()).isEqualTo(TaskStatus.SUBMITTED);
        assertThat(t.getDeadline()).isEqualTo(DEADLINE);

        t.reopenForRevision(later, DEADLINE.plusSeconds(1));
        assertThat(t.getStatus()).isEqualTo(TaskStatus.IN_PROGRESS);
        assertThat(t.getDeadline()).isEqualTo(later);
    }

    @ParameterizedTest
    @EnumSource(value = TaskStatus.class, names = {"PENDING", "DONE"})
    void reopenForRevisionRejectsPendingAndDone(TaskStatus from) {
        Task t = task(from);
        assertThatThrownBy(() -> t.reopenForRevision(DEADLINE.plusSeconds(60), NOW))
                .isInstanceOf(DomainRuleViolationException.class);
        assertThat(t.getStatus()).isEqualTo(from);
        assertThat(t.getDeadline()).isEqualTo(DEADLINE);
    }

    @Test
    void extendOverdueRejectsNewDeadlineNotAfterOldOne() {
        Instant old = NOW.minusSeconds(60);
        Task t = Task.restore(UUID.randomUUID(), UUID.randomUUID(), "X", null, old, TaskStatus.OVERDUE, null);
        assertThatThrownBy(() -> t.extendOverdue(null, NOW)).isInstanceOf(DomainRuleViolationException.class);
        assertThatThrownBy(() -> t.extendOverdue(NOW, NOW)).isInstanceOf(DomainRuleViolationException.class);
        assertThat(t.getStatus()).isEqualTo(TaskStatus.OVERDUE);
        t.extendOverdue(NOW.plusNanos(1), NOW);
        assertThat(t.getStatus()).isEqualTo(TaskStatus.IN_PROGRESS);
    }

    // ---------------------------------------------------------------- sửa / xoá (chỉ khi chưa bắt đầu)

    @Test
    void pendingTaskCanBeEditedAndTitleIsTrimmed() {
        Task t = task(TaskStatus.PENDING);
        t.edit("  Video mới  ", "mô tả", DEADLINE.plusSeconds(1), NOW);
        assertThat(t.getTitle()).isEqualTo("Video mới");
        assertThat(t.getDescription()).isEqualTo("mô tả");
        assertThat(t.getDeadline()).isEqualTo(DEADLINE.plusSeconds(1));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void blankTitleIsRejectedAndNothingChanges(String title) {
        Task t = task(TaskStatus.PENDING);
        assertThatThrownBy(() -> t.edit(title, "x", NOW, NOW)).isInstanceOf(DomainRuleViolationException.class);
        assertThat(t.getTitle()).isEqualTo("Video");
        assertThat(t.getDeadline()).isEqualTo(DEADLINE);
        assertThatThrownBy(() -> Task.create(UUID.randomUUID(), title, null, DEADLINE))
                .isInstanceOf(DomainRuleViolationException.class);
    }

    @ParameterizedTest
    @EnumSource(value = TaskStatus.class, names = {"IN_PROGRESS", "SUBMITTED", "DONE"})
    void startedTaskCannotBeEditedOrDeleted(TaskStatus from) {
        Task t = task(from);
        assertThatThrownBy(() -> t.edit("Khác", null, DEADLINE, NOW)).hasMessageContaining("chưa bắt đầu");
        assertThatThrownBy(t::requireNotStarted).hasMessageContaining("chưa bắt đầu");
        assertThat(t.getTitle()).isEqualTo("Video");
    }

    // ---------------------------------------------------------------- tỷ lệ % (B1)

    @ParameterizedTest
    @ValueSource(strings = {"-0.01", "-50", "0", "0.00", "100.01", "101", "0.001"})
    void invalidWeightsAreRejected(String weight) {
        assertThatThrownBy(() -> Task.validWeight(new BigDecimal(weight)))
                .isInstanceOf(DomainRuleViolationException.class);
        assertThatThrownBy(() -> Task.create(UUID.randomUUID(), "X", null, DEADLINE, new BigDecimal(weight)))
                .isInstanceOf(DomainRuleViolationException.class);
    }

    @Test
    void nullWeightRejectedByValidWeightButAllowedForLegacyCreate() {
        assertThatThrownBy(() -> Task.validWeight(null)).isInstanceOf(DomainRuleViolationException.class);
        assertThat(Task.create(UUID.randomUUID(), "X", null, DEADLINE, null).getWeightPercent()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.01", "1", "50.5", "99.99", "100", "100.00"})
    void boundaryWeightsAreAcceptedAndNormalisedToTwoDecimals(String weight) {
        BigDecimal valid = Task.validWeight(new BigDecimal(weight));
        assertThat(valid).isEqualByComparingTo(weight);
        assertThat(valid.scale()).isEqualTo(2);
    }

    @ParameterizedTest
    @EnumSource(value = TaskStatus.class, names = "PENDING", mode = EnumSource.Mode.EXCLUDE)
    void startedTaskCannotDecreaseWeightButCanKeepOrIncrease(TaskStatus from) {
        Task t = task(from); // 40%
        assertThatThrownBy(() -> t.changeWeight(new BigDecimal("39.99"))).hasMessageContaining("không được giảm");
        assertThat(t.getWeightPercent()).isEqualByComparingTo("40");
        t.changeWeight(new BigDecimal("40")); // giữ nguyên không phải giảm
        t.changeWeight(new BigDecimal("40.01"));
        assertThat(t.getWeightPercent()).isEqualByComparingTo("40.01");
    }

    @Test
    void pendingTaskCanDecreaseWeight() {
        Task t = task(TaskStatus.PENDING);
        t.changeWeight(new BigDecimal("0.01"));
        assertThat(t.getWeightPercent()).isEqualByComparingTo("0.01");
    }

    @Test
    void startedLegacyTaskWithoutWeightCanReceiveAnyValidWeight() {
        Task t = Task.restore(UUID.randomUUID(), UUID.randomUUID(), "X", null, DEADLINE, TaskStatus.DONE, null);
        t.changeWeight(new BigDecimal("10"));
        assertThat(t.getWeightPercent()).isEqualByComparingTo("10");
    }

    @Test
    void invalidWeightChangeKeepsOldWeight() {
        Task t = task(TaskStatus.PENDING);
        assertThatThrownBy(() -> t.changeWeight(BigDecimal.ZERO)).isInstanceOf(DomainRuleViolationException.class);
        assertThatThrownBy(() -> t.changeWeight(new BigDecimal("-5"))).isInstanceOf(DomainRuleViolationException.class);
        assertThat(t.getWeightPercent()).isEqualByComparingTo("40");
    }

    // ---------------------------------------------------------------- điểm 0–10

    @ParameterizedTest
    @ValueSource(ints = {0, 10})
    void scoreBoundariesAccepted(int score) {
        Task t = task(TaskStatus.DONE);
        t.score(score);
        assertThat(t.getScore()).isEqualTo(score);
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 11, Integer.MIN_VALUE, Integer.MAX_VALUE})
    void scoreOutOfRangeRejectedAndKeepsPrevious(int score) {
        Task t = task(TaskStatus.DONE);
        t.score(7);
        assertThatThrownBy(() -> t.score(score)).isInstanceOf(DomainRuleViolationException.class);
        assertThat(t.getScore()).isEqualTo(7);
    }

    @ParameterizedTest
    @EnumSource(value = TaskStatus.class, names = "DONE", mode = EnumSource.Mode.EXCLUDE)
    void onlyDoneTaskCanBeScored(TaskStatus from) {
        Task t = task(from);
        assertThatThrownBy(() -> t.score(5)).hasMessageContaining("đã hoàn thành");
        assertThat(t.getScore()).isNull();
    }

    // ---------------------------------------------------------------- reconcile bản nháp đã duyệt

    @ParameterizedTest
    @EnumSource(TaskStatus.class)
    void completeApprovedDraftFromAnyStateEndsDone(TaskStatus from) {
        Task t = task(from);
        t.completeApprovedDraft();
        assertThat(t.getStatus()).isEqualTo(TaskStatus.DONE);
    }
}
