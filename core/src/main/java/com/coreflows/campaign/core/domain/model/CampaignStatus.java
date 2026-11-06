package com.coreflows.campaign.core.domain.model;

import java.util.Arrays;

/** State Machine 1 — campaigns.status (BR-1.2, FR-03). */
public enum CampaignStatus {
    DRAFT("draft"),
    READY_TO_RECRUIT("ready_to_recruit"),
    ACTIVE("active"),
    COMPLETED("completed"),
    CANCELLED("cancelled");

    private final String code;

    CampaignStatus(String code) {
        this.code = code;
    }

    public String code() {
        return code;
    }

    public static CampaignStatus fromCode(String code) {
        return Arrays.stream(values())
                .filter(v -> v.code.equalsIgnoreCase(code))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown CampaignStatus: " + code));
    }
}
