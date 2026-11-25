package com.coreflows.campaign.core.domain.model;

import java.security.SecureRandom;
import java.util.function.Predicate;

public final class CampaignCodeGenerator {
    private static final String PREFIX = "CPN";
    private static final SecureRandom RANDOM = new SecureRandom();
    private CampaignCodeGenerator() {}
    public static String generate(Predicate<String> isDuplicate) {
        for (int attempt = 0; attempt < 100; attempt++) {
            String code = PREFIX + String.format("%06d", RANDOM.nextInt(1_000_000));
            if (!isDuplicate.test(code)) return code;
        }
        throw new IllegalStateException("Khong the sinh ma Campaign duy nhat sau 100 lan thu");
    }
}