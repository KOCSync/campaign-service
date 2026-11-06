package com.coreflows.campaign.core.domain.model;

import java.util.Arrays;

/** State Machine 1 — collaboration_agreements.status (BR-10.1/10.2). */
public enum AgreementStatus {
    PENDING("pending"),
    CONFIRMED("confirmed"),
    SUPERSEDED("superseded");

    private final String code;

    AgreementStatus(String code) {
        this.code = code;
    }

    public String code() {
        return code;
    }

    public static AgreementStatus fromCode(String code) {
        return Arrays.stream(values())
                .filter(v -> v.code.equalsIgnoreCase(code))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown AgreementStatus: " + code));
    }
}
