package com.coreflows.campaign.infra.persistence;

import com.coreflows.campaign.core.application.port.in.PageQuery;
import com.coreflows.campaign.core.application.port.in.PageResult;
import com.coreflows.campaign.core.application.port.out.Repositories.CampaignRepositoryPort;
import com.coreflows.campaign.core.domain.model.Campaign;
import com.coreflows.campaign.core.domain.model.CampaignChildren.BudgetChange;
import com.coreflows.campaign.core.domain.model.CampaignChildren.ContentFormat;
import com.coreflows.campaign.core.domain.model.CampaignChildren.Kpi;
import com.coreflows.campaign.core.domain.model.CampaignChildren.Milestone;
import com.coreflows.campaign.core.domain.model.CampaignChildren.Requirement;
import com.coreflows.campaign.core.domain.model.CampaignChildren.TargetPlatform;
import com.coreflows.campaign.core.domain.model.CampaignDetails;
import com.coreflows.campaign.core.domain.model.CampaignStatus;
import com.coreflows.campaign.core.domain.model.PaymentModel;
import com.coreflows.campaign.infra.persistence.JpaRepositories.BudgetChangeJpaRepository;
import com.coreflows.campaign.infra.persistence.JpaRepositories.CampaignJpaRepository;
import com.coreflows.campaign.infra.persistence.JpaRepositories.ContentFormatJpaRepository;
import com.coreflows.campaign.infra.persistence.JpaRepositories.KpiJpaRepository;
import com.coreflows.campaign.infra.persistence.JpaRepositories.MilestoneJpaRepository;
import com.coreflows.campaign.infra.persistence.JpaRepositories.RequirementJpaRepository;
import com.coreflows.campaign.infra.persistence.JpaRepositories.TargetPlatformJpaRepository;
import com.coreflows.campaign.infra.persistence.entity.AuditableJpaEntity;
import com.coreflows.campaign.infra.persistence.entity.CampaignEntities.BudgetChangeJpaEntity;
import com.coreflows.campaign.infra.persistence.entity.CampaignEntities.CampaignJpaEntity;
import com.coreflows.campaign.infra.persistence.entity.CampaignEntities.ContentFormatJpaEntity;
import com.coreflows.campaign.infra.persistence.entity.CampaignEntities.KpiJpaEntity;
import com.coreflows.campaign.infra.persistence.entity.CampaignEntities.MilestoneJpaEntity;
import com.coreflows.campaign.infra.persistence.entity.CampaignEntities.RequirementJpaEntity;
import com.coreflows.campaign.infra.persistence.entity.CampaignEntities.TargetPlatformJpaEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Lưu aggregate campaign: row campaigns + 4 bảng con. Bảng con được đồng bộ theo id
 * (có trong domain → insert/update, không còn → delete).
 */
@Component
@Transactional(readOnly = true)
public class CampaignPersistenceAdapter implements CampaignRepositoryPort {

    private final CampaignJpaRepository campaigns;
    private final RequirementJpaRepository requirements;
    private final ContentFormatJpaRepository formats;
    private final TargetPlatformJpaRepository targetPlatforms;
    private final KpiJpaRepository kpis;
    private final MilestoneJpaRepository milestones;
    private final BudgetChangeJpaRepository budgetChanges;
CampaignPersistenceAdapter(CampaignJpaRepository campaigns, RequirementJpaRepository requirements,
                               ContentFormatJpaRepository formats, TargetPlatformJpaRepository targetPlatforms,
                               KpiJpaRepository kpis,
                               MilestoneJpaRepository milestones, BudgetChangeJpaRepository budgetChanges) {
        this.campaigns = campaigns;
        this.requirements = requirements;
        this.formats = formats;
        this.targetPlatforms = targetPlatforms;
        this.kpis = kpis;
        this.milestones = milestones;
        this.budgetChanges = budgetChanges;
    }

    @Override
    public Optional<Campaign> findById(UUID id) {
        return campaigns.findById(id).map(this::toDomain);
    }

    @Override
    @Transactional
    public Optional<Campaign> findByIdForUpdate(UUID id) {
        return campaigns.findByIdForUpdate(id).map(this::toDomain);
    }

