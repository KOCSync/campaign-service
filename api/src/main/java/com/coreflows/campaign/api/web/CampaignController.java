package com.coreflows.campaign.api.web;

import com.coreflows.campaign.api.security.JwtClaims;
import com.coreflows.campaign.api.web.dto.Dtos.BudgetChangeRequest;
import com.coreflows.campaign.api.web.dto.Dtos.BudgetChangeResponse;
import com.coreflows.campaign.api.web.dto.Dtos.CampaignRequest;
import com.coreflows.campaign.api.web.dto.Dtos.CampaignResponse;
import com.coreflows.campaign.api.web.dto.Dtos.CampaignSummaryResponse;
import com.coreflows.campaign.api.web.dto.Dtos.ContentFormatsRequest;
import com.coreflows.campaign.api.web.dto.Dtos.KpisRequest;
import com.coreflows.campaign.api.web.dto.Dtos.MilestonesRequest;
import com.coreflows.campaign.api.web.dto.Dtos.PageResponse;
import com.coreflows.campaign.api.web.dto.Dtos.RequirementRequest;
import com.coreflows.campaign.core.application.port.in.CampaignUseCase;
import com.coreflows.campaign.core.application.port.in.CampaignUseCase.KpiCommand;
import com.coreflows.campaign.core.application.port.in.CampaignUseCase.MilestoneCommand;
import com.coreflows.campaign.core.application.port.in.CampaignUseCase.RequirementCommand;
import com.coreflows.campaign.core.application.port.in.PageQuery;
import com.coreflows.campaign.core.domain.model.CampaignStatus;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** CF1 — Business lên kế hoạch campaign và điều khiển vòng đời (State Machine 1). */
@RestController
@RequestMapping("/api/v1/campaigns")
public class CampaignController {

    private final CampaignUseCase campaigns;

    public CampaignController(CampaignUseCase campaigns) {
        this.campaigns = campaigns;
    }

    @PostMapping
    @PreAuthorize("hasRole('BUSINESS')")
    @ResponseStatus(HttpStatus.CREATED)
    public CampaignResponse create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CampaignRequest request) {
        return CampaignResponse.from(campaigns.create(JwtClaims.toActor(jwt), request.toDetails()));
    }

    /** Business: campaign của mình. Admin/Moderator: tất cả, lọc theo businessId. */
    @GetMapping
    @PreAuthorize("hasAnyRole('BUSINESS', 'ADMIN', 'MODERATOR')")
    public PageResponse<CampaignResponse> search(@AuthenticationPrincipal Jwt jwt,
                                                  @RequestParam(required = false) UUID businessId,
                                                  @RequestParam(required = false) CampaignStatus status,
                                                  @RequestParam(defaultValue = "0") int page,
                                                  @RequestParam(defaultValue = "20") int size) {
        return PageResponse.from(campaigns.search(JwtClaims.toActor(jwt), businessId, status, new PageQuery(page, size))
                .map(CampaignResponse::from));
    }

    /** B-02: số campaign theo trạng thái và ngân sách. PHẢI đặt trước /{id} để summary không bị hiểu là UUID. */
    @GetMapping("/summary")
    @PreAuthorize("hasRole('BUSINESS')")
    public CampaignSummaryResponse summary(@AuthenticationPrincipal Jwt jwt) {
        return CampaignSummaryResponse.from(campaigns.summary(JwtClaims.toActor(jwt)));
    }

    /** Business chủ campaign, KOC được mời, Admin/Moderator. */
    @GetMapping("/{id}")
    public CampaignResponse get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return CampaignResponse.from(campaigns.get(JwtClaims.toActor(jwt), id));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('BUSINESS')")
    public CampaignResponse update(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                   @Valid @RequestBody CampaignRequest request) {
        return CampaignResponse.from(campaigns.updateDetails(JwtClaims.toActor(jwt), id, request.toDetails()));
    }

    @PutMapping("/{id}/requirements")
    @PreAuthorize("hasRole('BUSINESS')")
    public CampaignResponse changeRequirement(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                              @Valid @RequestBody RequirementRequest request) {
        return CampaignResponse.from(campaigns.changeRequirement(JwtClaims.toActor(jwt), id, new RequirementCommand(
                request.mandatoryHashtags(), request.publicationSchedule(), request.brandGuidelines())));
    }

    @PutMapping("/{id}/content-formats")
    @PreAuthorize("hasRole('BUSINESS')")
    public CampaignResponse replaceContentFormats(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                                  @Valid @RequestBody ContentFormatsRequest request) {
        return CampaignResponse.from(campaigns.replaceContentFormats(JwtClaims.toActor(jwt), id, request.formats()));
    }

    @PutMapping("/{id}/kpis")
    @PreAuthorize("hasRole('BUSINESS')")
    public CampaignResponse replaceKpis(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                        @Valid @RequestBody KpisRequest request) {
        List<KpiCommand> kpis = request.kpis().stream()
                .map(k -> new KpiCommand(k.kpiName(), k.targetValue())).toList();
        return CampaignResponse.from(campaigns.replaceKpis(JwtClaims.toActor(jwt), id, kpis));
    }

    @PutMapping("/{id}/milestones")
    @PreAuthorize("hasRole('BUSINESS')")
    public CampaignResponse replaceMilestones(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                              @Valid @RequestBody MilestonesRequest request) {
        List<MilestoneCommand> milestones = request.milestones().stream()
                .map(m -> new MilestoneCommand(m.name(), m.dueDate(), m.weightPercent())).toList();
        return CampaignResponse.from(campaigns.replaceMilestones(JwtClaims.toActor(jwt), id, milestones));
    }

    /** draft → ready_to_recruit. */
    @PostMapping("/{id}/submit")
    @PreAuthorize("hasRole('BUSINESS')")
    public CampaignResponse submit(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return CampaignResponse.from(campaigns.submitForRecruitment(JwtClaims.toActor(jwt), id));
    }

    /** ready_to_recruit → active. */
    @PostMapping("/{id}/activate")
    @PreAuthorize("hasRole('BUSINESS')")
    public CampaignResponse activate(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return CampaignResponse.from(campaigns.activate(JwtClaims.toActor(jwt), id));
    }

    @PostMapping("/{id}/complete")
    @PreAuthorize("hasRole('BUSINESS')")
    public CampaignResponse complete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return CampaignResponse.from(campaigns.complete(JwtClaims.toActor(jwt), id));
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize("hasRole('BUSINESS')")
    public CampaignResponse cancel(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return CampaignResponse.from(campaigns.cancel(JwtClaims.toActor(jwt), id));
    }

    /** BR-1.4: đổi ngân sách campaign đang active, bắt buộc có lý do. */
    @PostMapping("/{id}/budget-changes")
    @PreAuthorize("hasRole('BUSINESS')")
    @ResponseStatus(HttpStatus.CREATED)
    public BudgetChangeResponse changeBudget(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                             @Valid @RequestBody BudgetChangeRequest request) {
        return BudgetChangeResponse.from(campaigns.changeBudget(JwtClaims.toActor(jwt), id, request.newBudget(),
                request.reason()));
    }

    @GetMapping("/{id}/budget-changes")
    @PreAuthorize("hasAnyRole('BUSINESS', 'ADMIN', 'MODERATOR')")
    public List<BudgetChangeResponse> budgetHistory(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return campaigns.budgetHistory(JwtClaims.toActor(jwt), id).stream().map(BudgetChangeResponse::from).toList();
    }
}
