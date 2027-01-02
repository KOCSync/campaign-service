package com.coreflows.campaign.infra.persistence;

import com.coreflows.campaign.core.application.port.in.Actor;
import com.coreflows.campaign.core.application.port.out.Repositories.CampaignRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.InvitationRepositoryPort;
import com.coreflows.campaign.core.application.port.out.Repositories.WorkspaceRepositoryPort;
import com.coreflows.campaign.core.application.port.out.TransactionPort;
import com.coreflows.campaign.core.application.service.CampaignService;
import com.coreflows.campaign.core.application.service.RecruitmentService;
import com.coreflows.campaign.core.domain.exception.ConflictException;
import com.coreflows.campaign.core.domain.exception.DomainRuleViolationException;
import com.coreflows.campaign.core.domain.model.Campaign;
import com.coreflows.campaign.core.domain.model.CampaignChildren.BudgetChange;
import com.coreflows.campaign.core.domain.model.CampaignDetails;
import com.coreflows.campaign.core.domain.model.CampaignStatus;
import com.coreflows.campaign.core.domain.model.Invitation;
import com.coreflows.campaign.core.domain.model.InvitationStatus;
import com.coreflows.campaign.core.domain.model.PaymentModel;
import com.coreflows.campaign.core.domain.model.UserRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Race condition trên DB thật có khoá dòng (SELECT ... FOR UPDATE): nhiều KOC nhận lời cùng lúc, và đổi ngân sách song
 * song với nhận lời. Dùng H2 (MODE=PostgreSQL) vì máy dev / CI không có Docker cho Testcontainers Postgres.
 * <p>Giới hạn: H2 khoá dòng theo MVStore, không giống hệt Postgres (mức cô lập, thông báo deadlock). Test chứng minh
 * code luôn khoá dòng campaign trước khi đọc/đếm lời mời — điều kiện đủ để Postgres tuần tự hoá như nhau.
 */
