package com.coreflows.campaign.api.web;

import com.coreflows.campaign.api.security.SecurityConfig;
import com.coreflows.campaign.core.application.port.in.CollaborationUseCase;
import com.coreflows.campaign.core.application.port.in.RecruitmentUseCase;
import com.coreflows.campaign.core.application.port.in.ScoringUseCase;
import com.coreflows.campaign.core.application.port.in.StatsUseCase;
import com.coreflows.campaign.core.application.port.in.CampaignStatusQuery;
import com.coreflows.campaign.core.application.service.CampaignService;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * Nền chung cho test dữ liệu request: nạp mọi controller + SecurityConfig + GlobalExceptionHandler thật,
 * mock toàn bộ use case. JWT đi qua filter chain thật (Bearer token → JwtDecoder mock → converter role thật),
 * nên 401/403 đúng như khi chạy.
 */
@WebMvcTest
@Import({SecurityConfig.class, GlobalExceptionHandler.class})
@TestPropertySource(properties = {
        "campaign.notification.internal-secret=" + ApiRequestTestBase.INTERNAL_SECRET,
        "spring.jackson.mapper.accept-case-insensitive-enums=true",
        // Giữ đồng bộ với apps/src/main/resources/application.yml
        "spring.jackson.deserialization.accept-float-as-int=false",
        "spring.jackson.deserialization.fail-on-numbers-for-enums=true"
})
abstract class ApiRequestTestBase {

    static final String INTERNAL_SECRET = "test-internal-secret";

    static final String BUSINESS = "business";
    static final String KOC = "koc";
    static final String ADMIN = "admin";
    static final String MODERATOR = "moderator";
    /** Token hợp lệ về chữ ký nhưng không có claim role. */
    static final String NO_ROLE = "no-role";
    /** Token bị JwtDecoder từ chối (hết hạn / sai chữ ký). */
    static final String INVALID = "invalid";

    static final UUID USER_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    static final UUID BUSINESS_PROFILE_ID = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
    static final UUID KOC_PROFILE_ID = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
    static final UUID ID = UUID.fromString("11111111-1111-1111-1111-111111111111");

    @Autowired
    MockMvc mvc;

    @MockitoBean
    JwtDecoder jwtDecoder;
    @MockitoBean
    CampaignService campaigns;
    @MockitoBean
    RecruitmentUseCase recruitment;
    @MockitoBean
    CollaborationUseCase collaboration;
    @MockitoBean
    ScoringUseCase scoring;
    @MockitoBean
    StatsUseCase stats;
    @MockitoBean
    CampaignStatusQuery campaignStatuses;

    @BeforeEach
    void stubJwt() {
        when(jwtDecoder.decode(anyString())).thenAnswer(inv -> {
            String bearer = inv.getArgument(0);
            return switch (bearer) {
                case BUSINESS -> jwt(bearer, Map.of("role", "business",
                        "business_profile_id", BUSINESS_PROFILE_ID.toString()));
                case KOC -> jwt(bearer, Map.of("role", "koc", "koc_profile_id", KOC_PROFILE_ID.toString()));
                case ADMIN -> jwt(bearer, Map.of("role", "admin"));
                case MODERATOR -> jwt(bearer, Map.of("role", "moderator"));
                case NO_ROLE -> jwt(bearer, Map.of("scope", "none"));
                default -> throw new BadJwtException("invalid token");
            };
        });
    }

    private static Jwt jwt(String token, Map<String, Object> claims) {
        Jwt.Builder b = Jwt.withTokenValue(token).header("alg", "RS256").subject(USER_ID.toString())
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(600));
        claims.forEach(b::claim);
        return b.build();
    }

    /** Gắn Bearer token theo vai trò. */
    static MockHttpServletRequestBuilder as(String role, MockHttpServletRequestBuilder req) {
        return req.header("Authorization", "Bearer " + role);
    }

    static MockHttpServletRequestBuilder json(String role, MockHttpServletRequestBuilder req, String body) {
        return as(role, req).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    /** Chuỗi dài đúng n ký tự. */
    static String str(int n) {
        return "a".repeat(n);
    }
}
