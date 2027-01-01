package com.coreflows.campaign.api.web;

import com.coreflows.campaign.core.application.port.in.CollaborationUseCase.TaskWithContext;
import com.coreflows.campaign.core.application.port.in.CollaborationUseCase.WorkspaceView;
import com.coreflows.campaign.core.application.port.in.ScoringUseCase.ScoreBoard;
import com.coreflows.campaign.core.application.port.in.ScoringUseCase.ScoreStatus;
import com.coreflows.campaign.core.domain.model.Campaign;
import com.coreflows.campaign.core.domain.model.CampaignChildren.BudgetChange;
import com.coreflows.campaign.core.domain.model.CampaignDetails;
import com.coreflows.campaign.core.domain.model.CampaignStatus;
import com.coreflows.campaign.core.domain.model.Invitation;
import com.coreflows.campaign.core.domain.model.InvitationStatus;
import com.coreflows.campaign.core.domain.model.KocScore;
import com.coreflows.campaign.core.domain.model.Message;
import com.coreflows.campaign.core.domain.model.PaymentModel;
import com.coreflows.campaign.core.domain.model.ScoringSettings;
import com.coreflows.campaign.core.domain.model.Task;
import com.coreflows.campaign.core.domain.model.TaskStatus;
import com.coreflows.campaign.core.domain.model.Workspace;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Đối tượng domain mẫu để mock use case trả về ở happy case. */
final class Fixtures {

    static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");

    private Fixtures() {
    }

    static Campaign campaign() {
        return Campaign.restore(ApiRequestTestBase.ID, "CMP-001", ApiRequestTestBase.BUSINESS_PROFILE_ID,
                new CampaignDetails("Chiến dịch Tết", "Tăng nhận diện", new BigDecimal("10000000"), 3,
                        PaymentModel.TASK_WEIGHTED, LocalDate.parse("2027-01-10"), LocalDate.parse("2027-02-10"),
                        List.of("tiktok")),
                CampaignStatus.DRAFT, null, List.of(), List.of(), List.of(), null);
    }

    static BudgetChange budgetChange() {
        return new BudgetChange(UUID.randomUUID(), ApiRequestTestBase.ID, new BigDecimal("100"),
                new BigDecimal("200"), "Tăng ngân sách", null);
    }

    static Invitation invitation() {
        return Invitation.restore(UUID.randomUUID(), ApiRequestTestBase.ID, ApiRequestTestBase.KOC_PROFILE_ID,
                500_000L, InvitationStatus.PENDING, NOW, NOW.plusSeconds(86_400), null, null);
    }

    static Workspace workspace() {
        return Workspace.openFor(UUID.randomUUID());
    }

    static WorkspaceView workspaceView() {
        return new WorkspaceView(workspace(), invitation());
    }

    static Task task() {
        return Task.restore(UUID.randomUUID(), ApiRequestTestBase.ID, "Quay video", "Mô tả", NOW.plusSeconds(3600),
                TaskStatus.PENDING, new BigDecimal("50"), null, null);
    }

    static TaskWithContext taskWithContext() {
        return new TaskWithContext(task(), ApiRequestTestBase.ID, "Chiến dịch Tết", ApiRequestTestBase.KOC_PROFILE_ID);
    }

    static Message message() {
        return new Message(UUID.randomUUID(), ApiRequestTestBase.ID, ApiRequestTestBase.USER_ID, "Xin chào", NOW,
                null, null);
    }

    static ScoringSettings scoringSettings() {
        return ScoringSettings.defaults(ApiRequestTestBase.ID);
    }

    static ScoreBoard scoreBoard() {
        return new ScoreBoard(ApiRequestTestBase.ID, ScoreStatus.values()[0], NOW, List.of(
                new KocScore(ApiRequestTestBase.ID, ApiRequestTestBase.KOC_PROFILE_ID, new BigDecimal("80"),
                        Map.of("reach", new BigDecimal("20")), null, null, List.of(), NOW)));
    }
}
