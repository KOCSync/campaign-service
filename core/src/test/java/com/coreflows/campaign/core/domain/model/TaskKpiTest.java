package com.coreflows.campaign.core.domain.model;

import com.coreflows.campaign.core.domain.exception.DomainRuleViolationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Mục tiêu KPI của task (lượt xem / lượt like) và % đạt thay cho điểm. */
class TaskKpiTest {

    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private static final Instant MEASURED = Instant.parse("2027-01-08T02:30:00Z");

    private static Task task(Long views, Long likes) {
        return Task.create(UUID.randomUUID(), "Video", null, NOW.plusSeconds(86_400), new BigDecimal("50"),
                views, likes);
    }

    private static Task done(Long views, Long likes) {
        Task t = task(views, likes);
        t.start();
        t.submit();
        t.complete();
        return t;
    }

    @Test
    void hasKpiWhenAnyTargetIsSet() {
        assertThat(task(null, null).hasKpi()).isFalse();
        assertThat(task(1000L, null).hasKpi()).isTrue();
        assertThat(task(null, 50L).hasKpi()).isTrue();
        assertThat(task(1000L, 50L).hasKpi()).isTrue();
        // Task cũ (restore không kèm KPI) = không có KPI.
        Task legacy = Task.restore(UUID.randomUUID(), UUID.randomUUID(), "Cũ", null, null, TaskStatus.DONE,
                BigDecimal.TEN, 8, null);
        assertThat(legacy.hasKpi()).isFalse();
        assertThat(legacy.isAchievedPercentOverridden()).isFalse();
    }

    @Test
    void targetsMustBePositiveOrNull() {
        assertThatThrownBy(() -> task(0L, null)).isInstanceOf(DomainRuleViolationException.class)
                .hasMessageContaining("lượt xem");
        assertThatThrownBy(() -> task(null, -1L)).isInstanceOf(DomainRuleViolationException.class)
                .hasMessageContaining("lượt like");
        assertThat(task(1L, 1L).getKpiTargetViews()).isEqualTo(1L);
    }

    @Test
    void targetsChangeOnlyWhilePending() {
        Task t = task(1000L, null);
        t.changeKpiTargets(null, 200L);
        assertThat(t.getKpiTargetViews()).isNull();
        assertThat(t.getKpiTargetLikes()).isEqualTo(200L);
        t.changeKpiTargets(null, null);
        assertThat(t.hasKpi()).isFalse();
        assertThatThrownBy(() -> t.changeKpiTargets(0L, null)).isInstanceOf(DomainRuleViolationException.class);

        t.changeKpiTargets(500L, null);
        t.start();
        assertThatThrownBy(() -> t.changeKpiTargets(600L, null)).hasMessageContaining("chưa bắt đầu");
        assertThat(t.getKpiTargetViews()).isEqualTo(500L);
    }

    @ParameterizedTest(name = "views {0}/{1}, likes {2}/{3} → {4}%")
    @CsvSource(nullValues = "null", value = {
            // Chỉ lượt xem
            "1000, 0,    null, 0,   0.00",   // 0
            "1000, 1000, null, 0,   100.00", // đúng mục tiêu
            "1000, 1500, null, 0,   100.00", // vượt → trần 100
            "1000, 855,  null, 0,   85.50",
            "3,    1,    null, 0,   33.33",  // làm tròn xuống
            "3,    2,    null, 0,   66.66",  // làm tròn xuống, không lên 66.67
            // Chỉ lượt like (lượt xem thực tế bỏ qua)
            "null, 999999, 200, 50, 25.00",
            "null, 0,      200, 300, 100.00",
            // Cả hai: trung bình cộng, mỗi chỉ số trần 100 trước khi cộng
            "1000, 2000, 100, 50,  75.00",
            "1000, 500,  100, 50,  50.00",
            "1000, 0,    100, 0,   0.00",
            "1000, 1000, 100, 100, 100.00",
            "3,    1,    3,   2,   50.00",   // 33.33.. + 66.66.. = đúng 50, không bị lệch 49.99
            "3,    1,    7,   1,   23.80",   // (100/3 + 100/7)/2 = 23.809..
    })
    void computesAverageCappedPercentRoundedDown(Long tv, long av, Long tl, long al, String expected) {
        assertThat(Task.computeAchievedPercent(tv, tl, av, al)).isEqualByComparingTo(expected);
        assertThat(Task.computeAchievedPercent(tv, tl, av, al).scale()).isEqualTo(2);
    }

