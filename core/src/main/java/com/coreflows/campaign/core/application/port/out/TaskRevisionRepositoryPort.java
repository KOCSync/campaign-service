package com.coreflows.campaign.core.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TaskRevisionRepositoryPort {
    Optional<Revision> find(UUID draftId);

    void save(Revision revision);

    List<Revision> listLateSubmissions(int limit, long offset);

    record Revision(UUID draftId, UUID taskId, UUID campaignId, UUID kocId, UUID businessUserId,
                    String taskTitle, Instant previousDeadline, Instant newDeadline, Instant submittedAt,
                    Instant recordedAt) {}
}
