package com.coreflows.campaign.core.application.port.out;

import java.util.UUID;

public interface IdentityInternalPort {
    UUID userIdByBusinessProfile(UUID businessProfileId);
    UUID userIdByKocProfile(UUID kocProfileId);
    UserIdAndEmail userIdAndEmailByKocProfile(UUID kocProfileId);

    record UserIdAndEmail(UUID userId, String email) {
    }
}