    @Test
    void recordKpiResultStoresActualsAndComputesPercent() {
        Task t = done(10_000L, 800L);
        t.recordKpiResult(12_000, 400, MEASURED);
        assertThat(t.getKpiActualViews()).isEqualTo(12_000L);
        assertThat(t.getKpiActualLikes()).isEqualTo(400L);
        assertThat(t.getKpiMeasuredAt()).isEqualTo(MEASURED);
        assertThat(t.getAchievedPercent()).isEqualByComparingTo("75.00");
        assertThat(t.isAchievedPercentOverridden()).isFalse();

        // Gọi lại: ghi đè số liệu (idempotent với cùng dữ liệu).
        t.recordKpiResult(12_000, 400, MEASURED);
        assertThat(t.getAchievedPercent()).isEqualByComparingTo("75.00");
        t.recordKpiResult(5_000, 800, MEASURED.plusSeconds(60));
        assertThat(t.getAchievedPercent()).isEqualByComparingTo("75.00"); // 50 + 100
        assertThat(t.getKpiActualViews()).isEqualTo(5_000L);
        assertThat(t.getKpiMeasuredAt()).isEqualTo(MEASURED.plusSeconds(60));
        t.recordKpiResult(0, 0, MEASURED);
        assertThat(t.getAchievedPercent()).isEqualByComparingTo("0");
    }

    @Test
    void recordKpiResultRejectsNegativeAndTaskWithoutKpi() {
        Task t = done(1000L, null);
        assertThatThrownBy(() -> t.recordKpiResult(-1, 0, MEASURED)).isInstanceOf(DomainRuleViolationException.class);
        assertThatThrownBy(() -> t.recordKpiResult(0, -1, MEASURED)).isInstanceOf(DomainRuleViolationException.class);
        assertThat(t.getKpiActualViews()).isNull();
        assertThat(t.getAchievedPercent()).isNull();
        assertThatThrownBy(() -> done(null, null).recordKpiResult(10, 10, MEASURED))
                .isInstanceOf(DomainRuleViolationException.class).hasMessageContaining("không có mục tiêu KPI");
    }

    @Test
    void overrideAfterMeasurementAndLaterMeasurementDoesNotOverwrite() {
        Task t = done(1000L, null);
        t.recordKpiResult(400, 0, MEASURED);
        assertThat(t.getAchievedPercent()).isEqualByComparingTo("40");

        t.overrideAchievedPercent(new BigDecimal("85.5"), "Lý do kiểm thử");
        assertThat(t.getAchievedPercent()).isEqualByComparingTo("85.50");
        assertThat(t.getAchievedPercent().scale()).isEqualTo(2);
        assertThat(t.isAchievedPercentOverridden()).isTrue();

        // Đo lại sau khi chỉnh tay: số liệu thực tế cập nhật, % đạt giữ theo Business.
        t.recordKpiResult(2000, 0, MEASURED.plusSeconds(3600));
        assertThat(t.getKpiActualViews()).isEqualTo(2000L);
        assertThat(t.getAchievedPercent()).isEqualByComparingTo("85.50");
        assertThat(t.isAchievedPercentOverridden()).isTrue();
    }

