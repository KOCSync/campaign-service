package com.coreflows.campaign.core.application.port.in;

import com.coreflows.campaign.core.domain.model.UserRole;

import java.util.UUID;

/**
 * Người đang thực hiện thao tác — lấy từ JWT của identity-service ở inbound adapter.
 *
 * @param businessProfileId tenant của Business (claim business_profile_id), null nếu không phải business
 * @param kocProfileId      koc_id của KOC (claim koc_profile_id), null nếu không phải koc
 */
public record Actor(UUID userId, UserRole role, UUID businessProfileId, UUID kocProfileId) {

    public boolean isStaff() {
        return role == UserRole.ADMIN || role == UserRole.MODERATOR;
    }

    public boolean isBusinessOf(UUID businessId) {
        return role == UserRole.BUSINESS && businessProfileId != null && businessProfileId.equals(businessId);
    }

    public boolean isKoc(UUID kocId) {
        return role == UserRole.KOC && kocProfileId != null && kocProfileId.equals(kocId);
    }
}
