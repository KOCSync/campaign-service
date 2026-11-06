package com.coreflows.campaign.api.security;

import com.coreflows.campaign.core.application.port.in.Actor;
import com.coreflows.campaign.core.domain.model.UserRole;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.UUID;

/** Claim trong access token của identity-service (identity: TokenClaims). */
public final class JwtClaims {

    public static final String ROLE = "role";
    public static final String BUSINESS_PROFILE_ID = "business_profile_id";
    public static final String KOC_PROFILE_ID = "koc_profile_id";

    private JwtClaims() {
    }

    public static Actor toActor(Jwt jwt) {
        return new Actor(UUID.fromString(jwt.getSubject()), UserRole.fromCode(jwt.getClaimAsString(ROLE)),
                uuidClaim(jwt, BUSINESS_PROFILE_ID), uuidClaim(jwt, KOC_PROFILE_ID));
    }

    private static UUID uuidClaim(Jwt jwt, String name) {
        String value = jwt.getClaimAsString(name);
        return value == null ? null : UUID.fromString(value);
    }
}
