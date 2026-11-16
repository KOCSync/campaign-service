package com.coreflows.campaign.core.application.port.out;

import java.util.UUID;

/**
 * Điều kiện onboarding nằm ở service khác (FC5, FC6):
 * <ul>
 *   <li>Business chỉ tạo campaign khi hồ sơ công ty đã được Admin duyệt (business-service review_status = approved)</li>
 *   <li>Chỉ mời KOC đủ điều kiện: hồ sơ đầy đủ + ≥1 tài khoản MXH đã xác minh (BR-0.1, koc-service)</li>
 * </ul>
 */
public final class OnboardingPorts {

    private OnboardingPorts() {
    }

    public interface BusinessReviewPort {
        /** true khi hồ sơ công ty đã được duyệt */
        boolean isApproved(UUID businessProfileId);

        /** Không kiểm tra (chưa cấu hình business-service) — luôn cho qua */
        BusinessReviewPort ALLOW_ALL = id -> true;
    }

    public interface KocEligibilityPort {
        /** true khi KOC đủ điều kiện nhận lời mời (BR-0.1) */
        boolean isEligible(UUID kocProfileId);

        /** Không kiểm tra (chưa cấu hình koc-service) — luôn cho qua */
        KocEligibilityPort ALLOW_ALL = id -> true;
    }
}
