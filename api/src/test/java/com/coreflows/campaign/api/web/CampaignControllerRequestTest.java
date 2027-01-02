package com.coreflows.campaign.api.web;

import com.coreflows.campaign.core.application.port.in.CampaignUseCase.CampaignSummary;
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
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.hasKey;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** /api/v1/campaigns/** — CampaignController. */
class CampaignControllerRequestTest extends ApiRequestTestBase {

    private static final String BASE = "/api/v1/campaigns";
    private static final String VALID_CAMPAIGN = """
            {"name":"Chiến dịch Tết","objective":"Nhận diện","budget":10000000,"requiredKocQty":3,
             "paymentModel":"TASK_WEIGHTED","startDate":"2027-01-10","endDate":"2027-02-10","platforms":["tiktok"]}
            """;

    @BeforeEach
    void stubHappy() {
        when(campaigns.create(any(), any())).thenReturn(Fixtures.campaign());
        when(campaigns.get(any(), any())).thenReturn(Fixtures.campaign());
        when(campaigns.updateDetails(any(), any(), any())).thenReturn(Fixtures.campaign());
        when(campaigns.changeRequirement(any(), any(), any())).thenReturn(Fixtures.campaign());
        when(campaigns.replaceContentFormats(any(), any(), anyList())).thenReturn(Fixtures.campaign());
        when(campaigns.replaceKpis(any(), any(), anyList())).thenReturn(Fixtures.campaign());
        when(campaigns.replaceMilestones(any(), any(), anyList())).thenReturn(Fixtures.campaign());
        when(campaigns.submitForRecruitment(any(), any())).thenReturn(Fixtures.campaign());
        when(campaigns.activate(any(), any())).thenReturn(Fixtures.campaign());
        when(campaigns.complete(any(), any())).thenReturn(Fixtures.campaign());
        when(campaigns.cancel(any(), any())).thenReturn(Fixtures.campaign());
        when(campaigns.stop(any(), any(), any())).thenReturn(Fixtures.campaign());
        when(campaigns.changeBudget(any(), any(), any(), any())).thenReturn(Fixtures.budgetChange());
        when(campaigns.budgetHistory(any(), any())).thenReturn(List.of(Fixtures.budgetChange()));
        when(campaigns.search(any(), any(), any(), any()))
                .thenReturn(new PageResult<>(List.of(Fixtures.campaign()), 0, 20, 1));
        when(campaigns.acceptedKocQtyMap(any())).thenReturn(Map.of());
        when(campaigns.summary(any())).thenReturn(new CampaignSummary(Map.of("DRAFT", 1L), BigDecimal.TEN,
                BigDecimal.ONE));
    }

    // ============================================================ POST /campaigns
    @Nested
    @DisplayName("POST /campaigns — tạo campaign")
    class Create {

        @Test
        void happy_201_tra_campaign() throws Exception {
            mvc.perform(json(BUSINESS, post(BASE), VALID_CAMPAIGN))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.id").value(ID.toString()))
                    .andExpect(jsonPath("$.name").value("Chiến dịch Tết"))
                    .andExpect(jsonPath("$.paymentModel").value("TASK_WEIGHTED"))
                    .andExpect(jsonPath("$.acceptedKocQty").value(0));
        }

        @Test
        void happy_chi_co_name_cac_field_khac_tuy_chon() throws Exception {
            mvc.perform(json(BUSINESS, post(BASE), "{\"name\":\"A\"}")).andExpect(status().isCreated());
        }

        @Test
        void happy_enum_khong_phan_biet_hoa_thuong() throws Exception {
            mvc.perform(json(BUSINESS, post(BASE), "{\"name\":\"A\",\"paymentModel\":\"task_weighted\"}"))
                    .andExpect(status().isCreated());
        }

        @Test
        void happy_budget_0_va_name_255_ky_tu_la_bien_hop_le() throws Exception {
            mvc.perform(json(BUSINESS, post(BASE), "{\"name\":\"" + str(255) + "\",\"budget\":0,\"requiredKocQty\":1}"))
                    .andExpect(status().isCreated());
        }

