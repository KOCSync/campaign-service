package com.coreflows.campaign.core.application.service;

import com.coreflows.campaign.core.application.port.in.Actor;
import com.coreflows.campaign.core.application.port.in.StatsUseCase;
import com.coreflows.campaign.core.application.port.out.StatsQueryPort;
import com.coreflows.campaign.core.application.port.out.StatsQueryPort.ScoreRow;
import com.coreflows.campaign.core.domain.exception.OperationNotPermittedException;
import com.coreflows.campaign.core.domain.model.UserRole;

import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Chỉ đọc. Không đổi trạng thái gì. */
public class StatsService implements StatsUseCase {

    private final StatsQueryPort query;

    public StatsService(StatsQueryPort query) {
        this.query = Objects.requireNonNull(query, "query");
    }

    @Override
    public BusinessStats business(Actor actor) {
        if (actor == null || actor.role() != UserRole.BUSINESS || actor.businessProfileId() == null) {
            throw new OperationNotPermittedException("Chỉ tài khoản doanh nghiệp đã có hồ sơ xem được số liệu này");
        }
        UUID businessId = actor.businessProfileId();
        return new BusinessStats(query.campaignsOfBusiness(businessId), query.tasksOfBusiness(businessId),
                query.invitationsOfBusiness(businessId));
    }

    @Override
    public KocStats koc(Actor actor) {
        if (actor == null || actor.role() != UserRole.KOC || actor.kocProfileId() == null) {
            throw new OperationNotPermittedException("Chỉ tài khoản KOC đã có hồ sơ xem được số liệu này");
        }
        UUID kocId = actor.kocProfileId();
        var joined = query.campaignsJoinedByKoc(kocId);
        Set<UUID> joinedIds = new HashSet<>();
        joined.forEach(j -> joinedIds.add(j.campaignId()));

        Map<UUID, ScoreRow> latest = new LinkedHashMap<>();
        query.scoresOfKoc(kocId).stream()
                .filter(s -> joinedIds.contains(s.campaignId()) && s.score() != null)
                .sorted(Comparator.comparing(ScoreRow::computedAt, Comparator.nullsFirst(Comparator.naturalOrder())))
                .forEach(s -> latest.put(s.campaignId(), s));   // bản sau ghi đè → còn bản mới nhất
        List<LatestScore> scores = latest.values().stream()
                .map(s -> new LatestScore(s.campaignId(), s.score(), s.computedAt())).toList();
        return new KocStats(joined, scores);
    }
}
