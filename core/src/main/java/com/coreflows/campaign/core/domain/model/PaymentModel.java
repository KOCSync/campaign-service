package com.coreflows.campaign.core.domain.model;

import java.util.Arrays;

/** Mô hình chi trả (BR-7.2) — hardcode trong service, không phải master data. */
public enum PaymentModel {
    FIXED("fixed"),
    KPI_BONUS("kpi_bonus"),
    COMMISSION("commission"),
    PENALTY("penalty");

    private final String code;

    PaymentModel(String code) {
        this.code = code;
    }

    public String code() {
        return code;
    }

    public static PaymentModel fromCode(String code) {
        return Arrays.stream(values())
                .filter(v -> v.code.equalsIgnoreCase(code))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown PaymentModel: " + code));
    }
}