        @ParameterizedTest(name = "thiếu/không hợp lệ name: {0}")
        @ValueSource(strings = {"{}", "{\"name\":null}", "{\"name\":\"\"}", "{\"name\":\"   \"}",
                "{\"objective\":\"x\"}"})
        void thieu_name_400(String body) throws Exception {
            mvc.perform(json(BUSINESS, post(BASE), body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors", hasKey("name")));
            verifyNoInteractions(campaigns);
        }

        @Test
        void khong_co_body_400() throws Exception {
            mvc.perform(as(BUSINESS, post(BASE)).contentType("application/json")).andExpect(status().isBadRequest());
        }

        @Test
        void sai_content_type_415() throws Exception {
            mvc.perform(as(BUSINESS, post(BASE)).contentType("text/plain").content("name=A"))
                    .andExpect(status().isUnsupportedMediaType());
        }

        @ParameterizedTest(name = "sai format: {0}")
        @ValueSource(strings = {
                "{\"name\":\"A\"",                                   // JSON hỏng
                "not json",
                "[]",                                                // mảng thay vì object
                "{\"name\":\"A\",\"budget\":\"abc\"}",               // chuỗi vào số
                "{\"name\":\"A\",\"requiredKocQty\":\"ba\"}",
                "{\"name\":\"A\",\"requiredKocQty\":99999999999}",   // tràn int
                "{\"name\":\"A\",\"paymentModel\":\"BONUS\"}",       // enum không tồn tại
                "{\"name\":\"A\",\"startDate\":\"10/01/2027\"}",     // sai định dạng ngày
                "{\"name\":\"A\",\"startDate\":\"2027-13-01\"}",     // tháng 13
                "{\"name\":\"A\",\"endDate\":\"2027-02-30\"}",       // ngày không tồn tại
                "{\"name\":\"A\",\"platforms\":\"tiktok\"}"          // chuỗi thay vì mảng
        })
        void sai_format_400(String body) throws Exception {
            mvc.perform(json(BUSINESS, post(BASE), body)).andExpect(status().isBadRequest());
            verifyNoInteractions(campaigns);
        }

        @ParameterizedTest(name = "ngoài khoảng: {0}")
        @ValueSource(strings = {
                "{\"name\":\"A\",\"budget\":-1}",
                "{\"name\":\"A\",\"budget\":-0.01}",
                "{\"name\":\"A\",\"requiredKocQty\":0}",
                "{\"name\":\"A\",\"requiredKocQty\":-5}"
        })
        void ngoai_khoang_400(String body) throws Exception {
            mvc.perform(json(BUSINESS, post(BASE), body)).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail").value("Validation failed"));
        }

        @Test
        void name_256_ky_tu_400() throws Exception {
            mvc.perform(json(BUSINESS, post(BASE), "{\"name\":\"" + str(256) + "\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors", hasKey("name")));
        }

        @Test
        void vi_pham_luat_domain_422() throws Exception {
            when(campaigns.create(any(), any()))
                    .thenThrow(new DomainRuleViolationException("endDate must be on or after startDate"));
            mvc.perform(json(BUSINESS, post(BASE), "{\"name\":\"A\",\"startDate\":\"2027-02-10\",\"endDate\":\"2027-01-10\"}"))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.detail").value("endDate must be on or after startDate"));
        }

        @Test
        void khong_token_401() throws Exception {
            mvc.perform(post(BASE).contentType("application/json").content(VALID_CAMPAIGN))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        void token_khong_hop_le_401() throws Exception {
            mvc.perform(json(INVALID, post(BASE), VALID_CAMPAIGN)).andExpect(status().isUnauthorized());
        }

        @ParameterizedTest
        @ValueSource(strings = {KOC, ADMIN, MODERATOR, NO_ROLE})
        void sai_role_403(String role) throws Exception {
            mvc.perform(json(role, post(BASE), VALID_CAMPAIGN)).andExpect(status().isForbidden());
            verifyNoInteractions(campaigns);
        }
    }

    // ============================================================ GET /campaigns
    @Nested
    @DisplayName("GET /campaigns — tìm kiếm")
    class Search {

        @ParameterizedTest
        @ValueSource(strings = {BUSINESS, ADMIN, MODERATOR})
        void happy_200_mac_dinh(String role) throws Exception {
            mvc.perform(as(role, get(BASE)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[0].id").value(ID.toString()))
                    .andExpect(jsonPath("$.totalElements").value(1));
        }

        @Test
        void happy_loc_theo_business_status_page() throws Exception {
            mvc.perform(as(ADMIN, get(BASE).param("businessId", ID.toString()).param("status", "ACTIVE")
                            .param("page", "2").param("size", "100")))
                    .andExpect(status().isOk());
        }

        @ParameterizedTest(name = "query sai format: {0}={1}")
        @org.junit.jupiter.params.provider.CsvSource({
                "businessId, not-a-uuid",
                "status, UNKNOWN",
                "status, active",
                "page, abc",
                "size, 1.5",
                "page, 99999999999"
        })
        void query_sai_format_400(String name, String value) throws Exception {
            // Lưu ý: enum ở query phân biệt hoa thường ("active" → 400), khác body JSON (không phân biệt).
            mvc.perform(as(BUSINESS, get(BASE).param(name, value))).andExpect(status().isBadRequest());
        }

        @ParameterizedTest(name = "phân trang ngoài khoảng: page={0}, size={1}")
        @org.junit.jupiter.params.provider.CsvSource({"-1, 20", "0, 0", "0, -1", "0, 101"})
        void phan_trang_ngoai_khoang_400(int page, int size) throws Exception {
            mvc.perform(as(BUSINESS, get(BASE).param("page", String.valueOf(page)).param("size", String.valueOf(size))))
                    .andExpect(status().isBadRequest());
        }

        @Test
        void koc_403() throws Exception {
            mvc.perform(as(KOC, get(BASE))).andExpect(status().isForbidden());
        }

        @Test
        void khong_token_401() throws Exception {
            mvc.perform(get(BASE)).andExpect(status().isUnauthorized());
        }
    }

    // ============================================================ GET /campaigns/limits
    @Nested
    @DisplayName("GET /campaigns/limits")
    class Limits {

        @ParameterizedTest
        @ValueSource(strings = {BUSINESS, KOC, ADMIN, MODERATOR, NO_ROLE})
        void moi_user_dang_nhap_200(String role) throws Exception {
            when(campaigns.getMaxBudget()).thenReturn(new BigDecimal("1000000000"));
            when(campaigns.getMinFeePerKoc()).thenReturn(100_000L);
            mvc.perform(as(role, get(BASE + "/limits")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.budgetMax").value(1_000_000_000L))
                    .andExpect(jsonPath("$.minFeePerKoc").value(100_000));
        }

        @Test
        void khong_token_401() throws Exception {
            mvc.perform(get(BASE + "/limits")).andExpect(status().isUnauthorized());
        }
    }

    // ============================================================ GET /campaigns/summary
    @Nested
    @DisplayName("GET /campaigns/summary")
    class Summary {

        @Test
        void happy_200() throws Exception {
            mvc.perform(as(BUSINESS, get(BASE + "/summary")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.countsByStatus.DRAFT").value(1))
                    .andExpect(jsonPath("$.activeBudget").value(10));
        }

        @ParameterizedTest
        @ValueSource(strings = {KOC, ADMIN, MODERATOR})
        void sai_role_403(String role) throws Exception {
            mvc.perform(as(role, get(BASE + "/summary"))).andExpect(status().isForbidden());
        }

        @Test
        void khong_token_401() throws Exception {
            mvc.perform(get(BASE + "/summary")).andExpect(status().isUnauthorized());
        }
    }

    // ============================================================ GET /campaigns/{id}
    @Nested
    @DisplayName("GET /campaigns/{id}")
    class GetOne {

        @ParameterizedTest
        @ValueSource(strings = {BUSINESS, KOC, ADMIN, MODERATOR})
        void happy_200_moi_role(String role) throws Exception {
            mvc.perform(as(role, get(BASE + "/" + ID))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("CMP-001"));
        }

        @ParameterizedTest
        @ValueSource(strings = {"abc", "123", "11111111-1111-1111-1111-11111111111Z"})
        void uuid_sai_400(String id) throws Exception {
            mvc.perform(as(BUSINESS, get(BASE + "/" + id))).andExpect(status().isBadRequest());
        }

        @Test
        void khong_tim_thay_404() throws Exception {
            when(campaigns.get(any(), any())).thenThrow(new NotFoundException("Campaign", ID));
            mvc.perform(as(BUSINESS, get(BASE + "/" + ID))).andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.detail").value("Campaign not found: " + ID));
        }

        @Test
        void khong_phai_chu_403() throws Exception {
            when(campaigns.get(any(), any())).thenThrow(new OperationNotPermittedException("Not your campaign"));
            mvc.perform(as(BUSINESS, get(BASE + "/" + ID))).andExpect(status().isForbidden());
        }

        @Test
        void token_khong_co_role_bi_tu_choi() throws Exception {
            // JwtClaims.toActor ném IllegalArgumentException (Unknown UserRole) → handler trả 400.
            mvc.perform(as(NO_ROLE, get(BASE + "/" + ID))).andExpect(status().isBadRequest());
        }

        @Test
        void khong_token_401() throws Exception {
            mvc.perform(get(BASE + "/" + ID)).andExpect(status().isUnauthorized());
        }
    }

    // ============================================================ PUT /campaigns/{id}
    @Nested
    @DisplayName("PUT /campaigns/{id} — sửa thông tin")
    class Update {

        @Test
        void happy_200() throws Exception {
            mvc.perform(json(BUSINESS, put(BASE + "/" + ID), VALID_CAMPAIGN)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(ID.toString()));
        }

        @ParameterizedTest
        @ValueSource(strings = {"{}", "{\"name\":\"\"}", "{\"name\":\"  \"}", "{\"name\":\"A\",\"budget\":-1}",
                "{\"name\":\"A\",\"requiredKocQty\":0}", "{\"name\":\"A\",\"budget\":\"x\"}", "{bad"})
        void body_khong_hop_le_400(String body) throws Exception {
            mvc.perform(json(BUSINESS, put(BASE + "/" + ID), body)).andExpect(status().isBadRequest());
            verify(campaigns, never()).updateDetails(any(), any(), any());
        }

        @Test
        void uuid_sai_400() throws Exception {
            mvc.perform(json(BUSINESS, put(BASE + "/not-uuid"), VALID_CAMPAIGN)).andExpect(status().isBadRequest());
        }

        @Test
        void campaign_khong_o_draft_422() throws Exception {
            when(campaigns.updateDetails(any(), any(), any()))
                    .thenThrow(new DomainRuleViolationException("Campaign must be DRAFT"));
            mvc.perform(json(BUSINESS, put(BASE + "/" + ID), VALID_CAMPAIGN)).andExpect(status().isUnprocessableEntity());
        }

        @Test
        void khong_tim_thay_404() throws Exception {
            when(campaigns.updateDetails(any(), any(), any())).thenThrow(new NotFoundException("Campaign", ID));
            mvc.perform(json(BUSINESS, put(BASE + "/" + ID), VALID_CAMPAIGN)).andExpect(status().isNotFound());
        }

        @ParameterizedTest
        @ValueSource(strings = {KOC, ADMIN})
        void sai_role_403(String role) throws Exception {
            mvc.perform(json(role, put(BASE + "/" + ID), VALID_CAMPAIGN)).andExpect(status().isForbidden());
        }

        @Test
        void khong_token_401() throws Exception {
            mvc.perform(put(BASE + "/" + ID).contentType("application/json").content(VALID_CAMPAIGN))
                    .andExpect(status().isUnauthorized());
        }
    }

    // ============================================================ PUT /{id}/requirements
    @Nested
    @DisplayName("PUT /campaigns/{id}/requirements")
    class Requirements {

        private final String url = BASE + "/" + ID + "/requirements";

        @Test
        void happy_200_va_body_rong_hop_le_vi_moi_field_tuy_chon() throws Exception {
            mvc.perform(json(BUSINESS, put(url), "{\"mandatoryHashtags\":\"#tet\",\"publicationSchedule\":\"T2\","
                    + "\"brandGuidelines\":\"Không\"}")).andExpect(status().isOk());
            mvc.perform(json(BUSINESS, put(url), "{}")).andExpect(status().isOk());
        }

        @Test
        void bien_1000_ky_tu_hop_le() throws Exception {
            mvc.perform(json(BUSINESS, put(url), "{\"mandatoryHashtags\":\"" + str(1000) + "\",\"publicationSchedule\":\""
                    + str(1000) + "\"}")).andExpect(status().isOk());
        }

        @ParameterizedTest
        @ValueSource(strings = {"mandatoryHashtags", "publicationSchedule"})
        void vuot_1000_ky_tu_400(String field) throws Exception {
            mvc.perform(json(BUSINESS, put(url), "{\"" + field + "\":\"" + str(1001) + "\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors", hasKey(field)));
        }

        @ParameterizedTest
        @ValueSource(strings = {"{\"mandatoryHashtags\":[\"a\"]}", "{\"publicationSchedule\":{}}", "{,}"})
        void sai_format_400(String body) throws Exception {
            mvc.perform(json(BUSINESS, put(url), body)).andExpect(status().isBadRequest());
        }

        @Test
        void khong_body_400() throws Exception {
            mvc.perform(as(BUSINESS, put(url)).contentType("application/json")).andExpect(status().isBadRequest());
        }

        @Test
        void koc_403_va_khong_token_401() throws Exception {
            mvc.perform(json(KOC, put(url), "{}")).andExpect(status().isForbidden());
            mvc.perform(put(url).contentType("application/json").content("{}")).andExpect(status().isUnauthorized());
        }
    }

    // ============================================================ PUT /{id}/content-formats
    @Nested
    @DisplayName("PUT /campaigns/{id}/content-formats")
    class ContentFormats {

        private final String url = BASE + "/" + ID + "/content-formats";

        @Test
        void happy_200() throws Exception {
            mvc.perform(json(BUSINESS, put(url), "{\"formats\":[\"video\",\"" + str(50) + "\"]}"))
                    .andExpect(status().isOk());
            verify(campaigns).replaceContentFormats(any(), eq(ID), eq(List.of("video", str(50))));
        }

        @Test
        void danh_sach_rong_hop_le_o_tang_request() throws Exception {
            mvc.perform(json(BUSINESS, put(url), "{\"formats\":[]}")).andExpect(status().isOk());
        }

        @ParameterizedTest(name = "formats không hợp lệ: {0}")
        @ValueSource(strings = {"{}", "{\"formats\":null}", "{\"formats\":[\"\"]}", "{\"formats\":[\"  \"]}",
                "{\"formats\":[null]}"})
        void thieu_hoac_phan_tu_rong_400(String body) throws Exception {
            mvc.perform(json(BUSINESS, put(url), body)).andExpect(status().isBadRequest());
            verify(campaigns, never()).replaceContentFormats(any(), any(), anyList());
        }

        @Test
        void phan_tu_vuot_50_ky_tu_400() throws Exception {
            mvc.perform(json(BUSINESS, put(url), "{\"formats\":[\"" + str(51) + "\"]}"))
                    .andExpect(status().isBadRequest());
        }

        @ParameterizedTest
        @ValueSource(strings = {"{\"formats\":\"video\"}", "{\"formats\":[[1]]}", "{\"formats\":{}}"})
        void sai_kieu_400(String body) throws Exception {
            mvc.perform(json(BUSINESS, put(url), body)).andExpect(status().isBadRequest());
        }

        @Test
        void campaign_khong_o_draft_422() throws Exception {
            when(campaigns.replaceContentFormats(any(), any(), anyList()))
                    .thenThrow(new DomainRuleViolationException("must be DRAFT"));
            mvc.perform(json(BUSINESS, put(url), "{\"formats\":[\"video\"]}")).andExpect(status().isUnprocessableEntity());
        }

        @Test
        void sai_role_403() throws Exception {
            mvc.perform(json(ADMIN, put(url), "{\"formats\":[\"video\"]}")).andExpect(status().isForbidden());
        }
    }

    // ============================================================ PUT /{id}/kpis
    @Nested
    @DisplayName("PUT /campaigns/{id}/kpis")
    class Kpis {

        private final String url = BASE + "/" + ID + "/kpis";

        @Test
        void happy_200() throws Exception {
            mvc.perform(json(BUSINESS, put(url), "{\"kpis\":[{\"kpiName\":\"views\",\"targetValue\":10000},"
                    + "{\"kpiName\":\"" + str(100) + "\"}]}")).andExpect(status().isOk());
        }

        @Test
        void danh_sach_rong_hop_le() throws Exception {
            mvc.perform(json(BUSINESS, put(url), "{\"kpis\":[]}")).andExpect(status().isOk());
        }

        @ParameterizedTest(name = "kpis không hợp lệ: {0}")
        @ValueSource(strings = {"{}", "{\"kpis\":null}", "{\"kpis\":[{}]}", "{\"kpis\":[{\"kpiName\":\"\"}]}",
                "{\"kpis\":[{\"kpiName\":\"  \",\"targetValue\":1}]}"})
        void thieu_du_lieu_400(String body) throws Exception {
            mvc.perform(json(BUSINESS, put(url), body)).andExpect(status().isBadRequest());
            verify(campaigns, never()).replaceKpis(any(), any(), anyList());
        }

        @Test
        void kpiName_vuot_100_ky_tu_400() throws Exception {
            mvc.perform(json(BUSINESS, put(url), "{\"kpis\":[{\"kpiName\":\"" + str(101) + "\"}]}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors", hasKey("kpis[0].kpiName")));
        }

        @ParameterizedTest
        @ValueSource(strings = {"{\"kpis\":[{\"kpiName\":\"v\",\"targetValue\":\"nhieu\"}]}", "{\"kpis\":{}}",
                "{\"kpis\":[\"views\"]}"})
        void sai_kieu_400(String body) throws Exception {
            mvc.perform(json(BUSINESS, put(url), body)).andExpect(status().isBadRequest());
        }

        @Test
        void targetValue_am_phai_400() throws Exception {
            mvc.perform(json(BUSINESS, put(url), "{\"kpis\":[{\"kpiName\":\"views\",\"targetValue\":-100}]}"))
                    .andExpect(status().isBadRequest());
        }

        @Test
        void sai_role_403() throws Exception {
            mvc.perform(json(KOC, put(url), "{\"kpis\":[]}")).andExpect(status().isForbidden());
        }
    }

    // ============================================================ PUT /{id}/milestones
    @Nested
    @DisplayName("PUT /campaigns/{id}/milestones")
    class Milestones {

        private final String url = BASE + "/" + ID + "/milestones";

        @Test
        void happy_200_bien_weight_100_va_0_01() throws Exception {
            mvc.perform(json(BUSINESS, put(url), "{\"milestones\":[{\"name\":\"M1\",\"dueDate\":\"2027-01-15\","
                    + "\"weightPercent\":100}]}")).andExpect(status().isOk());
            mvc.perform(json(BUSINESS, put(url), "{\"milestones\":[{\"name\":\"M1\",\"weightPercent\":0.01}]}"))
                    .andExpect(status().isOk());
        }

        @ParameterizedTest(name = "milestone không hợp lệ: {0}")
        @ValueSource(strings = {
                "{}", "{\"milestones\":null}", "{\"milestones\":[{}]}",
                "{\"milestones\":[{\"name\":\"\"}]}",
                "{\"milestones\":[{\"name\":\"M\",\"weightPercent\":0}]}",
                "{\"milestones\":[{\"name\":\"M\",\"weightPercent\":-1}]}",
                "{\"milestones\":[{\"name\":\"M\",\"weightPercent\":100.01}]}",
                "{\"milestones\":[{\"name\":\"M\",\"dueDate\":\"15-01-2027\"}]}",
                "{\"milestones\":[{\"name\":\"M\",\"weightPercent\":\"x\"}]}"
        })
        void khong_hop_le_400(String body) throws Exception {
            mvc.perform(json(BUSINESS, put(url), body)).andExpect(status().isBadRequest());
            verify(campaigns, never()).replaceMilestones(any(), any(), anyList());
        }

        @Test
        void name_vuot_255_400() throws Exception {
            mvc.perform(json(BUSINESS, put(url), "{\"milestones\":[{\"name\":\"" + str(256) + "\"}]}"))
                    .andExpect(status().isBadRequest());
        }

        @Test
        void weight_qua_2_chu_so_thap_phan_phai_400() throws Exception {
            mvc.perform(json(BUSINESS, put(url), "{\"milestones\":[{\"name\":\"M\",\"weightPercent\":33.333}]}"))
                    .andExpect(status().isBadRequest());
        }

        @Test
        void tong_weight_vuot_100_422() throws Exception {
            when(campaigns.replaceMilestones(any(), any(), anyList()))
                    .thenThrow(new DomainRuleViolationException("Total milestone weight must not exceed 100%"));
            mvc.perform(json(BUSINESS, put(url), "{\"milestones\":[{\"name\":\"A\",\"weightPercent\":60},"
                    + "{\"name\":\"B\",\"weightPercent\":60}]}")).andExpect(status().isUnprocessableEntity());
        }

        @Test
        void sai_role_403() throws Exception {
            mvc.perform(json(MODERATOR, put(url), "{\"milestones\":[]}")).andExpect(status().isForbidden());
        }
    }

    // ============================================================ POST /{id}/{submit|activate|complete|cancel}
    @Nested
    @DisplayName("POST /campaigns/{id}/submit|activate|complete|cancel")
    class Lifecycle {

        @ParameterizedTest
        @ValueSource(strings = {"submit", "activate", "complete", "cancel"})
        void happy_200_khong_can_body(String action) throws Exception {
            mvc.perform(as(BUSINESS, post(BASE + "/" + ID + "/" + action))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(ID.toString()));
        }

        @ParameterizedTest
        @ValueSource(strings = {"submit", "activate", "complete", "cancel"})
        void uuid_sai_400(String action) throws Exception {
            mvc.perform(as(BUSINESS, post(BASE + "/xyz/" + action))).andExpect(status().isBadRequest());
        }

        @ParameterizedTest
        @ValueSource(strings = {"submit", "activate", "complete", "cancel"})
        void sai_role_403(String action) throws Exception {
            mvc.perform(as(KOC, post(BASE + "/" + ID + "/" + action))).andExpect(status().isForbidden());
        }

        @ParameterizedTest
        @ValueSource(strings = {"submit", "activate", "complete", "cancel"})
        void khong_token_401(String action) throws Exception {
            mvc.perform(post(BASE + "/" + ID + "/" + action)).andExpect(status().isUnauthorized());
        }

        @Test
        void chuyen_trang_thai_sai_422_404_409() throws Exception {
            when(campaigns.submitForRecruitment(any(), any()))
                    .thenThrow(new DomainRuleViolationException("Thiếu định dạng nội dung"));
            when(campaigns.activate(any(), any())).thenThrow(new NotFoundException("Campaign", ID));
            when(campaigns.cancel(any(), any())).thenThrow(new ConflictException("đã huỷ"));
            mvc.perform(as(BUSINESS, post(BASE + "/" + ID + "/submit"))).andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.detail").value("Thiếu định dạng nội dung"));
            mvc.perform(as(BUSINESS, post(BASE + "/" + ID + "/activate"))).andExpect(status().isNotFound());
            mvc.perform(as(BUSINESS, post(BASE + "/" + ID + "/cancel"))).andExpect(status().isConflict());
        }
    }

    // ============================================================ POST /{id}/stop
    @Nested
    @DisplayName("POST /campaigns/{id}/stop")
    class Stop {

        private final String url = BASE + "/" + ID + "/stop";

        @Test
        void happy_200() throws Exception {
            mvc.perform(json(BUSINESS, post(url), "{\"reason\":\"Sản phẩm thu hồi\"}")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(ID.toString()));
            verify(campaigns).stop(any(), org.mockito.ArgumentMatchers.eq(ID),
                    org.mockito.ArgumentMatchers.eq("Sản phẩm thu hồi"));
        }

        @Test
        void bien_5_va_500_ky_tu() throws Exception {
            mvc.perform(json(BUSINESS, post(url), "{\"reason\":\"abcde\"}")).andExpect(status().isOk());
            mvc.perform(json(BUSINESS, post(url), "{\"reason\":\"" + "x".repeat(500) + "\"}"))
                    .andExpect(status().isOk());
        }

        @ParameterizedTest(name = "lý do sai: {0}")
        @ValueSource(strings = {"{}", "{\"reason\":null}", "{\"reason\":\"\"}", "{\"reason\":\"   \"}",
                "{\"reason\":\"abcd\"}"})
        void ly_do_sai_400(String body) throws Exception {
            mvc.perform(json(BUSINESS, post(url), body)).andExpect(status().isBadRequest());
            verify(campaigns, never()).stop(any(), any(), any());
        }

        @Test
        void ly_do_qua_500_400() throws Exception {
            mvc.perform(json(BUSINESS, post(url), "{\"reason\":\"" + "x".repeat(501) + "\"}"))
                    .andExpect(status().isBadRequest());
            verify(campaigns, never()).stop(any(), any(), any());
        }

        @Test
        void khong_body_400_sai_role_403_khong_token_401() throws Exception {
            mvc.perform(as(BUSINESS, post(url))).andExpect(status().isBadRequest());
            mvc.perform(json(KOC, post(url), "{\"reason\":\"Dừng sớm\"}")).andExpect(status().isForbidden());
            mvc.perform(post(url)).andExpect(status().isUnauthorized());
        }

        @Test
        void con_task_cho_duyet_422() throws Exception {
            when(campaigns.stop(any(), any(), any()))
                    .thenThrow(new DomainRuleViolationException("Còn 1 nhiệm vụ đã nộp chờ duyệt"));
            mvc.perform(json(BUSINESS, post(url), "{\"reason\":\"Dừng sớm\"}"))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.detail").value("Còn 1 nhiệm vụ đã nộp chờ duyệt"));
        }
    }

    // ============================================================ POST /{id}/budget-changes
    @Nested
    @DisplayName("POST /campaigns/{id}/budget-changes")
    class BudgetChange {

        private final String url = BASE + "/" + ID + "/budget-changes";

        @Test
        void happy_201() throws Exception {
            mvc.perform(json(BUSINESS, post(url), "{\"newBudget\":200,\"reason\":\"Tăng ngân sách\"}"))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.newBudget").value(200))
                    .andExpect(jsonPath("$.reason").value("Tăng ngân sách"));
        }

        @Test
        void bien_newBudget_0_hop_le() throws Exception {
            mvc.perform(json(BUSINESS, post(url), "{\"newBudget\":0,\"reason\":\"Dừng\"}")).andExpect(status().isCreated());
        }

        @ParameterizedTest(name = "thiếu dữ liệu: {0}")
        @ValueSource(strings = {"{}", "{\"reason\":\"x\"}", "{\"newBudget\":null,\"reason\":\"x\"}",
                "{\"newBudget\":1}", "{\"newBudget\":1,\"reason\":\"\"}", "{\"newBudget\":1,\"reason\":\"   \"}",
                "{\"newBudget\":1,\"reason\":null}"})
        void thieu_du_lieu_400(String body) throws Exception {
            mvc.perform(json(BUSINESS, post(url), body)).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail").value("Validation failed"));
            verify(campaigns, never()).changeBudget(any(), any(), any(), any());
        }

        @ParameterizedTest(name = "sai format / ngoài khoảng: {0}")
        @ValueSource(strings = {"{\"newBudget\":-1,\"reason\":\"x\"}", "{\"newBudget\":\"abc\",\"reason\":\"x\"}",
                "{\"newBudget\":true,\"reason\":\"x\"}", "{\"newBudget\":1,\"reason\":\"x\""})
        void sai_format_400(String body) throws Exception {
            mvc.perform(json(BUSINESS, post(url), body)).andExpect(status().isBadRequest());
        }

        @Test
        void campaign_khong_active_422() throws Exception {
            when(campaigns.changeBudget(any(), any(), any(), any()))
                    .thenThrow(new DomainRuleViolationException("Campaign must be ACTIVE"));
            mvc.perform(json(BUSINESS, post(url), "{\"newBudget\":1,\"reason\":\"x\"}"))
                    .andExpect(status().isUnprocessableEntity());
        }

        @Test
        void sai_role_403_khong_token_401() throws Exception {
            mvc.perform(json(ADMIN, post(url), "{\"newBudget\":1,\"reason\":\"x\"}")).andExpect(status().isForbidden());
            mvc.perform(post(url).contentType("application/json").content("{\"newBudget\":1,\"reason\":\"x\"}"))
                    .andExpect(status().isUnauthorized());
        }
    }

    // ============================================================ GET /{id}/budget-changes
    @Nested
    @DisplayName("GET /campaigns/{id}/budget-changes")
    class BudgetHistory {

        private final String url = BASE + "/" + ID + "/budget-changes";

        @ParameterizedTest
        @ValueSource(strings = {BUSINESS, ADMIN, MODERATOR})
        void happy_200(String role) throws Exception {
            mvc.perform(as(role, get(url))).andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].newBudget").value(200));
        }

        @Test
        void khong_token_401() throws Exception {
            mvc.perform(get(BASE + "/bad/budget-changes")).andExpect(status().isUnauthorized());
        }
    }

    // ============================================================ số/boolean vào field chuỗi
    @Nested
    @DisplayName("Số hoặc boolean vào field String → 400 (không tự đổi thành chuỗi)")
    class KhongEpSoThanhChuoi {

        @ParameterizedTest(name = "POST /campaigns: {0}")
        @ValueSource(strings = {
                "{\"name\":123}",
                "{\"name\":1.5}",
                "{\"name\":true}",
                "{\"name\":\"A\",\"objective\":false}",
                "{\"name\":\"A\",\"platforms\":[\"tiktok\",1]}"
        })
        void tao_campaign_400(String body) throws Exception {
            mvc.perform(json(BUSINESS, post(BASE), body)).andExpect(status().isBadRequest());
            verifyNoInteractions(campaigns);
        }

        @Test
        void kpi_ten_la_so_400() throws Exception {
            mvc.perform(json(BUSINESS, put(BASE + "/" + ID + "/kpis"), "{\"kpis\":[{\"kpiName\":1,\"targetValue\":10}]}"))
                    .andExpect(status().isBadRequest());
            verify(campaigns, never()).replaceKpis(any(), any(), anyList());
        }

        @ParameterizedTest(name = "stop reason: {0}")
        @ValueSource(strings = {"{\"reason\":12345}", "{\"reason\":true}"})
        void dung_campaign_400(String body) throws Exception {
            mvc.perform(json(BUSINESS, post(BASE + "/" + ID + "/stop"), body)).andExpect(status().isBadRequest());
            verify(campaigns, never()).stop(any(), any(), any());
        }

        @Test
        void chuoi_vao_field_so_van_nhan() throws Exception {
            mvc.perform(json(BUSINESS, post(BASE), "{\"name\":\"123\",\"budget\":\"10000000\",\"requiredKocQty\":\"3\"}"))
                    .andExpect(status().isCreated());
            mvc.perform(json(BUSINESS, post(BASE + "/" + ID + "/budget-changes"), "{\"newBudget\":\"200\",\"reason\":\"Tăng\"}"))
                    .andExpect(status().isCreated());
        }
    }
}
