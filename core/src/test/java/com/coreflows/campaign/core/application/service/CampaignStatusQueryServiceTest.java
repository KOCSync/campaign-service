package com.coreflows.campaign.core.application.service;

import com.coreflows.campaign.core.application.port.out.Repositories.CampaignRepositoryPort;
import com.coreflows.campaign.core.domain.exception.NotFoundException;
import com.coreflows.campaign.core.domain.model.Campaign;
import com.coreflows.campaign.core.domain.model.CampaignDetails;
import com.coreflows.campaign.core.domain.model.CampaignStatus;
import com.coreflows.campaign.core.domain.model.PaymentModel;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CampaignStatusQueryServiceTest {

    private final Campaign campaign = Campaign.draft(UUID.randomUUID(), "CPNSTATUS", new CampaignDetails("Kem",
            "Bán hàng", new BigDecimal("50000000"), 5, PaymentModel.FIXED, LocalDate.of(2026, 12, 1),
            LocalDate.of(2026, 12, 31), List.of("tiktok")));

    /** Repo giả: chỉ findById trả campaign có sẵn theo id. */
    private CampaignRepositoryPort repoWith(Campaign stored) {
        return (CampaignRepositoryPort) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{CampaignRepositoryPort.class}, (proxy, method, args) -> {
                    if (method.getName().equals("findById")) {
                        return stored != null && stored.getId().equals(args[0]) ? Optional.of(stored) : Optional.empty();
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    @Test
    void tra_trang_thai_hien_tai() {
        var service = new CampaignStatusQueryService(repoWith(campaign));
        assertThat(service.statusOf(campaign.getId())).isEqualTo(CampaignStatus.DRAFT);
    }

    @Test
    void khong_ton_tai_nem_not_found() {
        var service = new CampaignStatusQueryService(repoWith(campaign));
        assertThatThrownBy(() -> service.statusOf(UUID.randomUUID())).isInstanceOf(NotFoundException.class);
    }
}
