package com.coreflows.campaign.core.application.service;

import com.coreflows.campaign.core.application.port.in.CampaignStatusQuery;
import com.coreflows.campaign.core.application.port.out.Repositories.CampaignRepositoryPort;
import com.coreflows.campaign.core.domain.exception.NotFoundException;
import com.coreflows.campaign.core.domain.model.CampaignStatus;

import java.util.Objects;
import java.util.UUID;

public class CampaignStatusQueryService implements CampaignStatusQuery {

    private final CampaignRepositoryPort campaigns;

    public CampaignStatusQueryService(CampaignRepositoryPort campaigns) {
        this.campaigns = Objects.requireNonNull(campaigns, "campaigns");
    }

    @Override
    public CampaignStatus statusOf(UUID campaignId) {
        return campaigns.findById(campaignId)
                .orElseThrow(() -> new NotFoundException("Campaign", campaignId))
                .getStatus();
    }
}
