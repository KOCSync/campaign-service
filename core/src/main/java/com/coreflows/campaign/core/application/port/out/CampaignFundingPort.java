package com.coreflows.campaign.core.application.port.out;

import java.util.UUID;

/** Số tiền Business đã nạp cho campaign (payment-service, invoice CAMPAIGN_INVOICE đã PAID). */
public interface CampaignFundingPort {

    /**
     * Tổng đã nạp thành công (VND), 0 khi chưa nạp.
     *
     * @throws FundingUnavailableException chưa cấu hình / lỗi gọi payment-service — bên gọi phải coi như "có thể đã
     *                                     nạp" (fail closed)
     */
    long paidAmount(UUID campaignId);

    class FundingUnavailableException extends RuntimeException {
        public FundingUnavailableException(String message) {
            super(message);
        }

        public FundingUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
