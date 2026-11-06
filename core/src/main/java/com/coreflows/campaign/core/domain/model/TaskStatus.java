package com.coreflows.campaign.core.domain.model;

import java.util.Arrays;

/** State Machine 2 — tasks.status (BR-5.3 tự gắn overdue). */
public enum TaskStatus {
    PENDING("pending"),
    IN_PROGRESS("in_progress"),
    SUBMITTED("submitted"),
    DONE("done"),
    OVERDUE("overdue");

    private final String code;

    TaskStatus(String code) {
        this.code = code;
    }

    public String code() {
        return code;
    }

    public static TaskStatus fromCode(String code) {
        return Arrays.stream(values())
                .filter(v -> v.code.equalsIgnoreCase(code))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown TaskStatus: " + code));
    }
}
