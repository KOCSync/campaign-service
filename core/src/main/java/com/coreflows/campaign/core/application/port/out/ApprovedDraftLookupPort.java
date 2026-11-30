package com.coreflows.campaign.core.application.port.out;

import java.util.UUID;

/** Verify the latest draft using the caller's permissions; failures must not imply approval. */
public interface ApprovedDraftLookupPort {
    boolean latestDraftApproved(UUID taskId, UUID campaignId, UUID kocId, String callerToken);
}
