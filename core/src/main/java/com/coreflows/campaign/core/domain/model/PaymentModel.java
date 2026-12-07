package com.coreflows.campaign.core.domain.model;

import java.util.Arrays;
import java.util.Set;

/**
 * Mô hình chi trả (BR-7.2) — hardcode trong service, không phải master data.
 * <ul>
 *   <li>{@link #FIXED}: mỗi task chiếm một tỷ lệ % thù lao (tổng 100%); task xong nhận đủ phần đó, chưa xong 0% —
 *       không chấm điểm.</li>
 *   <li>{@link #TASK_WEIGHTED}: mỗi task chiếm một tỷ lệ % thù lao (tổng các task của KOC = 100%);
 *       Business chấm điểm 0–10 cho từng task, KOC nhận {@code thù lao × Σ(% × điểm / 10)}.</li>
 * </ul>
 */
public enum PaymentModel {
    FIXED("fixed"),
    TASK_WEIGHTED("task_weighted");

    /** Giá trị cũ đã bỏ — dữ liệu chưa chạy migration vẫn đọc được thành FIXED. */
    private static final Set<String> LEGACY_FIXED = Set.of("kpi_bonus", "commission", "penalty");

    private final String code;

    PaymentModel(String code) {
        this.code = code;
    }

    public String code() {
        return code;
    }

    public static PaymentModel fromCode(String code) {
        if (code != null && LEGACY_FIXED.contains(code.toLowerCase(java.util.Locale.ROOT))) {
            return FIXED;
        }
        return Arrays.stream(values())
                .filter(v -> v.code.equalsIgnoreCase(code))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown PaymentModel: " + code));
    }
}