    @Test
    void overrideBeforeAnyMeasurementIsAllowed() {
        Task t = done(null, 100L);
        t.overrideAchievedPercent(BigDecimal.ZERO, "Lý do kiểm thử");
        assertThat(t.getAchievedPercent()).isEqualByComparingTo("0");
        t.overrideAchievedPercent(new BigDecimal("100"), "Lý do kiểm thử");
        assertThat(t.getAchievedPercent()).isEqualByComparingTo("100");
        t.recordKpiResult(0, 10, MEASURED);
        assertThat(t.getAchievedPercent()).isEqualByComparingTo("100");
    }

    @Test
    void overrideValidatesRangeScaleStatusAndKpi() {
        Task t = done(1000L, null);
        assertThatThrownBy(() -> t.overrideAchievedPercent(new BigDecimal("-0.01"), "Lý do kiểm thử")).hasMessageContaining("0 đến 100");
        assertThatThrownBy(() -> t.overrideAchievedPercent(new BigDecimal("100.01"), "Lý do kiểm thử")).hasMessageContaining("0 đến 100");
        assertThatThrownBy(() -> t.overrideAchievedPercent(null, "Lý do kiểm thử")).hasMessageContaining("0 đến 100");
        assertThatThrownBy(() -> t.overrideAchievedPercent(new BigDecimal("33.333"), "Lý do kiểm thử"))
                .hasMessageContaining("2 chữ số");
        t.overrideAchievedPercent(new BigDecimal("33.330"), "Lý do kiểm thử");
        assertThat(t.getAchievedPercent()).isEqualByComparingTo("33.33");

        Task inProgress = task(1000L, null);
        inProgress.start();
        assertThatThrownBy(() -> inProgress.overrideAchievedPercent(BigDecimal.TEN, "Lý do kiểm thử"))
                .hasMessageContaining("đã hoàn thành");
        assertThatThrownBy(() -> done(null, null).overrideAchievedPercent(BigDecimal.TEN, "Lý do kiểm thử"))
                .hasMessageContaining("không có mục tiêu KPI");
        assertThat(inProgress.isAchievedPercentOverridden()).isFalse();
    }

    @Test
    void kpiTaskCannotBeScoredManually() {
        Task t = done(1000L, 100L);
        assertThatThrownBy(() -> t.score(8)).isInstanceOf(DomainRuleViolationException.class)
                .hasMessage("Nhiệm vụ theo KPI: chỉnh % đạt thay vì chấm điểm");
        assertThat(t.getScore()).isNull();
        Task plain = done(null, null);
        plain.score(8);
        assertThat(plain.getScore()).isEqualTo(8);
    }

    @Test
    void unratedMeansMissingPercentForKpiAndMissingScoreOtherwise() {
        Task kpi = done(1000L, null);
        assertThat(kpi.isUnrated()).isTrue();
        kpi.recordKpiResult(0, 0, MEASURED);
        assertThat(kpi.isUnrated()).isFalse(); // 0% vẫn là đã có kết quả

        Task plain = done(null, null);
        assertThat(plain.isUnrated()).isTrue();
        plain.score(0);
        assertThat(plain.isUnrated()).isFalse();

        assertThat(task(1000L, null).isUnrated()).isFalse(); // chưa DONE thì không tính "chưa chấm"
    }

    @Test
    void restoreKeepsKpiState() {
        Task t = Task.restore(UUID.randomUUID(), UUID.randomUUID(), "V", null, null, TaskStatus.DONE,
                BigDecimal.TEN, null,
                new Task.Kpi(1000L, 50L, 900L, 60L, MEASURED, new BigDecimal("95.00"), true, "Lý do cũ"), null);
        assertThat(t.hasKpi()).isTrue();
        assertThat(t.getKpiActualLikes()).isEqualTo(60L);
        assertThat(t.getAchievedPercent()).isEqualByComparingTo("95");
        assertThat(t.isAchievedPercentOverridden()).isTrue();
        t.recordKpiResult(1000, 50, MEASURED);
        assertThat(t.getAchievedPercent()).isEqualByComparingTo("95");
    }
}