@SpringBootTest(classes = RecruitmentConcurrencyDbTest.DbTestApp.class, properties = {
        "spring.datasource.url=jdbc:h2:mem:campaign_race;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;"
                + "DEFAULT_NULL_ORDERING=HIGH;LOCK_TIMEOUT=20000;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.datasource.hikari.maximum-pool-size=16",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.open-in-view=false",
        "spring.liquibase.enabled=false"
})
class RecruitmentConcurrencyDbTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @ComponentScan(basePackageClasses = PersistenceConfig.class)
    static class DbTestApp {
        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }
    }

    private static final int THREADS = 6;

    @Autowired
    private CampaignRepositoryPort campaigns;
    @Autowired
    private InvitationRepositoryPort invitations;
    @Autowired
    private WorkspaceRepositoryPort workspaces;
    @Autowired
    private TransactionPort tx;

    private final UUID businessId = UUID.randomUUID();
    private final Actor business = new Actor(UUID.randomUUID(), UserRole.BUSINESS, businessId, null);
    private RecruitmentService recruitment;
    private CampaignService campaignService;

    @BeforeEach
    void services() {
        Clock clock = Clock.systemUTC();
        recruitment = new RecruitmentService(campaigns, invitations, workspaces, tx, clock, id -> true);
        campaignService = new CampaignService(campaigns, invitations, workspaces, tx, clock);
        campaignService.setFunding(id -> 0L); // chưa nạp tiền
    }

    /** 6 KOC bấm nhận lời cùng lúc khi chỉ còn 1 chỗ → đúng 1 người vào, 5 người nhận 409, chỉ 1 workspace. */
    @RepeatedTest(5)
    void onlyOneKocGetsTheLastSlot() throws Exception {
        Campaign campaign = recruitingCampaign("100000000", 1);
        List<Invitation> pending = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            pending.add(pendingInvitation(campaign, 200_000));
        }

        List<Callable<Object>> calls = new ArrayList<>();
        for (Invitation inv : pending) {
            calls.add(() -> recruitment.accept(kocOf(inv), inv.getId()));
        }
        List<Object> results = runTogether(calls);

        assertThat(results.stream().filter(r -> !(r instanceof Throwable)).count()).isEqualTo(1);
        assertThat(results.stream().filter(r -> r instanceof ConflictException).count()).isEqualTo(THREADS - 1);
        assertThat(invitations.countByCampaignIdAndStatus(campaign.getId(), InvitationStatus.ACCEPTED)).isEqualTo(1);
        assertThat(workspaces.findByCampaignId(campaign.getId())).hasSize(1);
    }

    /** 2 chỗ trống, 6 KOC cùng lúc → đúng 2 người vào. */
    @RepeatedTest(3)
    void twoSlotsTwoWinners() throws Exception {
        Campaign campaign = recruitingCampaign("100000000", 2);
        List<Callable<Object>> calls = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            Invitation inv = pendingInvitation(campaign, 200_000);
            calls.add(() -> recruitment.accept(kocOf(inv), inv.getId()));
        }
        List<Object> results = runTogether(calls);
        assertThat(results.stream().filter(r -> !(r instanceof Throwable)).count()).isEqualTo(2);
        assertThat(invitations.countByCampaignIdAndStatus(campaign.getId(), InvitationStatus.ACCEPTED)).isEqualTo(2);
    }

    /**
     * Giảm ngân sách song song với 4 KOC nhận lời: dù thứ tự nào, sau cùng tổng thù lao ACCEPTED ≤ ngân sách cuối; nếu
     * đổi ngân sách thành công thì không còn lời mời PENDING và không lời mời nào được nhận sau khi đã bị huỷ.
     */
    @RepeatedTest(10)
    void decreaseBudgetRacingWithAcceptsKeepsAcceptedWithinBudget() throws Exception {
        // 4 KOC × 100.000 tối thiểu = 400.000 → giảm về 400.000 hợp lệ theo rule tối thiểu; 4 chỗ nên không ai bị 409.
        Campaign campaign = recruitingCampaign("1000000", 4);
        List<Invitation> pending = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            pending.add(pendingInvitation(campaign, 200_000));
        }
        List<Callable<Object>> calls = new ArrayList<>();
        calls.add(() -> campaignService.changeBudget(business, campaign.getId(), new BigDecimal("400000"), "giảm"));
        for (Invitation inv : pending) {
            calls.add(() -> recruitment.accept(kocOf(inv), inv.getId()));
        }
        List<Object> results = runTogether(calls);

        Object change = results.get(0);
        BigDecimal finalBudget = campaigns.findById(campaign.getId()).orElseThrow().getDetails().budget();
        List<Invitation> after = invitations.findByCampaignId(campaign.getId());
        long acceptedTotal = after.stream().filter(i -> i.getStatus() == InvitationStatus.ACCEPTED)
                .mapToLong(Invitation::getOfferedFee).sum();

        assertThat(BigDecimal.valueOf(acceptedTotal)).isLessThanOrEqualTo(finalBudget);
        if (change instanceof Throwable t) {
            // đã có ≥ 3 KOC nhận (600k > 400k) trước khi đổi → đổi bị chặn, ngân sách giữ nguyên
            assertThat(t).isInstanceOf(DomainRuleViolationException.class)
                    .hasMessageContaining("Ngân sách mới nhỏ hơn tổng thù lao KOC đã nhận lời");
            assertThat(finalBudget).isEqualByComparingTo("1000000");
            assertThat(acceptedTotal).isGreaterThan(400_000);
        } else {
            assertThat(finalBudget).isEqualByComparingTo("400000");
            assertThat(after).noneMatch(i -> i.getStatus() == InvitationStatus.PENDING);
            assertThat(after).allMatch(i -> i.getStatus() == InvitationStatus.ACCEPTED
                    || i.getStatus() == InvitationStatus.CANCELLED);
            // KOC thua cuộc nhận lỗi "Invitation is already cancelled", không ai nhận được lời mời đã huỷ
            long losers = results.subList(1, results.size()).stream().filter(r -> r instanceof Throwable).count();
            assertThat(losers).isEqualTo(after.stream()
                    .filter(i -> i.getStatus() == InvitationStatus.CANCELLED).count());
        }
        assertThat(workspaces.findByCampaignId(campaign.getId())).hasSize((int) after.stream()
                .filter(i -> i.getStatus() == InvitationStatus.ACCEPTED).count());
    }

    /** Tăng ngân sách song song với nhận lời: đổi luôn thành công, lời mời chưa kịp nhận bị huỷ hết. */
    @RepeatedTest(5)
    void increaseBudgetRacingWithAcceptsRevokesTheRest() throws Exception {
        Campaign campaign = recruitingCampaign("1000000", 10);
        List<Callable<Object>> calls = new ArrayList<>();
        calls.add(() -> campaignService.changeBudget(business, campaign.getId(), new BigDecimal("2000000"), "tăng"));
        for (int i = 0; i < 5; i++) {
            Invitation inv = pendingInvitation(campaign, 200_000);
            calls.add(() -> recruitment.accept(kocOf(inv), inv.getId()));
        }
        List<Object> results = runTogether(calls);
        assertThat(results.get(0)).isNotInstanceOf(Throwable.class);
        List<Invitation> after = invitations.findByCampaignId(campaign.getId());
        assertThat(after).noneMatch(i -> i.getStatus() == InvitationStatus.PENDING);
        long wins = results.subList(1, results.size()).stream().filter(r -> !(r instanceof Throwable)).count();
        assertThat(after.stream().filter(i -> i.getStatus() == InvitationStatus.ACCEPTED).count()).isEqualTo(wins);
    }

    /** Mời song song: tổng ACCEPTED + PENDING không vượt ngân sách. */
    @RepeatedTest(5)
    void concurrentInvitesNeverExceedBudget() throws Exception {
        Campaign campaign = recruitingCampaign("1000000", 10);
        List<Callable<Object>> calls = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            UUID koc = UUID.randomUUID();
            calls.add(() -> recruitment.invite(business, campaign.getId(), koc, 300_000,
                    Instant.now().plus(1, ChronoUnit.DAYS)));
        }
        List<Object> results = runTogether(calls);
        assertThat(results.stream().filter(r -> !(r instanceof Throwable)).count()).isEqualTo(3); // 3 × 300k ≤ 1M
        long open = invitations.findByCampaignId(campaign.getId()).stream()
                .filter(i -> i.getStatus() == InvitationStatus.PENDING).mapToLong(Invitation::getOfferedFee).sum();
        assertThat(open).isEqualTo(900_000);
    }

    /**
     * Mời KOC song song với đổi ngân sách (có sẵn 2 lời mời chờ): lời mời tạo TRƯỚC lần đổi bị huỷ, lời mời tạo SAU giữ
     * PENDING; sau cùng tổng ACCEPTED + PENDING ≤ ngân sách cuối.
     */
    @RepeatedTest(10)
    void invitesRacingWithBudgetChangeStayWithinFinalBudget() throws Exception {
        Campaign campaign = recruitingCampaign("1000000", 10);
        pendingInvitation(campaign, 200_000);
        pendingInvitation(campaign, 200_000);
        List<Callable<Object>> calls = new ArrayList<>();
        calls.add(() -> campaignService.changeBudget(business, campaign.getId(), new BigDecimal("1200000"), "tăng"));
        for (int i = 0; i < 5; i++) {
            UUID koc = UUID.randomUUID();
            calls.add(() -> recruitment.invite(business, campaign.getId(), koc, 300_000,
                    Instant.now().plus(1, ChronoUnit.DAYS)));
        }
        List<Object> results = runTogether(calls);
        assertThat(results.get(0)).isNotInstanceOf(Throwable.class);
        BudgetChange change = (BudgetChange) results.get(0);
        BigDecimal finalBudget = campaigns.findById(campaign.getId()).orElseThrow().getDetails().budget();
        assertThat(finalBudget).isEqualByComparingTo("1200000");
        List<Invitation> after = invitations.findByCampaignId(campaign.getId());
        long open = after.stream().filter(i -> i.getStatus() == InvitationStatus.PENDING
                || i.getStatus() == InvitationStatus.ACCEPTED).mapToLong(Invitation::getOfferedFee).sum();
        assertThat(BigDecimal.valueOf(open)).isLessThanOrEqualTo(finalBudget);
        // 2 lời mời có sẵn (200k) luôn tạo trước lần đổi → luôn bị huỷ
        assertThat(after.stream().filter(i -> i.getOfferedFee() == 200_000)
                .allMatch(i -> i.getStatus() == InvitationStatus.CANCELLED)).isTrue();
        // mọi lời mời còn PENDING là lời mời mới (300k) tạo sau khi đổi
        assertThat(after.stream().filter(i -> i.getStatus() == InvitationStatus.PENDING)
                .allMatch(i -> i.getOfferedFee() == 300_000)).isTrue();
        assertThat(change.newBudget()).isEqualByComparingTo("1200000");
    }

    // ------------------------------------------------------------------ helpers

    /** Cột completed_at: lưu khi complete, đọc lại đúng; campaign chưa hoàn thành để null. */
    @org.junit.jupiter.api.Test
    void completedAtRoundTrip() {
        Campaign c = recruitingCampaign("100000000", 1);
        assertThat(campaigns.findById(c.getId()).orElseThrow().getCompletedAt()).isNull();
        Campaign active = campaigns.save(Campaign.restore(c.getId(), c.getCode(), c.getBusinessId(), c.getDetails(),
                CampaignStatus.ACTIVE, c.getRequirement(), c.getContentFormats(), c.getKpis(), c.getMilestones(),
                c.getStopReason(), c.getMinFeePerKoc(), c.getAudit()));
        Instant before = Instant.now().minusSeconds(1);
        campaignService.complete(business, active.getId());
        Campaign reloaded = campaigns.findById(c.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(CampaignStatus.COMPLETED);
        assertThat(reloaded.getCompletedAt()).isAfter(before).isBeforeOrEqualTo(Instant.now());
    }

    private Campaign recruitingCampaign(String budget, int kocQty) {
        Campaign c = Campaign.draft(businessId, "CPN" + UUID.randomUUID().toString().substring(0, 8),
                new CampaignDetails("Race", "PR", new BigDecimal(budget), kocQty, PaymentModel.FIXED,
                        LocalDate.now().plusDays(1), LocalDate.now().plusDays(30), List.of("tiktok")), 100_000L);
        c.replaceContentFormats(List.of("video"));
        c.submitForRecruitment();
        Campaign saved = campaigns.save(c);
        assertThat(saved.getStatus()).isEqualTo(CampaignStatus.READY_TO_RECRUIT);
        return saved;
    }

    private Invitation pendingInvitation(Campaign campaign, long fee) {
        return invitations.save(Invitation.send(campaign.getId(), UUID.randomUUID(), fee,
                Instant.now().plus(1, ChronoUnit.DAYS), Instant.now()));
    }

    private static Actor kocOf(Invitation inv) {
        return new Actor(UUID.randomUUID(), UserRole.KOC, null, inv.getKocId());
    }

    /** Chạy mọi lệnh cùng lúc (chung 1 cổng xuất phát); kết quả theo đúng thứ tự, lỗi trả về dạng Throwable. */
    private static List<Object> runTogether(List<Callable<Object>> calls) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(calls.size());
        CountDownLatch ready = new CountDownLatch(calls.size());
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (Callable<Object> call : calls) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    try {
                        return call.call();
                    } catch (Throwable t) {
                        return t;
                    }
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            List<Object> results = new ArrayList<>();
            for (Future<Object> f : futures) {
                results.add(f.get(60, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }
}
