package com.coreflows.campaign.api.web;

import com.coreflows.campaign.core.application.port.in.StatsUseCase.BusinessStats;
import com.coreflows.campaign.core.application.port.in.StatsUseCase.KocStats;
import com.coreflows.campaign.core.domain.exception.DomainRuleViolationException;
import com.coreflows.campaign.core.domain.exception.NotFoundException;
import com.coreflows.campaign.core.domain.exception.OperationNotPermittedException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.hamcrest.Matchers.hasKey;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * ScoringController (chỉ kiểm dữ liệu request — phần AI chấm điểm đã mock qua ScoringUseCase) và StatsController.
 */
class ScoringStatsControllerRequestTest extends ApiRequestTestBase {

    private static final String SCORING = "/api/v1/campaigns/" + ID + "/scoring";
    private static final String VALID_SETTINGS = "{\"niches\":[\"beauty\"],\"weights\":{\"reach\":50,\"content_fit\":50},"
            + "\"missingAsZero\":true}";

    @BeforeEach
    void stubHappy() {
        when(scoring.getSettings(any(), any())).thenReturn(Fixtures.scoringSettings());
        when(scoring.updateSettings(any(), any(), any())).thenReturn(Fixtures.scoringSettings());
        when(scoring.computeScores(any(), any(), anyList())).thenReturn(Fixtures.scoreBoard());
        when(scoring.getScores(any(), any())).thenReturn(Fixtures.scoreBoard());
        when(stats.business(any())).thenReturn(new BusinessStats(List.of(), List.of(), List.of()));
        when(stats.koc(any())).thenReturn(new KocStats(List.of(), List.of()));
    }

    private static String kocIds(int n) {
        return IntStream.range(0, n).mapToObj(i -> "\"" + UUID.randomUUID() + "\"").collect(Collectors.joining(","));
    }

    @Nested
    @DisplayName("GET /campaigns/{id}/scoring/settings")
    class GetSettings {

        @ParameterizedTest
        @ValueSource(strings = {BUSINESS, ADMIN, MODERATOR})
        void happy_200(String role) throws Exception {
            mvc.perform(as(role, get(SCORING + "/settings"))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.configured").value(false))
                    .andExpect(jsonPath("$.availableNiches").isArray())
                    .andExpect(jsonPath("$.weights.reach").value(25));
        }

        @Test
        void koc_403_khong_token_401_id_sai_400() throws Exception {
            mvc.perform(as(KOC, get(SCORING + "/settings"))).andExpect(status().isForbidden());
            mvc.perform(get(SCORING + "/settings")).andExpect(status().isUnauthorized());
            mvc.perform(as(BUSINESS, get("/api/v1/campaigns/x/scoring/settings"))).andExpect(status().isBadRequest());
        }
    }

    @Nested
    @DisplayName("PUT /campaigns/{id}/scoring/settings")
    class UpdateSettings {

        @Test
        void happy_200() throws Exception {
            mvc.perform(json(BUSINESS, put(SCORING + "/settings"), VALID_SETTINGS)).andExpect(status().isOk());
        }

        @Test
        void happy_niches_bo_trong_va_2_phan_tu_missingAsZero_mac_dinh() throws Exception {
            mvc.perform(json(BUSINESS, put(SCORING + "/settings"), "{\"weights\":{\"reach\":100}}"))
                    .andExpect(status().isOk());
            mvc.perform(json(BUSINESS, put(SCORING + "/settings"),
                    "{\"niches\":[\"beauty\",\"food\"],\"weights\":{\"reach\":100}}")).andExpect(status().isOk());
        }

        @ParameterizedTest(name = "weights thiếu/rỗng: {0}")
        @ValueSource(strings = {"{}", "{\"weights\":null}", "{\"weights\":{}}", "{\"niches\":[\"beauty\"]}"})
        void weights_thieu_400(String body) throws Exception {
            mvc.perform(json(BUSINESS, put(SCORING + "/settings"), body)).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors", hasKey("weights")));
            verify(scoring, never()).updateSettings(any(), any(), any());
        }

        @Test
        void niches_qua_2_phan_tu_400() throws Exception {
            mvc.perform(json(BUSINESS, put(SCORING + "/settings"),
                    "{\"niches\":[\"beauty\",\"food\",\"tech\"],\"weights\":{\"reach\":100}}"))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors", hasKey("niches")));
        }

        @ParameterizedTest(name = "sai format: {0}")
        @ValueSource(strings = {
                "{\"weights\":{\"reach\":\"cao\"}}",
                "{\"weights\":[50]}",
                "{\"weights\":\"reach=50\"}",
                "{\"weights\":{\"reach\":100},\"niches\":\"beauty\"}",
                "{\"weights\":{\"reach\":100},\"missingAsZero\":\"co\"}",
                "{\"weights\":{\"reach\":100}"
        })
        void sai_format_400(String body) throws Exception {
            mvc.perform(json(BUSINESS, put(SCORING + "/settings"), body)).andExpect(status().isBadRequest());
        }

        @Test
        void chi_so_hoac_ngach_khong_ton_tai_422_tu_domain() throws Exception {
            when(scoring.updateSettings(any(), any(), any()))
                    .thenThrow(new DomainRuleViolationException("Chỉ số không hỗ trợ: foo"));
            mvc.perform(json(BUSINESS, put(SCORING + "/settings"), "{\"weights\":{\"foo\":10}}"))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.detail").value("Chỉ số không hỗ trợ: foo"));
        }

