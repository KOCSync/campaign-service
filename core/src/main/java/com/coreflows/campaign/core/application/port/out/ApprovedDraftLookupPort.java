package com.coreflows.campaign.core.application.port.out;

import java.util.UUID;
import java.time.Instant;
import java.util.Optional;

/** Verify the latest draft using the caller's permissions; failures must not imply approval. */
public interface ApprovedDraftLookupPort {
    boolean latestDraftApproved(UUID taskId, UUID campaignId, UUID kocId, String callerToken);

    default Optional<RevisionDraft> latestRevision(UUID taskId, UUID campaignId, UUID kocId, String callerToken) {
        return Optional.empty();
    }

    record RevisionDraft(UUID id, Instant submittedAt) {}
}
