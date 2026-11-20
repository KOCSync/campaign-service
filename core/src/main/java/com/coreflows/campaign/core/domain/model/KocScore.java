package com.coreflows.campaign.core.domain.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Điểm của một KOC cho một campaign, do hệ thống AI tính rồi campaign-service lưu lại (giao diện chỉ đọc bảng này).
 *
 * @param score         0–100; null = không đủ dữ liệu để chấm (vd chỉ đặt trọng số cho chỉ số KOC chưa có)
 * @param contributions phần điểm đóng góp của từng chỉ số (giải thích điểm)
 * @param contentFit    độ hợp ngách 0–100, null nếu chưa có caption / không chọn ngách
 * @param fraudRisk     rủi ro tương tác ảo 0–1 (Isolation Forest)
 * @param flags         cờ cảnh báo (vd nghi buff, ít bài, chưa có mã)
 */
public record KocScore(UUID campaignId, UUID kocId, BigDecimal score, Map<String, BigDecimal> contributions,
                       BigDecimal contentFit, BigDecimal fraudRisk, List<String> flags, Instant computedAt) {

    public KocScore {
        contributions = contributions == null ? Map.of() : Map.copyOf(contributions);
        flags = flags == null ? List.of() : List.copyOf(flags);
    }
}
