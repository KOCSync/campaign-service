package com.coreflows.campaign.core.application.port.in;

import com.coreflows.campaign.core.domain.model.CampaignStatus;

import java.util.UUID;

/**
 * Trạng thái hiện tại của campaign cho service nội bộ (job nền không có JWT người dùng, ví dụ job đăng
 * YouTube của content-service). Chỉ đọc; không lộ thông tin khác của campaign.
 */
public interface CampaignStatusQuery {

    /** @throws com.coreflows.campaign.core.domain.exception.NotFoundException khi campaign không tồn tại */
    CampaignStatus statusOf(UUID campaignId);
}
