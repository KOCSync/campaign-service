package com.coreflows.campaign.core.domain.model;

import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TaskExtendOverdueTest {
    @Test
    void extendsOverdueTaskAndAllowsSubmission() {
        Instant now = Instant.parse("2026-12-08T10:00:00Z");
        Task task = Task.create(UUID.randomUUID(), "Video", null, now.minusSeconds(60));
        task.markOverdueIfLate(now);
        task.extendOverdue(now.plusSeconds(3600), now);
        assertThat(task.getDeadline()).isEqualTo(now.plusSeconds(3600));
        assertThat(task.getStatus()).isEqualTo(TaskStatus.IN_PROGRESS);
        task.submit();
        assertThat(task.getStatus()).isEqualTo(TaskStatus.SUBMITTED);
    }

    @Test
    void rejectsPastDeadlineAndNonOverdueTask() {
        Instant now = Instant.parse("2026-12-08T10:00:00Z");
        Task task = Task.create(UUID.randomUUID(), "Video", null, now.minusSeconds(60));
        assertThatThrownBy(() -> task.extendOverdue(now.plusSeconds(60), now)).isInstanceOf(RuntimeException.class);
        task.markOverdueIfLate(now);
        assertThatThrownBy(() -> task.extendOverdue(now, now)).isInstanceOf(RuntimeException.class);
        assertThat(task.getStatus()).isEqualTo(TaskStatus.OVERDUE);
    }
}
