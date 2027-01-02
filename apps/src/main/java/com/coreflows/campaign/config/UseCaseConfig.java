package com.coreflows.campaign.config;

import com.coreflows.campaign.core.application.port.out.Repositories.CampaignRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.InvitationRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.MessageRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.TaskRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.WorkspaceRepositoryPort;
import com.coreflows.campaign.core.application.port.out.IdentityInternalPort;
import com.coreflows.campaign.core.application.port.out.NotificationPort;
import com.coreflows.campaign.core.application.port.out.OnboardingPorts.BusinessReviewPort;
import com.coreflows.campaign.core.application.port.out.OnboardingPorts.KocEligibilityPort;
import com.coreflows.campaign.core.application.port.out.TransactionPort;
import com.coreflows.campaign.core.application.service.CampaignService;
import com.coreflows.campaign.core.application.service.CollaborationService;
import com.coreflows.campaign.core.application.service.RecruitmentService;
import com.coreflows.campaign.core.application.service.ScoringService;
import com.coreflows.campaign.core.application.port.out.ScoringPorts.AiScoringPort;
import com.coreflows.campaign.core.application.port.out.ScoringPorts.ScoringRepositoryPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * Wiring cho application layer — lớp service không phụ thuộc Spring nên được khai báo bean ở đây.
 */
@Configuration
public class UseCaseConfig {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    CampaignService campaignService(CampaignRepositoryPort campaigns, InvitationRepositoryPort invitations,
                                    WorkspaceRepositoryPort workspaces, TransactionPort tx,
                                    BusinessReviewPort businessReview, Clock clock, TaskRepositoryPort tasks,
                                    NotificationPort notification, IdentityInternalPort identity,
                                    com.coreflows.campaign.core.application.port.out.CampaignFundingPort funding,
                                    @org.springframework.beans.factory.annotation.Value(
                                            "${campaign.invitation.min-fee-per-koc:100000}") long minFeePerKoc,
                                    @org.springframework.beans.factory.annotation.Value(
                                            "${campaign.budget.max:1000000000}") long maxBudget) {
        CampaignService service = new CampaignService(campaigns, invitations, workspaces, tx, clock, businessReview,
                tasks);
        service.setNotifications(notification, identity);
        service.setMinFeePerKoc(minFeePerKoc);
        service.setMaxBudget(maxBudget);
        service.setFunding(funding);
        return service;
    }

    @Bean
    RecruitmentService recruitmentService(CampaignRepositoryPort campaigns, InvitationRepositoryPort invitations,
                                          WorkspaceRepositoryPort workspaces, TransactionPort tx, Clock clock,
                                          KocEligibilityPort kocEligibility,
                                          NotificationPort notification, IdentityInternalPort identity) {
        RecruitmentService service = new RecruitmentService(campaigns, invitations, workspaces, tx, clock,
                kocEligibility);
        service.setNotifications(notification, identity);
        return service;
    }

    @Bean
    com.coreflows.campaign.core.application.service.StatsService statsService(
            com.coreflows.campaign.core.application.port.out.StatsQueryPort statsQuery) {
        return new com.coreflows.campaign.core.application.service.StatsService(statsQuery);
    }

    @Bean
    ScoringService scoringService(CampaignRepositoryPort campaigns, InvitationRepositoryPort invitations,
                                  ScoringRepositoryPort scoring, AiScoringPort ai, TransactionPort tx, Clock clock) {
        return new ScoringService(campaigns, invitations, scoring, ai, tx, clock);
    }

    @Bean
    CollaborationService collaborationService(CampaignRepositoryPort campaigns,
                                              InvitationRepositoryPort invitations,
                                              WorkspaceRepositoryPort workspaces, TaskRepositoryPort tasks,
                                              MessageRepositoryPort messages, TransactionPort tx,
                                              IdentityInternalPort identity, NotificationPort notification,
                                              Clock clock,
                                              com.coreflows.campaign.core.application.port.out.ApprovedDraftLookupPort approvedDrafts,
                                              com.coreflows.campaign.core.application.port.out.TaskRevisionRepositoryPort revisions,
                                              com.coreflows.campaign.core.application.port.out.TaskDraftLookupPort taskDrafts,
                                              @org.springframework.beans.factory.annotation.Value("${campaign.kpi.settle-grace:10d}")
                                              java.time.Duration kpiSettleGrace) {
        CollaborationService service = new CollaborationService(campaigns, invitations, workspaces, tasks, messages, tx,
                identity, notification, clock, approvedDrafts, revisions);
        service.setKpiSettleGrace(kpiSettleGrace);
        service.setTaskDrafts(taskDrafts);
        return service;
    }
}
