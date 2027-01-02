package com.coreflows.campaign.core.application.port.out;

import java.util.UUID;

/**
 * Số tiền Business đã nạp / đang nạp cho campaign (payment-service: invoice CAMPAIGN_INVOICE đã PAID + invoice PENDING
 * có link còn hạn — tiền có thể về bất cứ lúc nào).
 */
public interface CampaignFundingPort {

    /**
     * Tổng đã nạp + đang chờ thanh toán (VND), 0 khi chưa nạp và không có link nạp đang mở.
     *
     * @throws FundingUnavailableException chưa cấu hình / lỗi gọi payment-service — bên gọi phải coi như "có thể đã
     *                                     nạp" (fail closed)
     */
    long fundedAmount(UUID campaignId);

    class FundingUnavailableException extends RuntimeException {
        public FundingUnavailableException(String message) {
            super(message);
        }

        public FundingUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
