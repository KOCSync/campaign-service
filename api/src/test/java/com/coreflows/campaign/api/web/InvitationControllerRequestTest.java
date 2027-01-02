package com.coreflows.campaign.api.web;

import com.coreflows.campaign.core.application.port.in.PageResult;
import com.coreflows.campaign.core.domain.exception.ConflictException;
import com.coreflows.campaign.core.domain.exception.DomainRuleViolationException;
import com.coreflows.campaign.core.domain.exception.NotFoundException;
import com.coreflows.campaign.core.domain.exception.OperationNotPermittedException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.hasKey;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Lời mời KOC — InvitationController. */
class InvitationControllerRequestTest extends ApiRequestTestBase {

    private static final String INVITE_URL = "/api/v1/campaigns/" + ID + "/invitations";
    private static final String FUTURE = Instant.now().plusSeconds(86_400).toString();
    private static final String VALID_INVITE = "{\"kocId\":\"" + KOC_PROFILE_ID + "\",\"offeredFee\":500000,"
            + "\"responseDeadline\":\"" + FUTURE + "\"}";

    @BeforeEach
    void stubHappy() {
        when(recruitment.invite(any(), any(), any(), anyLong(), any())).thenReturn(Fixtures.invitation());
        when(recruitment.campaignHasAvailableSlots(any())).thenReturn(true);
        when(recruitment.listByKocId(any(), any())).thenReturn(List.of(Fixtures.invitation()));
        when(recruitment.listByCampaign(any(), any())).thenReturn(List.of(Fixtures.invitation()));
        when(recruitment.listMine(any(), any(), any()))
                .thenReturn(new PageResult<>(List.of(Fixtures.invitation()), 0, 20, 1));
        when(recruitment.accept(any(), any())).thenReturn(Fixtures.workspace());
        when(recruitment.decline(any(), any())).thenReturn(Fixtures.invitation());
        when(collaboration.findWorkspacesByInvitationIds(any())).thenReturn(Map.of());
        when(collaboration.get(any(), any())).thenReturn(Fixtures.workspaceView());
    }

    // ============================================================ POST /campaigns/{id}/invitations
    @Nested
    @DisplayName("POST /campaigns/{campaignId}/invitations — mời KOC")
    class Invite {

        @Test
        void happy_201() throws Exception {
            mvc.perform(json(BUSINESS, post(INVITE_URL), VALID_INVITE))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.kocId").value(KOC_PROFILE_ID.toString()))
                    .andExpect(jsonPath("$.offeredFee").value(500000))
                    .andExpect(jsonPath("$.status").value("PENDING"))
                    .andExpect(jsonPath("$.available").value(true));
            verify(recruitment).invite(any(), eq(ID), eq(KOC_PROFILE_ID), eq(500_000L), any());
        }

        @Test
        void bien_offeredFee_1_va_long_max_hop_le() throws Exception {
            mvc.perform(json(BUSINESS, post(INVITE_URL), VALID_INVITE.replace("500000", "1"))).andExpect(status().isCreated());
            mvc.perform(json(BUSINESS, post(INVITE_URL), VALID_INVITE.replace("500000", String.valueOf(Long.MAX_VALUE))))
                    .andExpect(status().isCreated());
        }

        @ParameterizedTest(name = "thiếu dữ liệu: {0}")
        @ValueSource(strings = {
                "{}",
                "{\"offeredFee\":1,\"responseDeadline\":\"2099-01-01T00:00:00Z\"}",                     // thiếu kocId
                "{\"kocId\":null,\"offeredFee\":1,\"responseDeadline\":\"2099-01-01T00:00:00Z\"}",
                "{\"kocId\":\"00000000-0000-0000-0000-0000000000c1\",\"responseDeadline\":\"2099-01-01T00:00:00Z\"}", // thiếu fee → 0
                "{\"kocId\":\"00000000-0000-0000-0000-0000000000c1\",\"offeredFee\":1}",                   // thiếu deadline
                "{\"kocId\":\"00000000-0000-0000-0000-0000000000c1\",\"offeredFee\":1,\"responseDeadline\":null}"
        })
        void thieu_du_lieu_400(String body) throws Exception {
            mvc.perform(json(BUSINESS, post(INVITE_URL), body)).andExpect(status().isBadRequest());
            verify(recruitment, never()).invite(any(), any(), any(), anyLong(), any());
        }