        @Test
        void sai_role_403_khong_token_401() throws Exception {
            mvc.perform(json(ADMIN, put(SCORING + "/settings"), VALID_SETTINGS)).andExpect(status().isForbidden());
            mvc.perform(put(SCORING + "/settings").contentType("application/json").content(VALID_SETTINGS))
                    .andExpect(status().isUnauthorized());
        }
    }

    @Nested
    @DisplayName("POST /campaigns/{id}/scoring/koc-scores — yêu cầu chấm (AI mock)")
    class ComputeScores {

        @Test
        void happy_200_khong_body_hoac_body_rong_la_moi_koc() throws Exception {
            mvc.perform(as(BUSINESS, post(SCORING + "/koc-scores"))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.scores[0].kocId").value(KOC_PROFILE_ID.toString()));
            verify(scoring).computeScores(any(), eq(ID), eq(List.of()));
        }

        @Test
        void happy_200_co_danh_sach_va_bien_500() throws Exception {
            mvc.perform(json(BUSINESS, post(SCORING + "/koc-scores"), "{\"kocIds\":[\"" + KOC_PROFILE_ID + "\"]}"))
                    .andExpect(status().isOk());
            mvc.perform(json(BUSINESS, post(SCORING + "/koc-scores"), "{\"kocIds\":[" + kocIds(500) + "]}"))
                    .andExpect(status().isOk());
        }

        @Test
        void qua_500_koc_400() throws Exception {
            mvc.perform(json(BUSINESS, post(SCORING + "/koc-scores"), "{\"kocIds\":[" + kocIds(501) + "]}"))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors", hasKey("kocIds")));
            verify(scoring, never()).computeScores(any(), any(), anyList());
        }

        @ParameterizedTest(name = "sai format: {0}")
        @ValueSource(strings = {"{\"kocIds\":[\"abc\"]}", "{\"kocIds\":\"" + "11111111-1111-1111-1111-111111111111" + "\"}",
                "{\"kocIds\":[123]}", "{\"kocIds\":["})
        void sai_format_400(String body) throws Exception {
            mvc.perform(json(BUSINESS, post(SCORING + "/koc-scores"), body)).andExpect(status().isBadRequest());
        }

        @Test
        void khong_phai_chu_403_khong_thay_404_sai_role_403() throws Exception {
            when(scoring.computeScores(any(), any(), anyList()))
                    .thenThrow(new OperationNotPermittedException("no")).thenThrow(new NotFoundException("Campaign", ID));
            mvc.perform(as(BUSINESS, post(SCORING + "/koc-scores"))).andExpect(status().isForbidden());
            mvc.perform(as(BUSINESS, post(SCORING + "/koc-scores"))).andExpect(status().isNotFound());
            mvc.perform(as(KOC, post(SCORING + "/koc-scores"))).andExpect(status().isForbidden());
            mvc.perform(post(SCORING + "/koc-scores")).andExpect(status().isUnauthorized());
        }
    }

    @Nested
    @DisplayName("GET /campaigns/{id}/scoring/koc-scores")
    class GetScores {

        @ParameterizedTest
        @ValueSource(strings = {BUSINESS, ADMIN, MODERATOR})
        void happy_200(String role) throws Exception {
            mvc.perform(as(role, get(SCORING + "/koc-scores"))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.campaignId").value(ID.toString()));
        }

        @Test
        void koc_403_id_sai_400() throws Exception {
            mvc.perform(as(KOC, get(SCORING + "/koc-scores"))).andExpect(status().isForbidden());
            mvc.perform(as(ADMIN, get("/api/v1/campaigns/1/scoring/koc-scores"))).andExpect(status().isBadRequest());
        }
    }

    @Nested
    @DisplayName("GET /stats/business/me, /stats/koc/me")
    class Stats {

        @Test
        void business_happy_200() throws Exception {
            mvc.perform(as(BUSINESS, get("/api/v1/stats/business/me"))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.campaigns").isArray())
                    .andExpect(jsonPath("$.tasks").isArray())
                    .andExpect(jsonPath("$.invitations").isArray());
        }

        @Test
        void koc_happy_200() throws Exception {
            mvc.perform(as(KOC, get("/api/v1/stats/koc/me"))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.joined").isArray())
                    .andExpect(jsonPath("$.latestScores").isArray());
        }

        @ParameterizedTest
        @ValueSource(strings = {KOC, ADMIN, MODERATOR})
        void business_sai_role_403(String role) throws Exception {
            mvc.perform(as(role, get("/api/v1/stats/business/me"))).andExpect(status().isForbidden());
        }

        @ParameterizedTest
        @ValueSource(strings = {BUSINESS, ADMIN, MODERATOR})
        void koc_sai_role_403(String role) throws Exception {
            mvc.perform(as(role, get("/api/v1/stats/koc/me"))).andExpect(status().isForbidden());
        }

        @Test
        void khong_token_hoac_token_hong_401() throws Exception {
            mvc.perform(get("/api/v1/stats/business/me")).andExpect(status().isUnauthorized());
            mvc.perform(as(INVALID, get("/api/v1/stats/koc/me"))).andExpect(status().isUnauthorized());
            mvc.perform(get("/api/v1/stats/koc/me").header("Authorization", "Basic abc"))
                    .andExpect(status().isUnauthorized());
        }
    }
}
