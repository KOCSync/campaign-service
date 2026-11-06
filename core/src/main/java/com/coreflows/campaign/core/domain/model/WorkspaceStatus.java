package com.coreflows.campaign.core.domain.model;

import java.util.Arrays;

/** collaboration_workspaces.status. */
public enum WorkspaceStatus {
    ACTIVE("active"),
    CLOSED("closed"),
    CANCELLED("cancelled");

    private final String code;

    WorkspaceStatus(String code) {
        this.code = code;
    }

    public String code() {
        return code;
    }

    public static WorkspaceStatus fromCode(String code) {
        return Arrays.stream(values())
                .filter(v -> v.code.equalsIgnoreCase(code))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown WorkspaceStatus: " + code));
    }
}