        @ParameterizedTest(name = "sai format: {0}")
        @ValueSource(strings = {
                "{\"kocId\":\"abc\",\"offeredFee\":1,\"responseDeadline\":\"2099-01-01T00:00:00Z\"}",
                "{\"kocId\":123,\"offeredFee\":1,\"responseDeadline\":\"2099-01-01T00:00:00Z\"}",
                "{\"kocId\":\"00000000-0000-0000-0000-0000000000c1\",\"offeredFee\":\"nam tram\",\"responseDeadline\":\"2099-01-01T00:00:00Z\"}",
                "{\"kocId\":\"00000000-0000-0000-0000-0000000000c1\",\"offeredFee\":99999999999999999999,\"responseDeadline\":\"2099-01-01T00:00:00Z\"}",
                "{\"kocId\":\"00000000-0000-0000-0000-0000000000c1\",\"offeredFee\":null,\"responseDeadline\":\"2099-01-01T00:00:00Z\"}",
                "{\"kocId\":\"00000000-0000-0000-0000-0000000000c1\",\"offeredFee\":1,\"responseDeadline\":\"2099-01-01\"}",
                "{\"kocId\":\"00000000-0000-0000-0000-0000000000c1\",\"offeredFee\":1,\"responseDeadline\":\"01/01/2099 10:00\"}",
                "{\"kocId\":\"00000000-0000-0000-0000-0000000000c1\",\"offeredFee\":1,\"responseDeadline\":\"ngay mai\"}",
                "{\"kocId\":\"00000000-0000-0000-0000-0000000000c1\",\"offeredFee\":1"
        })
        void sai_format_400(String body) throws Exception {
            mvc.perform(json(BUSINESS, post(INVITE_URL), body)).andExpect(status().isBadRequest());
            verify(recruitment, never()).invite(any(), any(), any(), anyLong(), any());
        }

        @ParameterizedTest(name = "ngoài khoảng: fee={0}")
        @ValueSource(longs = {0, -1, Long.MIN_VALUE})
        void offeredFee_khong_duong_400(long fee) throws Exception {
            mvc.perform(json(BUSINESS, post(INVITE_URL), VALID_INVITE.replace("500000", String.valueOf(fee))))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors", hasKey("offeredFee")));
        }

