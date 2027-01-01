package com.coreflows.campaign.api.web;

import com.coreflows.campaign.core.domain.exception.ConflictException;
import com.coreflows.campaign.core.domain.exception.NotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;

import java.time.Instant;

import static org.hamcrest.Matchers.hasKey;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** /api/v1/internal/** — gọi service-to-service bằng X-Internal-Secret (không JWT). */
class InternalControllerRequestTest extends ApiRequestTestBase {

    private static final String KPI_URL = "/api/v1/internal/tasks/" + ID + "/kpi-result";
    private static final String MEASURED = "2027-01-08T00:00:00Z";
    private static final String VALID_KPI = "{\"views\":12000,\"likes\":800,\"measuredAt\":\"" + MEASURED + "\"}";

    @BeforeEach
    void stubHappy() {
        when(collaboration.backfillNotifications()).thenReturn(3);
        when(collaboration.recordKpiResult(any(), anyLong(), anyLong(), any())).thenReturn(true);
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder kpi(String secret,
                                                                                                  String body) {
        var req = put(KPI_URL).contentType(MediaType.APPLICATION_JSON).content(body);
        return secret == null ? req : req.header("X-Internal-Secret", secret);
    }

    @Nested
    @DisplayName("POST /internal/notifications/backfill")
    class Backfill {

        @Test
        void happy_200_tra_so_ban_ghi() throws Exception {
            mvc.perform(post("/api/v1/internal/notifications/backfill").header("X-Internal-Secret", INTERNAL_SECRET))
                    .andExpect(status().isOk()).andExpect(content().string("3"));
        }

        @ParameterizedTest(name = "secret sai: \"{0}\"")
        @ValueSource(strings = {"", " ", "wrong", "test-internal-secret ", "TEST-INTERNAL-SECRET", "test-internal-secre"})
        void secret_sai_403(String secret) throws Exception {
            mvc.perform(post("/api/v1/internal/notifications/backfill").header("X-Internal-Secret", secret))
                    .andExpect(status().isForbidden());
            verifyNoInteractions(collaboration);
        }

        @Test
        void thieu_secret_403_va_jwt_khong_thay_the_duoc_secret() throws Exception {
            mvc.perform(post("/api/v1/internal/notifications/backfill")).andExpect(status().isForbidden());
            mvc.perform(as(ADMIN, post("/api/v1/internal/notifications/backfill"))).andExpect(status().isForbidden());
            verifyNoInteractions(collaboration);
        }
    }

    @Nested
    @DisplayName("PUT /internal/tasks/{taskId}/kpi-result")
    class KpiResult {

        @Test
        void happy_204() throws Exception {
            mvc.perform(kpi(INTERNAL_SECRET, VALID_KPI)).andExpect(status().isNoContent());
            verify(collaboration).recordKpiResult(eq(ID), eq(12000L), eq(800L), eq(Instant.parse(MEASURED)));
        }

        @Test
        void happy_task_khong_co_kpi_van_204() throws Exception {
            when(collaboration.recordKpiResult(any(), anyLong(), anyLong(), any())).thenReturn(false);
            mvc.perform(kpi(INTERNAL_SECRET, VALID_KPI)).andExpect(status().isNoContent());
        }

        @Test
        void bien_0_va_long_max_hop_le() throws Exception {
            mvc.perform(kpi(INTERNAL_SECRET, "{\"views\":0,\"likes\":0,\"measuredAt\":\"" + MEASURED + "\"}"))
                    .andExpect(status().isNoContent());
            mvc.perform(kpi(INTERNAL_SECRET, "{\"views\":" + Long.MAX_VALUE + ",\"likes\":" + Long.MAX_VALUE
                    + ",\"measuredAt\":\"" + MEASURED + "\"}")).andExpect(status().isNoContent());
        }

        @ParameterizedTest(name = "thiếu dữ liệu: {0}")
        @ValueSource(strings = {
                "{}",
                "{\"likes\":1,\"measuredAt\":\"2027-01-08T00:00:00Z\"}",
                "{\"views\":1,\"measuredAt\":\"2027-01-08T00:00:00Z\"}",
                "{\"views\":1,\"likes\":1}",
                "{\"views\":null,\"likes\":1,\"measuredAt\":\"2027-01-08T00:00:00Z\"}",
                "{\"views\":1,\"likes\":null,\"measuredAt\":\"2027-01-08T00:00:00Z\"}",
                "{\"views\":1,\"likes\":1,\"measuredAt\":null}"
        })
        void thieu_du_lieu_400(String body) throws Exception {
            mvc.perform(kpi(INTERNAL_SECRET, body)).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail").value("Validation failed"));
            verify(collaboration, never()).recordKpiResult(any(), anyLong(), anyLong(), any());
        }

        @ParameterizedTest(name = "âm: {0}")
        @ValueSource(strings = {"views", "likes"})
        void so_am_400(String field) throws Exception {
            String body = VALID_KPI.replace("\"" + field + "\":" + (field.equals("views") ? "12000" : "800"),
                    "\"" + field + "\":-1");
            mvc.perform(kpi(INTERNAL_SECRET, body)).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors", hasKey(field)));
        }

        @ParameterizedTest(name = "sai format: {0}")
        @ValueSource(strings = {
                "{\"views\":\"nhieu\",\"likes\":1,\"measuredAt\":\"2027-01-08T00:00:00Z\"}",
                "{\"views\":99999999999999999999,\"likes\":1,\"measuredAt\":\"2027-01-08T00:00:00Z\"}",
                "{\"views\":1,\"likes\":[1],\"measuredAt\":\"2027-01-08T00:00:00Z\"}",
                "{\"views\":1,\"likes\":1,\"measuredAt\":\"2027-01-08\"}",
                "{\"views\":1,\"likes\":1,\"measuredAt\":\"08/01/2027\"}",
                "{\"views\":1,\"likes\":1,\"measuredAt\":\"\"}",
                "{\"views\":1,\"likes\":1",
                "[]"
        })
        void sai_format_400(String body) throws Exception {
            mvc.perform(kpi(INTERNAL_SECRET, body)).andExpect(status().isBadRequest());
            verify(collaboration, never()).recordKpiResult(any(), anyLong(), anyLong(), any());
        }

        @Test
        void khong_body_400_taskId_sai_400() throws Exception {
            mvc.perform(put(KPI_URL).header("X-Internal-Secret", INTERNAL_SECRET).contentType(MediaType.APPLICATION_JSON))
                    .andExpect(status().isBadRequest());
            mvc.perform(put("/api/v1/internal/tasks/abc/kpi-result").header("X-Internal-Secret", INTERNAL_SECRET)
                    .contentType(MediaType.APPLICATION_JSON).content(VALID_KPI)).andExpect(status().isBadRequest());
        }

        @ParameterizedTest(name = "secret sai/thiếu: \"{0}\"")
        @ValueSource(strings = {"", "wrong", "Bearer " + INTERNAL_SECRET})
        void secret_sai_403(String secret) throws Exception {
            mvc.perform(kpi(secret, VALID_KPI)).andExpect(status().isForbidden());
            mvc.perform(kpi(null, VALID_KPI)).andExpect(status().isForbidden());
            verify(collaboration, never()).recordKpiResult(any(), anyLong(), anyLong(), any());
        }

        @Test
        void ghi_chu_body_sai_duoc_validate_truoc_secret() throws Exception {
            // Hành vi hiện tại: @Valid chạy trước kiểm secret trong thân method → thiếu secret + body sai trả 400 chứ không 403.
            mvc.perform(kpi(null, "{}")).andExpect(status().isBadRequest());
        }

        @Test
        void task_khong_ton_tai_404_da_chot_409() throws Exception {
            when(collaboration.recordKpiResult(any(), anyLong(), anyLong(), any()))
                    .thenThrow(new NotFoundException("Task", ID))
                    .thenThrow(new ConflictException("Workspace đã chốt điểm"));
            mvc.perform(kpi(INTERNAL_SECRET, VALID_KPI)).andExpect(status().isNotFound());
            mvc.perform(kpi(INTERNAL_SECRET, VALID_KPI)).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.detail").value("Workspace đã chốt điểm"));
        }
    }
}
