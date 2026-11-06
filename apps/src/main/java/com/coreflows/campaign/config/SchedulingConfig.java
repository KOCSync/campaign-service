package com.coreflows.campaign.config;

import com.coreflows.campaign.core.application.port.in.CollaborationUseCase;
import com.coreflows.campaign.core.application.port.in.RecruitmentUseCase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Job hệ thống: hết hạn lời mời (BR-2.2), gắn cờ task quá hạn (BR-5.3).
 * Chạy trùng trên nhiều replica vẫn an toàn (chỉ đổi row chưa đổi); tắt bằng CAMPAIGN_JOBS_ENABLED=false.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "campaign.jobs.enabled", havingValue = "true", matchIfMissing = true)
public class SchedulingConfig {

    private static final Logger log = LoggerFactory.getLogger(SchedulingConfig.class);

    private final RecruitmentUseCase recruitment;
    private final CollaborationUseCase collaboration;

    public SchedulingConfig(RecruitmentUseCase recruitment, CollaborationUseCase collaboration) {
        this.recruitment = recruitment;
        this.collaboration = collaboration;
    }

    @Scheduled(fixedDelayString = "${campaign.jobs.interval:PT1M}")
    void expireInvitations() {
        int expired = recruitment.expireOverdueInvitations();
        if (expired > 0) {
            log.info("Expired {} invitation(s) past response deadline", expired);
        }
    }

    @Scheduled(fixedDelayString = "${campaign.jobs.interval:PT1M}")
    void flagOverdueTasks() {
        int flagged = collaboration.flagOverdueTasks();
        if (flagged > 0) {
            log.info("Flagged {} task(s) as overdue", flagged);
        }
    }
}