        @ParameterizedTest(name = "deadline không ở tương lai: {0}")
        @ValueSource(strings = {"2020-01-01T00:00:00Z", "1970-01-01T00:00:00Z"})
        void responseDeadline_qua_khu_400(String deadline) throws Exception {
            mvc.perform(json(BUSINESS, post(INVITE_URL), VALID_INVITE.replace(FUTURE, deadline)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors", hasKey("responseDeadline")));
        }

        @Test
        void campaignId_sai_400() throws Exception {
            mvc.perform(json(BUSINESS, post("/api/v1/campaigns/xyz/invitations"), VALID_INVITE))
                    .andExpect(status().isBadRequest());
        }

        @Test
        void loi_nghiep_vu_map_status() throws Exception {
            when(recruitment.invite(any(), any(), any(), anyLong(), any()))
                    .thenThrow(new NotFoundException("Campaign", ID))
                    .thenThrow(new ConflictException("KOC đã được mời"))
                    .thenThrow(new DomainRuleViolationException("KOC chưa xác minh MXH"))
                    .thenThrow(new OperationNotPermittedException("Not your campaign"));
            mvc.perform(json(BUSINESS, post(INVITE_URL), VALID_INVITE)).andExpect(status().isNotFound());
            mvc.perform(json(BUSINESS, post(INVITE_URL), VALID_INVITE)).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.detail").value("KOC đã được mời"));
            mvc.perform(json(BUSINESS, post(INVITE_URL), VALID_INVITE)).andExpect(status().isUnprocessableEntity());
            mvc.perform(json(BUSINESS, post(INVITE_URL), VALID_INVITE)).andExpect(status().isForbidden());
        }

        @ParameterizedTest
        @ValueSource(strings = {KOC, ADMIN, MODERATOR})
        void sai_role_403(String role) throws Exception {
            mvc.perform(json(role, post(INVITE_URL), VALID_INVITE)).andExpect(status().isForbidden());
        }

        @Test
        void khong_token_401() throws Exception {
            mvc.perform(post(INVITE_URL).contentType("application/json").content(VALID_INVITE))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        void offeredFee_so_thap_phan_phai_400() throws Exception {
            mvc.perform(json(BUSINESS, post(INVITE_URL), VALID_INVITE.replace("500000", "500000.5")))
                    .andExpect(status().isBadRequest());
        }
    }

    // ============================================================ GET /invitations?kocId=
    @Nested
    @DisplayName("GET /invitations?kocId=")
    class ListByKoc {

        @ParameterizedTest
        @ValueSource(strings = {BUSINESS, ADMIN, MODERATOR})
        void happy_200(String role) throws Exception {
            mvc.perform(as(role, get("/api/v1/invitations").param("kocId", KOC_PROFILE_ID.toString())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].kocId").value(KOC_PROFILE_ID.toString()));
        }

        @Test
        void thieu_kocId_400() throws Exception {
            mvc.perform(as(BUSINESS, get("/api/v1/invitations"))).andExpect(status().isBadRequest());
        }

        @ParameterizedTest
        @ValueSource(strings = {"", "abc", "1234"})
        void kocId_sai_400(String kocId) throws Exception {
            mvc.perform(as(BUSINESS, get("/api/v1/invitations").param("kocId", kocId)))
                    .andExpect(status().isBadRequest());
        }

        @Test
        void koc_403_khong_token_401() throws Exception {
            mvc.perform(as(KOC, get("/api/v1/invitations").param("kocId", ID.toString()))).andExpect(status().isForbidden());
            mvc.perform(get("/api/v1/invitations").param("kocId", ID.toString())).andExpect(status().isUnauthorized());
        }
    }

    // ============================================================ GET /campaigns/{id}/invitations
    @Nested
    @DisplayName("GET /campaigns/{campaignId}/invitations")
    class ListByCampaign {

        @ParameterizedTest
        @ValueSource(strings = {BUSINESS, ADMIN, MODERATOR})
        void happy_200(String role) throws Exception {
            mvc.perform(as(role, get(INVITE_URL))).andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].campaignId").value(ID.toString()));
        }

        @Test
        void campaignId_sai_400() throws Exception {
            mvc.perform(as(BUSINESS, get("/api/v1/campaigns/abc/invitations"))).andExpect(status().isBadRequest());
        }

        @Test
        void khong_phai_chu_403_va_khong_tim_thay_404() throws Exception {
            when(recruitment.listByCampaign(any(), any()))
                    .thenThrow(new OperationNotPermittedException("no"))
                    .thenThrow(new NotFoundException("Campaign", ID));
            mvc.perform(as(BUSINESS, get(INVITE_URL))).andExpect(status().isForbidden());
            mvc.perform(as(BUSINESS, get(INVITE_URL))).andExpect(status().isNotFound());
        }

        @Test
        void koc_403_khong_token_401() throws Exception {
            mvc.perform(as(KOC, get(INVITE_URL))).andExpect(status().isForbidden());
            mvc.perform(get(INVITE_URL)).andExpect(status().isUnauthorized());
        }
    }

    // ============================================================ GET /invitations/me
    @Nested
    @DisplayName("GET /invitations/me")
    class Mine {

        @Test
        void happy_200_mac_dinh_va_loc_status() throws Exception {
            mvc.perform(as(KOC, get("/api/v1/invitations/me"))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[0].status").value("PENDING"))
                    .andExpect(jsonPath("$.totalElements").value(1));
            mvc.perform(as(KOC, get("/api/v1/invitations/me").param("status", "ACCEPTED").param("page", "0")
                    .param("size", "1"))).andExpect(status().isOk());
        }

        @ParameterizedTest(name = "query sai: {0}={1}")
        @CsvSource({"status, FOO", "page, x", "size, y", "page, -1", "size, 0", "size, 101"})
        void query_sai_400(String name, String value) throws Exception {
            mvc.perform(as(KOC, get("/api/v1/invitations/me").param(name, value))).andExpect(status().isBadRequest());
        }

        @ParameterizedTest
        @ValueSource(strings = {BUSINESS, ADMIN})
        void sai_role_403(String role) throws Exception {
            mvc.perform(as(role, get("/api/v1/invitations/me"))).andExpect(status().isForbidden());
        }

        @Test
        void khong_token_401() throws Exception {
            mvc.perform(get("/api/v1/invitations/me")).andExpect(status().isUnauthorized());
        }
    }

    // ============================================================ POST /invitations/{id}/accept|decline
    @Nested
    @DisplayName("POST /invitations/{id}/accept|decline")
    class Respond {

        @Test
        void accept_happy_200_tra_workspace() throws Exception {
            mvc.perform(as(KOC, post("/api/v1/invitations/" + ID + "/accept"))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("ACTIVE"))
                    .andExpect(jsonPath("$.agreements[0].status").value("PENDING"));
        }

        @Test
        void decline_happy_200() throws Exception {
            mvc.perform(as(KOC, post("/api/v1/invitations/" + ID + "/decline"))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").exists());
        }

        @ParameterizedTest
        @ValueSource(strings = {"accept", "decline"})
        void id_sai_400(String action) throws Exception {
            mvc.perform(as(KOC, post("/api/v1/invitations/not-a-uuid/" + action))).andExpect(status().isBadRequest());
        }

        @ParameterizedTest
        @ValueSource(strings = {"accept", "decline"})
        void sai_role_403_khong_token_401(String action) throws Exception {
            mvc.perform(as(BUSINESS, post("/api/v1/invitations/" + ID + "/" + action))).andExpect(status().isForbidden());
            mvc.perform(post("/api/v1/invitations/" + ID + "/" + action)).andExpect(status().isUnauthorized());
        }

        @Test
        void het_slot_hoac_het_han_422_409_404() throws Exception {
            when(recruitment.accept(any(), any()))
                    .thenThrow(new DomainRuleViolationException("Campaign đã đủ KOC"))
                    .thenThrow(new ConflictException("Đã trả lời"))
                    .thenThrow(new NotFoundException("Invitation", ID));
            String url = "/api/v1/invitations/" + ID + "/accept";
            mvc.perform(as(KOC, post(url))).andExpect(status().isUnprocessableEntity());
            mvc.perform(as(KOC, post(url))).andExpect(status().isConflict());
            mvc.perform(as(KOC, post(url))).andExpect(status().isNotFound());
        }
    }

    // ============================================================ POST /invitations/{id}/cancel
    @Nested
    @DisplayName("POST /invitations/{id}/cancel — Business huỷ lời mời PENDING")
    class Cancel {

        private final String url = "/api/v1/invitations/" + ID + "/cancel";

        @Test
        void happy_200() throws Exception {
            when(recruitment.cancel(any(), any())).thenReturn(Fixtures.invitation());
            mvc.perform(as(BUSINESS, post(url))).andExpect(status().isOk()).andExpect(jsonPath("$.id").exists());
        }

        @Test
        void khong_phai_pending_422_khong_phai_chu_403_khong_co_404() throws Exception {
            when(recruitment.cancel(any(), any()))
                    .thenThrow(new DomainRuleViolationException("Chỉ huỷ được lời mời đang chờ"))
                    .thenThrow(new com.coreflows.campaign.core.domain.exception.OperationNotPermittedException("x"))
                    .thenThrow(new NotFoundException("Invitation", ID));
            mvc.perform(as(BUSINESS, post(url))).andExpect(status().isUnprocessableEntity());
            mvc.perform(as(BUSINESS, post(url))).andExpect(status().isForbidden());
            mvc.perform(as(BUSINESS, post(url))).andExpect(status().isNotFound());
        }

        @Test
        void sai_role_403_khong_token_401_id_sai_400() throws Exception {
            mvc.perform(as(KOC, post(url))).andExpect(status().isForbidden());
            mvc.perform(post(url)).andExpect(status().isUnauthorized());
            mvc.perform(as(BUSINESS, post("/api/v1/invitations/not-a-uuid/cancel"))).andExpect(status().isBadRequest());
        }
    }
}
