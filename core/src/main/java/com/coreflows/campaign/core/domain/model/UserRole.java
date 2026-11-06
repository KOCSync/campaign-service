package com.coreflows.campaign.core.domain.model;

import java.util.Arrays;

/** Role trong JWT của identity-service (BR-8.2). */
public enum UserRole {
    ADMIN("admin"),
    MODERATOR("moderator"),
    BUSINESS("business"),
    KOC("koc");

    private final String code;

    UserRole(String code) {
        this.code = code;
    }

    public String code() {
        return code;
    }

    public static UserRole fromCode(String code) {
        return Arrays.stream(values())
                .filter(v -> v.code.equalsIgnoreCase(code))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown UserRole: " + code));
    }
}
