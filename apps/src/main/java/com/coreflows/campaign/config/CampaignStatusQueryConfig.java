package com.coreflows.campaign.config;

import com.coreflows.campaign.core.application.port.out.Repositories.CampaignRepositoryPort;
import com.coreflows.campaign.core.application.service.CampaignStatusQueryService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Bean đọc trạng thái campaign cho endpoint nội bộ (tách khỏi UseCaseConfig cho gọn). */
@Configuration
public class CampaignStatusQueryConfig {

    @Bean
    CampaignStatusQueryService campaignStatusQuery(CampaignRepositoryPort campaigns) {
        return new CampaignStatusQueryService(campaigns);
    }
}