    @Override
    public PageResult<Campaign> search(UUID businessId, CampaignStatus status, PageQuery page) {
        Specification<CampaignJpaEntity> spec = (root, query, cb) -> cb.conjunction();
        if (businessId != null) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("businessId"), businessId));
        }
        if (status != null) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("status"), status.code()));
        }
        Page<CampaignJpaEntity> result = campaigns.findAll(spec,
                PageRequest.of(page.page(), page.size(), Sort.by(Sort.Direction.DESC, "createdAt")));
        return new PageResult<>(result.map(this::toDomain).getContent(), page.page(), page.size(),
                result.getTotalElements());
    }

    @Override
    public List<Campaign> findByBusinessId(UUID businessId) {
        return campaigns.findByBusinessId(businessId).stream().map(this::toDomain).toList();
    }

    @Override
    @Transactional
    public Campaign save(Campaign campaign) {
        UUID id = campaign.getId();
        CampaignJpaEntity e = campaigns.findById(id).orElseGet(() -> new CampaignJpaEntity(id, campaign.getBusinessId()));
        CampaignDetails d = campaign.getDetails();
        e.setName(d.name());
        e.setObjective(d.objective());
        e.setBudget(d.budget());
        e.setRequiredKocQty(d.requiredKocQty());
        e.setPaymentModel(d.paymentModel() == null ? null : d.paymentModel().code());
        e.setStartDate(d.startDate());
        e.setEndDate(d.endDate());
        e.setStatus(campaign.getStatus().code());
        campaigns.save(e);

        Requirement req = campaign.getRequirement();
        if (req != null) {
            RequirementJpaEntity r = requirements.findById(req.id())
                    .orElseGet(() -> new RequirementJpaEntity(req.id(), id));
            r.setMandatoryHashtags(req.mandatoryHashtags());
            r.setPublicationSchedule(req.publicationSchedule());
            r.setBrandGuidelines(req.brandGuidelines());
            requirements.save(r);
        }
        sync(formats, formats.findByCampaignIdOrderByCreatedAt(id), campaign.getContentFormats(),
                ContentFormat::id, ContentFormatJpaEntity::getId, f -> new ContentFormatJpaEntity(f.id(), id),
                (f, ent) -> ent.setFormat(f.format()));
        sync(targetPlatforms, targetPlatforms.findByCampaignIdOrderByCreatedAt(id), campaign.getTargetPlatforms(),
                TargetPlatform::id, TargetPlatformJpaEntity::getId, p -> new TargetPlatformJpaEntity(p.id(), id),
                (p, ent) -> ent.setPlatform(p.platform()));
        sync(kpis, kpis.findByCampaignIdOrderByCreatedAt(id), campaign.getKpis(),
                Kpi::id, KpiJpaEntity::getId, k -> new KpiJpaEntity(k.id(), id),
                (k, ent) -> {
                    ent.setKpiName(k.kpiName());
                    ent.setTargetValue(k.targetValue());
                });
        sync(milestones, milestones.findByCampaignIdOrderByDueDateAscCreatedAtAsc(id), campaign.getMilestones(),
                Milestone::id, MilestoneJpaEntity::getId, m -> new MilestoneJpaEntity(m.id(), id),
                (m, ent) -> {
                    ent.setName(m.name());
                    ent.setDueDate(m.dueDate());
                    ent.setWeightPercent(m.weightPercent());
                });
        campaigns.flush();
        return findById(id).orElseThrow();
    }

    @Override
    @Transactional
    public BudgetChange saveBudgetChange(BudgetChange change) {
        BudgetChangeJpaEntity e = new BudgetChangeJpaEntity(change.id(), change.campaignId());
        e.setOldBudget(change.oldBudget());
        e.setNewBudget(change.newBudget());
        e.setReason(change.reason());
        return toDomain(budgetChanges.saveAndFlush(e));
    }

    @Override
    public List<BudgetChange> findBudgetChanges(UUID campaignId) {
        return budgetChanges.findByCampaignIdOrderByCreatedAt(campaignId).stream().map(this::toDomain).toList();
    }

    /** Đồng bộ bảng con theo id: xoá row không còn trong domain, ghi phần còn lại. */
    private static <D, E extends AuditableJpaEntity> void sync(JpaRepository<E, UUID> repo, List<E> existing,
                                                               List<D> wanted, Function<D, UUID> domainId,
                                                               Function<E, UUID> entityId,
                                                               Function<D, E> create, BiConsumer<D, E> copy) {
        Map<UUID, E> byId = existing.stream().collect(Collectors.toMap(entityId, Function.identity()));
        Set<UUID> keep = wanted.stream().map(domainId).collect(Collectors.toSet());
        repo.deleteAll(existing.stream().filter(e -> !keep.contains(entityId.apply(e))).toList());
        for (D item : wanted) {
            E e = byId.getOrDefault(domainId.apply(item), null);
            if (e == null) {
                e = create.apply(item);
            }
            copy.accept(item, e);
            repo.save(e);
        }
    }

    private Campaign toDomain(CampaignJpaEntity e) {
        UUID id = e.getId();
        Requirement requirement = requirements.findByCampaignId(id)
                .map(r -> new Requirement(r.getId(), r.getMandatoryHashtags(), r.getPublicationSchedule(),
                        r.getBrandGuidelines(), r.toAuditInfo()))
                .orElse(null);
        List<ContentFormat> contentFormats = formats.findByCampaignIdOrderByCreatedAt(id).stream()
                .map(f -> new ContentFormat(f.getId(), f.getFormat(), f.toAuditInfo()))
                .toList();
        List<TargetPlatform> platforms = targetPlatforms.findByCampaignIdOrderByCreatedAt(id).stream()
                .map(p -> new TargetPlatform(p.getId(), p.getPlatform(), p.toAuditInfo()))
                .toList();
        List<Kpi> kpiList = kpis.findByCampaignIdOrderByCreatedAt(id).stream()
                .map(k -> new Kpi(k.getId(), k.getKpiName(), k.getTargetValue(), k.toAuditInfo()))
                .toList();
        List<Milestone> milestoneList = milestones.findByCampaignIdOrderByDueDateAscCreatedAtAsc(id).stream()
                .map(m -> new Milestone(m.getId(), m.getName(), m.getDueDate(), m.getWeightPercent(),
                        m.toAuditInfo()))
                .toList();
        CampaignDetails details = new CampaignDetails(e.getName(), e.getObjective(), e.getBudget(),
                e.getRequiredKocQty(), e.getPaymentModel() == null ? null : PaymentModel.fromCode(e.getPaymentModel()),
                e.getStartDate(), e.getEndDate(),
                platforms.stream().map(TargetPlatform::platform).toList());
        return Campaign.restore(id, e.getBusinessId(), details, CampaignStatus.fromCode(e.getStatus()), requirement,
                contentFormats, platforms, kpiList, milestoneList, e.toAuditInfo());
    }

    private BudgetChange toDomain(BudgetChangeJpaEntity e) {
        return new BudgetChange(e.getId(), e.getCampaignId(), e.getOldBudget(), e.getNewBudget(), e.getReason(),
                e.toAuditInfo());
    }
}
