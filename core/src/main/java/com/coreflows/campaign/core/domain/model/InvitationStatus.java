package com.coreflows.campaign.core.domain.model;

import java.util.Arrays;

/** State Machine 1 — invitations.status (BR-2.2, BR-2.3). */
public enum InvitationStatus {
    PENDING("pending"),
    ACCEPTED("accepted"),
    DECLINED("declined"),
    EXPIRED("expired"),
    CANCELLED("cancelled");

    private final String code;

    InvitationStatus(String code) {
        this.code = code;
    }

    public String code() {
        return code;
    }

    public static InvitationStatus fromCode(String code) {
        return Arrays.stream(values())
                .filter(v -> v.code.equalsIgnoreCase(code))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown InvitationStatus: " + code));
    }
}
