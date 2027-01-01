package com.coreflows.campaign.core.domain.model;

import com.coreflows.campaign.core.domain.exception.DomainRuleViolationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Rule 16: chỉnh tay % KPI thấp hơn số đo (hoặc chưa có số đo) bắt buộc lý do (trim 5–500 ký tự). */
class TaskAchievedPercentReasonTest {

    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private static final Instant MEASURED = Instant.parse("2027-01-08T02:30:00Z");
    private static final String REASON = "Bài đăng vi phạm brief";

    /** Task KPI lượt xem 1000 đã DONE. */
    private static Task done() {
        Task t = Task.create(UUID.randomUUID(), "Video", null, NOW.plusSeconds(86_400), new BigDecimal("50"),
                1000L, null);
        t.start();
        t.submit();
        t.complete();
        return t;
    }

    /** DONE, số đo 800/1000 lượt xem → 80%. */
    private static Task measured80() {
        Task t = done();
        t.recordKpiResult(800, 0, MEASURED);
        return t;
    }

    // ---- có số đo ----

    @Test
    void lowerThanMeasuredWithoutReasonIsRejected() {
        Task t = measured80();
        assertThatThrownBy(() -> t.overrideAchievedPercent(new BigDecimal("79.99"), null))
                .isInstanceOf(DomainRuleViolationException.class)
                .hasMessageContaining("thấp hơn số đo (80%)");
        assertThat(t.getAchievedPercent()).isEqualByComparingTo("80");
        assertThat(t.isAchievedPercentOverridden()).isFalse();
        assertThat(t.getAchievedPercentReason()).isNull();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "\t\n"})
    void blankReasonCountsAsMissing(String blank) {
        Task t = measured80();
        assertThatThrownBy(() -> t.overrideAchievedPercent(BigDecimal.ZERO, blank))
                .hasMessageContaining("nhập lý do");
    }

    @Test
    void lowerThanMeasuredWithReasonIsStoredTrimmed() {
        Task t = measured80();
        t.overrideAchievedPercent(new BigDecimal("50"), "   " + REASON + "  ");
        assertThat(t.getAchievedPercent()).isEqualByComparingTo("50");
        assertThat(t.isAchievedPercentOverridden()).isTrue();
        assertThat(t.getAchievedPercentReason()).isEqualTo(REASON);
    }

    @Test
    void equalOrHigherThanMeasuredNeedsNoReason() {
        Task t = measured80();
        t.overrideAchievedPercent(new BigDecimal("80.00"), null); // bằng số đo
        assertThat(t.getAchievedPercentReason()).isNull();
        t.overrideAchievedPercent(new BigDecimal("100"), " ");
        assertThat(t.getAchievedPercent()).isEqualByComparingTo("100");
        assertThat(t.getAchievedPercentReason()).isNull();
    }

    @Test
    void optionalReasonWhenGivenIsStillValidated() {
        Task t = measured80();
        assertThatThrownBy(() -> t.overrideAchievedPercent(new BigDecimal("90"), "ok"))
                .hasMessageContaining("từ 5 đến 500");
        t.overrideAchievedPercent(new BigDecimal("90"), "Bài viral hơn kỳ vọng");
        assertThat(t.getAchievedPercentReason()).isEqualTo("Bài viral hơn kỳ vọng");
    }

    @Test
    void comparesWithMeasuredPercentNotCurrentOverride() {
        Task t = measured80();
        t.overrideAchievedPercent(new BigDecimal("95"), null);
        // 85 thấp hơn % hiện tại (95) nhưng vẫn cao hơn số đo (80) → không bắt buộc lý do
        t.overrideAchievedPercent(new BigDecimal("85"), null);
        assertThat(t.getAchievedPercent()).isEqualByComparingTo("85");
        assertThatThrownBy(() -> t.overrideAchievedPercent(new BigDecimal("79"), null))
                .hasMessageContaining("nhập lý do");
    }

    @Test
    void reOverrideReplacesPreviousReason() {
        Task t = measured80();
        t.overrideAchievedPercent(new BigDecimal("10"), REASON);
        t.overrideAchievedPercent(new BigDecimal("100"), null);
        assertThat(t.getAchievedPercentReason()).isNull();
    }

    @Test
    void measuredPercentRoundsDownLikeAutoCompute() {
        Task t = done();
        t.recordKpiResult(333, 0, MEASURED); // 33.3% → 33.30
        assertThat(t.measuredPercent()).isEqualByComparingTo("33.30");
        t.overrideAchievedPercent(new BigDecimal("33.30"), null);
        assertThatThrownBy(() -> t.overrideAchievedPercent(new BigDecimal("33.29"), null))
                .hasMessageContaining("nhập lý do");
    }

    // ---- chưa có số đo ----

    @Test
    void withoutMeasurementReasonIsAlwaysRequired() {
        Task t = done();
        assertThat(t.measuredPercent()).isNull();
        assertThatThrownBy(() -> t.overrideAchievedPercent(new BigDecimal("100"), null))
                .hasMessageContaining("Chưa có số đo");
        assertThatThrownBy(() -> t.overrideAchievedPercent(BigDecimal.ZERO, ""))
                .hasMessageContaining("Chưa có số đo");
        t.overrideAchievedPercent(new BigDecimal("40"), REASON);
        assertThat(t.getAchievedPercentReason()).isEqualTo(REASON);
    }

    // ---- độ dài lý do (sau trim) ----

    @Test
    void reasonLengthBoundaries() {
        Task t = done();
        assertThatThrownBy(() -> t.overrideAchievedPercent(BigDecimal.TEN, "abcd")).hasMessageContaining("từ 5 đến 500");
        assertThatThrownBy(() -> t.overrideAchievedPercent(BigDecimal.TEN, "  abcd  ")).hasMessageContaining("từ 5 đến 500");
        t.overrideAchievedPercent(BigDecimal.TEN, "abcde");
        assertThat(t.getAchievedPercentReason()).isEqualTo("abcde");
        String max = "x".repeat(500);
        t.overrideAchievedPercent(BigDecimal.TEN, "  " + max + "  ");
        assertThat(t.getAchievedPercentReason()).hasSize(500);
        assertThatThrownBy(() -> t.overrideAchievedPercent(BigDecimal.TEN, max + "y"))
                .hasMessageContaining("từ 5 đến 500");
        assertThat(t.getAchievedPercentReason()).hasSize(500); // lỗi thì không đổi
    }

    @Test
    void otherValidationsStillComeFirst() {
        Task inProgress = Task.create(UUID.randomUUID(), "V", null, NOW, BigDecimal.TEN, 1000L, null);
        inProgress.start();
        assertThatThrownBy(() -> inProgress.overrideAchievedPercent(BigDecimal.TEN, REASON))
                .hasMessageContaining("đã hoàn thành");
        assertThatThrownBy(() -> done().overrideAchievedPercent(new BigDecimal("101"), REASON))
                .hasMessageContaining("0 đến 100");
    }

    // ---- lý do hệ thống / xoá lý do ----

    @Test
    void settleUnmeasuredWritesSystemReason() {
        Task t = done();
        assertThat(t.settleUnmeasuredKpi()).isTrue();
        assertThat(t.getAchievedPercent()).isEqualByComparingTo("0");
        assertThat(t.isAchievedPercentOverridden()).isFalse();
        assertThat(t.getAchievedPercentReason()).isEqualTo(Task.UNMEASURED_SETTLE_REASON)
                .isEqualTo("Không có số đo khi chiến dịch kết thúc");
    }

    @Test
    void measurementAfterSystemSettleClearsSystemReason() {
        Task t = done();
        t.settleUnmeasuredKpi();
        t.recordKpiResult(1000, 0, MEASURED);
        assertThat(t.getAchievedPercent()).isEqualByComparingTo("100");
        assertThat(t.getAchievedPercentReason()).isNull();
    }

    @Test
    void measurementAfterManualOverrideKeepsReason() {
        Task t = done();
        t.overrideAchievedPercent(new BigDecimal("20"), REASON);
        t.recordKpiResult(1000, 0, MEASURED);
        assertThat(t.getAchievedPercent()).isEqualByComparingTo("20");
        assertThat(t.getAchievedPercentReason()).isEqualTo(REASON);
    }

    @Test
    void overrideWithoutReasonIsDroppedWhenNewMeasurementIsHigher() {
        Task t = done();
        t.recordKpiResult(400, 0, MEASURED); // 40%
        t.overrideAchievedPercent(new BigDecimal("50"), null); // ≥ số đo → không cần lý do
        t.recordKpiResult(900, 0, MEASURED.plusSeconds(60)); // số đo mới 90% > 50% chỉnh tay không lý do
        assertThat(t.getAchievedPercent()).isEqualByComparingTo("90");
        assertThat(t.isAchievedPercentOverridden()).isFalse();
        assertThat(t.getAchievedPercentReason()).isNull();
    }

    @Test
    void overrideWithoutReasonStaysWhenNewMeasurementIsLowerOrEqual() {
        Task t = done();
        t.recordKpiResult(400, 0, MEASURED);
        t.overrideAchievedPercent(new BigDecimal("50"), null);
        t.recordKpiResult(500, 0, MEASURED.plusSeconds(60)); // bằng
        assertThat(t.getAchievedPercent()).isEqualByComparingTo("50");
        assertThat(t.isAchievedPercentOverridden()).isTrue();
        t.recordKpiResult(300, 0, MEASURED.plusSeconds(120)); // thấp hơn
        assertThat(t.getAchievedPercent()).isEqualByComparingTo("50");
        assertThat(t.isAchievedPercentOverridden()).isTrue();
    }

    @Test
    void changingTargetsClearsReason() {
        Task t = Task.restore(UUID.randomUUID(), UUID.randomUUID(), "V", null, null, TaskStatus.PENDING,
                BigDecimal.TEN, null,
                new Task.Kpi(1000L, null, null, null, null, BigDecimal.ONE, true, REASON), null);
        t.changeKpiTargets(500L, null);
        assertThat(t.getAchievedPercentReason()).isNull();
    }

    @Test
    void restoreKeepsReason() {
        Task t = Task.restore(UUID.randomUUID(), UUID.randomUUID(), "V", null, null, TaskStatus.DONE,
                BigDecimal.TEN, null,
                new Task.Kpi(1000L, null, 900L, 0L, MEASURED, new BigDecimal("50"), true, REASON), null);
        assertThat(t.getAchievedPercentReason()).isEqualTo(REASON);
        assertThat(t.measuredPercent()).isEqualByComparingTo("90");
        // constructor 7 tham số cũ → reason null
        assertThat(new Task.Kpi(1L, null, null, null, null, null, false).achievedPercentReason()).isNull();
    }
}
