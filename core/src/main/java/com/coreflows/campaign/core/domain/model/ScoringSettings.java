package com.coreflows.campaign.core.domain.model;

import com.coreflows.campaign.core.domain.exception.DomainRuleViolationException;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Cấu hình chấm điểm KOC của một campaign (Business đặt): ngách sản phẩm + trọng số từng chỉ số.
 * Gửi nguyên sang hệ thống AI chấm điểm ({@code POST /api/v1/score}).
 *
 * <ul>
 *   <li>Trọng số 0..100; = 0 nghĩa là không tính chỉ số đó (vd like_rate = 0). Phải có ít nhất 1 trọng số &gt; 0.</li>
 *   <li>{@code content_fit} &gt; 0 thì phải chọn 1–2 ngách.</li>
 *   <li>{@code missingAsZero}: KOC thiếu dữ liệu chỉ số (vd chưa từng có mã giảm giá) tính là 0 điểm chỉ số đó.</li>
 * </ul>
 */
public record ScoringSettings(UUID campaignId, List<String> niches, Map<String, BigDecimal> weights,
                              boolean missingAsZero, AuditInfo audit) {

    public static final Set<String> METRICS = Set.of(
            "reach", "like_rate", "comment_rate", "share_rate", "conversion_rate", "revenue",
            "content_fit", "comment_quality");

    /** Danh mục ngách cố định (khớp danh mục bên AI). */
    public static final List<String> NICHES = List.of(
            "beauty", "fashion", "food", "tech", "mom_baby", "travel", "sports", "education", "home",
            "entertainment");

    public static final int MAX_NICHES = 2;
    private static final BigDecimal MAX_WEIGHT = BigDecimal.valueOf(100);

    public ScoringSettings {
        Objects.requireNonNull(campaignId, "campaignId");
        niches = validNiches(niches);
        weights = validWeights(weights);
        if (weights.getOrDefault("content_fit", BigDecimal.ZERO).signum() > 0 && niches.isEmpty()) {
            throw new DomainRuleViolationException("content_fit > 0 cần chọn ít nhất 1 ngách");
        }
    }

    /** Mặc định khi Business chưa cấu hình: chỉ dùng số liệu tương tác + mã giảm giá, không tính ngách. */
    public static ScoringSettings defaults(UUID campaignId) {
        Map<String, BigDecimal> w = new LinkedHashMap<>();
        w.put("reach", BigDecimal.valueOf(25));
        w.put("like_rate", BigDecimal.valueOf(15));
        w.put("comment_rate", BigDecimal.valueOf(15));
        w.put("share_rate", BigDecimal.valueOf(10));
        w.put("conversion_rate", BigDecimal.valueOf(20));
        w.put("revenue", BigDecimal.valueOf(15));
        return new ScoringSettings(campaignId, List.of(), w, false, null);
    }

    private static List<String> validNiches(List<String> niches) {
        if (niches == null) {
            return List.of();
        }
        Set<String> distinct = new LinkedHashSet<>();
        for (String n : niches) {
            if (n == null || !NICHES.contains(n)) {
                throw new DomainRuleViolationException("Ngách không hợp lệ: " + n + ". Chọn trong " + NICHES);
            }
            distinct.add(n);
        }
        if (distinct.size() > MAX_NICHES) {
            throw new DomainRuleViolationException("Chọn tối đa " + MAX_NICHES + " ngách");
        }
        return List.copyOf(distinct);
    }

    private static Map<String, BigDecimal> validWeights(Map<String, BigDecimal> weights) {
        if (weights == null || weights.isEmpty()) {
            throw new DomainRuleViolationException("Cần ít nhất 1 trọng số");
        }
        Map<String, BigDecimal> copy = new LinkedHashMap<>();
        boolean anyPositive = false;
        for (Map.Entry<String, BigDecimal> e : weights.entrySet()) {
            if (!METRICS.contains(e.getKey())) {
                throw new DomainRuleViolationException("Chỉ số không hợp lệ: " + e.getKey() + ". Chọn trong " + METRICS);
            }
            BigDecimal v = e.getValue();
            if (v == null || v.signum() < 0 || v.compareTo(MAX_WEIGHT) > 0) {
                throw new DomainRuleViolationException("Trọng số " + e.getKey() + " phải trong 0..100");
            }
            anyPositive |= v.signum() > 0;
            BigDecimal normalized = v.stripTrailingZeros();
            // 20 → 2E+1 sau strip: đưa về scale 0 để JSON ra "20"
            copy.put(e.getKey(), normalized.scale() < 0 ? normalized.setScale(0) : normalized);
        }
        if (!anyPositive) {
            throw new DomainRuleViolationException("Phải có ít nhất 1 trọng số > 0");
        }
        return java.util.Collections.unmodifiableMap(copy);
    }
}
