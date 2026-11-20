package com.coreflows.campaign.core.domain.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Thông tin cấu hình chính của campaign do Business nhập (CF1). Có thể thiếu khi còn draft. */
public record CampaignDetails(String name, String objective, BigDecimal budget, Integer requiredKocQty,
                              PaymentModel paymentModel, LocalDate startDate, LocalDate endDate,
                              List<String> platforms) {

    public CampaignDetails withBudget(BigDecimal newBudget) {
        return new CampaignDetails(name, objective, newBudget, requiredKocQty, paymentModel, startDate, endDate, platforms);
    }
}
