package com.coreflows.campaign.api.web;

import com.coreflows.campaign.core.application.port.in.CollaborationUseCase.TaskAction;
import com.coreflows.campaign.core.application.port.in.PageResult;
import com.coreflows.campaign.core.application.port.out.TaskRevisionRepositoryPort.Revision;
import com.coreflows.campaign.core.domain.exception.ConflictException;
import com.coreflows.campaign.core.domain.exception.DomainRuleViolationException;
import com.coreflows.campaign.core.domain.exception.NotFoundException;
import com.coreflows.campaign.core.domain.exception.OperationNotPermittedException;
import com.coreflows.campaign.core.domain.model.Task;
import com.coreflows.campaign.core.domain.model.TaskStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Workspace / task / tin nhắn — WorkspaceController. */
class WorkspaceControllerRequestTest extends ApiRequestTestBase {

    private static final String WS = "/api/v1/workspaces/" + ID;
    private static final String TASK = "/api/v1/tasks/" + ID;
    private static final String DEADLINE = "2027-03-01T10:00:00Z";
    private static final String VALID_TASK = "{\"title\":\"Quay video\",\"description\":\"30s\",\"deadline\":\""
            + DEADLINE + "\",\"weightPercent\":50,\"kpiTargetViews\":10000,\"kpiTargetLikes\":500}";

    @BeforeEach
    void stubHappy() {
        when(collaboration.get(any(), any())).thenReturn(Fixtures.workspaceView());
        when(collaboration.confirmAgreement(any(), any())).thenReturn(Fixtures.workspaceView());
        when(collaboration.reviseTerms(any(), any(), any())).thenReturn(Fixtures.workspaceView());
        when(collaboration.finalizeScores(any(), any())).thenReturn(Fixtures.workspaceView());
        when(collaboration.createTask(any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(Fixtures.task());
        when(collaboration.updateTask(any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(Fixtures.task());
        when(collaboration.changeTaskWeight(any(), any(), any())).thenReturn(Fixtures.task());
        when(collaboration.scoreTask(any(), any(), anyInt())).thenReturn(Fixtures.task());
        when(collaboration.overrideAchievedPercent(any(), any(), any(), any())).thenReturn(Fixtures.task());
        when(collaboration.listTasks(any(), any())).thenReturn(List.of(Fixtures.task()));
        when(collaboration.changeTaskStatus(any(), any(), any())).thenReturn(Fixtures.task());
        when(collaboration.reconcileApprovedDraft(any(), any(), any())).thenReturn(Fixtures.task());
        when(collaboration.reopenRevision(any(), any(), any(), any(), any())).thenReturn(Fixtures.task());
        when(collaboration.extendOverdue(any(), any(), any())).thenReturn(Fixtures.task());
        when(collaboration.taskRevision(any(), any(), any())).thenReturn(Optional.empty());
        when(collaboration.lateSubmissions(any(), anyInt(), anyLong())).thenReturn(List.of());
        when(collaboration.listMyKocTasks(any(), any()))
                .thenReturn(new PageResult<>(List.of(Fixtures.taskWithContext()), 0, 10, 1));
        when(collaboration.listOverdueTasks(any())).thenReturn(List.of(Fixtures.taskWithContext()));
        when(collaboration.sendMessage(any(), any(), any())).thenReturn(Fixtures.message());
        when(collaboration.listMessages(any(), any(), any()))
                .thenReturn(new PageResult<>(List.of(Fixtures.message()), 0, 50, 1));
    }

    // ============================================================ GET /workspaces/{id}
    @Nested
    @DisplayName("GET /workspaces/{id}")
    class GetWorkspace {

        @ParameterizedTest
        @ValueSource(strings = {BUSINESS, KOC, ADMIN, MODERATOR})
        void happy_200(String role) throws Exception {
            mvc.perform(as(role, get(WS))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("ACTIVE"))
                    .andExpect(jsonPath("$.agreements").isArray());
        }

        @Test
        void id_sai_400_va_404_403() throws Exception {
            mvc.perform(as(KOC, get("/api/v1/workspaces/abc"))).andExpect(status().isBadRequest());
            when(collaboration.get(any(), any())).thenThrow(new NotFoundException("Workspace", ID))
                    .thenThrow(new OperationNotPermittedException("no"));
            mvc.perform(as(KOC, get(WS))).andExpect(status().isNotFound());
            mvc.perform(as(KOC, get(WS))).andExpect(status().isForbidden());
        }

        @Test
        void khong_token_401() throws Exception {
            mvc.perform(get(WS)).andExpect(status().isUnauthorized());
        }
    }

    // ============================================================ POST /workspaces/{id}/agreement/confirm
    @Nested
    @DisplayName("POST /workspaces/{id}/agreement/confirm")
    class ConfirmAgreement {

        @Test
        void happy_200() throws Exception {
            mvc.perform(as(KOC, post(WS + "/agreement/confirm"))).andExpect(status().isOk());
        }

        @Test
        void sai_role_403_khong_token_401_id_sai_400() throws Exception {
            mvc.perform(as(BUSINESS, post(WS + "/agreement/confirm"))).andExpect(status().isForbidden());
            mvc.perform(post(WS + "/agreement/confirm")).andExpect(status().isUnauthorized());
            mvc.perform(as(KOC, post("/api/v1/workspaces/1/agreement/confirm"))).andExpect(status().isBadRequest());
        }

        @Test
        void da_xac_nhan_409() throws Exception {
            when(collaboration.confirmAgreement(any(), any())).thenThrow(new ConflictException("Đã xác nhận"));
            mvc.perform(as(KOC, post(WS + "/agreement/confirm"))).andExpect(status().isConflict());
        }
    }

    // ============================================================ POST /workspaces/{id}/agreements
    @Nested
    @DisplayName("POST /workspaces/{id}/agreements — đổi điều khoản")
    class ReviseTerms {

        @Test
        void happy_200_bien_50_ky_tu() throws Exception {
            mvc.perform(json(BUSINESS, post(WS + "/agreements"), "{\"termsVersion\":\"v2\"}")).andExpect(status().isOk());
            mvc.perform(json(BUSINESS, post(WS + "/agreements"), "{\"termsVersion\":\"" + str(50) + "\"}"))
                    .andExpect(status().isOk());
        }

        @ParameterizedTest
        @ValueSource(strings = {"{}", "{\"termsVersion\":null}", "{\"termsVersion\":\"\"}", "{\"termsVersion\":\"  \"}",
                "{\"termsVersion\":[\"v2\"]}", "{\"termsVersion\":"})
        void thieu_hoac_sai_400(String body) throws Exception {
            mvc.perform(json(BUSINESS, post(WS + "/agreements"), body)).andExpect(status().isBadRequest());
            verify(collaboration, never()).reviseTerms(any(), any(), any());
        }

        @Test
        void vuot_50_ky_tu_400() throws Exception {
            mvc.perform(json(BUSINESS, post(WS + "/agreements"), "{\"termsVersion\":\"" + str(51) + "\"}"))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors", hasKey("termsVersion")));
        }

        @Test
        void khong_body_400_sai_role_403() throws Exception {
            mvc.perform(as(BUSINESS, post(WS + "/agreements")).contentType("application/json"))
                    .andExpect(status().isBadRequest());
            mvc.perform(json(KOC, post(WS + "/agreements"), "{\"termsVersion\":\"v2\"}")).andExpect(status().isForbidden());
        }
    }

    // ============================================================ POST /workspaces/{id}/tasks, PUT /tasks/{id}
    @Nested
    @DisplayName("POST /workspaces/{id}/tasks và PUT /tasks/{id} — TaskRequest")
    class TaskCreateUpdate {

        @Test
        void tao_happy_201() throws Exception {
            mvc.perform(json(BUSINESS, post(WS + "/tasks"), VALID_TASK)).andExpect(status().isCreated())
                    .andExpect(jsonPath("$.title").value("Quay video"))
                    .andExpect(jsonPath("$.status").value("PENDING"));
            verify(collaboration).createTask(any(), eq(ID), eq("Quay video"), eq("30s"), eq(Instant.parse(DEADLINE)),
                    eq(new BigDecimal("50")), eq(10000L), eq(500L));
        }

        @Test
        void sua_happy_200() throws Exception {
            mvc.perform(json(BUSINESS, put(TASK), VALID_TASK)).andExpect(status().isOk());
        }

        @Test
        void chi_co_field_bat_buoc_hop_le_kpi_weight_null() throws Exception {
            mvc.perform(json(BUSINESS, post(WS + "/tasks"), "{\"title\":\"T\",\"deadline\":\"" + DEADLINE + "\"}"))
                    .andExpect(status().isCreated());
            verify(collaboration).createTask(any(), eq(ID), eq("T"), isNull(), any(), isNull(), isNull(), isNull());
        }

        @ParameterizedTest(name = "biên hợp lệ weight={0}")
        @ValueSource(strings = {"0.01", "100", "100.00", "33.33"})
        void bien_weight_hop_le(String w) throws Exception {
            mvc.perform(json(BUSINESS, post(WS + "/tasks"), VALID_TASK.replace("\"weightPercent\":50",
                    "\"weightPercent\":" + w))).andExpect(status().isCreated());
        }

        @Test
        void bien_title_255_va_kpi_1_hop_le() throws Exception {
            mvc.perform(json(BUSINESS, post(WS + "/tasks"), "{\"title\":\"" + str(255) + "\",\"deadline\":\"" + DEADLINE
                    + "\",\"kpiTargetViews\":1,\"kpiTargetLikes\":1}")).andExpect(status().isCreated());
        }

        @ParameterizedTest(name = "thiếu dữ liệu: {0}")
        @ValueSource(strings = {
                "{}",
                "{\"deadline\":\"" + DEADLINE + "\"}",
                "{\"title\":null,\"deadline\":\"" + DEADLINE + "\"}",
                "{\"title\":\"\",\"deadline\":\"" + DEADLINE + "\"}",
                "{\"title\":\"   \",\"deadline\":\"" + DEADLINE + "\"}",
                "{\"title\":\"T\"}",
                "{\"title\":\"T\",\"deadline\":null}"
        })
        void thieu_du_lieu_400(String body) throws Exception {
            mvc.perform(json(BUSINESS, post(WS + "/tasks"), body)).andExpect(status().isBadRequest());
            mvc.perform(json(BUSINESS, put(TASK), body)).andExpect(status().isBadRequest());
            verify(collaboration, never()).createTask(any(), any(), any(), any(), any(), any(), any(), any());
            verify(collaboration, never()).updateTask(any(), any(), any(), any(), any(), any(), any(), any());
        }

        @Test
        void thieu_deadline_co_message_tieng_viet() throws Exception {
            mvc.perform(json(BUSINESS, post(WS + "/tasks"), "{\"title\":\"T\"}"))
                    .andExpect(jsonPath("$.errors.deadline", containsString("bắt buộc")));
        }

        @ParameterizedTest(name = "ngoài khoảng / sai scale: {0}")
        @CsvSource(delimiter = '|', value = {
                "\"weightPercent\":0       | weightPercent",
                "\"weightPercent\":-1      | weightPercent",
                "\"weightPercent\":100.01  | weightPercent",
                "\"weightPercent\":1000    | weightPercent",
                "\"weightPercent\":33.333  | weightPercent",
                "\"kpiTargetViews\":0      | kpiTargetViews",
                "\"kpiTargetViews\":-5     | kpiTargetViews",
                "\"kpiTargetLikes\":0      | kpiTargetLikes",
                "\"kpiTargetLikes\":-1     | kpiTargetLikes"
        })
        void ngoai_khoang_400(String fragment, String field) throws Exception {
            String body = "{\"title\":\"T\",\"deadline\":\"" + DEADLINE + "\"," + fragment.trim() + "}";
            mvc.perform(json(BUSINESS, post(WS + "/tasks"), body)).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors", hasKey(field)));
        }

        @Test
        void title_256_ky_tu_400() throws Exception {
            mvc.perform(json(BUSINESS, post(WS + "/tasks"), "{\"title\":\"" + str(256) + "\",\"deadline\":\"" + DEADLINE
                    + "\"}")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors", hasKey("title")));
        }

        @ParameterizedTest(name = "sai format: {0}")
        @ValueSource(strings = {
                "\"deadline\":\"2027-03-01\"",
                "\"deadline\":\"01/03/2027\"",
                "\"deadline\":\"2027-13-01T00:00:00Z\"",
                "\"deadline\":true",
                "\"weightPercent\":\"nam muoi\"",
                "\"kpiTargetViews\":\"nhieu\"",
                "\"kpiTargetViews\":99999999999999999999",
                "\"kpiTargetLikes\":[1]"
        })
        void sai_format_400(String fragment) throws Exception {
            String body = "{\"title\":\"T\"," + fragment + (fragment.startsWith("\"deadline\"") ? "" : ",\"deadline\":\""
                    + DEADLINE + "\"") + "}";
            mvc.perform(json(BUSINESS, post(WS + "/tasks"), body)).andExpect(status().isBadRequest());
        }

        @Test
        void json_hong_va_khong_body_400() throws Exception {
            mvc.perform(json(BUSINESS, post(WS + "/tasks"), "{\"title\":")).andExpect(status().isBadRequest());
            mvc.perform(as(BUSINESS, put(TASK)).contentType("application/json")).andExpect(status().isBadRequest());
        }

        @Test
        void id_sai_400() throws Exception {
            mvc.perform(json(BUSINESS, post("/api/v1/workspaces/bad/tasks"), VALID_TASK)).andExpect(status().isBadRequest());
            mvc.perform(json(BUSINESS, put("/api/v1/tasks/bad"), VALID_TASK)).andExpect(status().isBadRequest());
        }

        @Test
        void loi_nghiep_vu_tong_weight_vuot_100_422_da_chot_409() throws Exception {
            when(collaboration.createTask(any(), any(), any(), any(), any(), any(), any(), any()))
                    .thenThrow(new DomainRuleViolationException("Tổng tỷ lệ các task vượt 100%"))
                    .thenThrow(new ConflictException("Đã chốt điểm"));
            mvc.perform(json(BUSINESS, post(WS + "/tasks"), VALID_TASK)).andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.detail").value("Tổng tỷ lệ các task vượt 100%"));
            mvc.perform(json(BUSINESS, post(WS + "/tasks"), VALID_TASK)).andExpect(status().isConflict());
        }

        @Test
        void sai_role_403_khong_token_401() throws Exception {
            mvc.perform(json(KOC, post(WS + "/tasks"), VALID_TASK)).andExpect(status().isForbidden());
            mvc.perform(json(ADMIN, put(TASK), VALID_TASK)).andExpect(status().isForbidden());
            mvc.perform(post(WS + "/tasks").contentType("application/json").content(VALID_TASK))
                    .andExpect(status().isUnauthorized());
        }
    }

    // ============================================================ DELETE /tasks/{id}
    @Nested
    @DisplayName("DELETE /tasks/{id}")
    class DeleteTask {

        @Test
        void happy_204() throws Exception {
            mvc.perform(as(BUSINESS, delete(TASK))).andExpect(status().isNoContent());
            verify(collaboration).deleteTask(any(), eq(ID));
        }

        @Test
        void task_da_bat_dau_422_khong_thay_404() throws Exception {
            doThrow(new DomainRuleViolationException("Task đã bắt đầu")).when(collaboration).deleteTask(any(), any());
            mvc.perform(as(BUSINESS, delete(TASK))).andExpect(status().isUnprocessableEntity());
            doThrow(new NotFoundException("Task", ID)).when(collaboration).deleteTask(any(), any());
            mvc.perform(as(BUSINESS, delete(TASK))).andExpect(status().isNotFound());
            // Không hỏi được content-service task đã có bản nháp chưa → 503 kèm message.
            doThrow(new com.coreflows.campaign.core.domain.exception.DependencyUnavailableException(
                    "Chưa kiểm tra được bản nháp của nhiệm vụ, thử lại sau")).when(collaboration).deleteTask(any(), any());
            mvc.perform(as(BUSINESS, delete(TASK))).andExpect(status().isServiceUnavailable())
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.detail")
                            .value("Chưa kiểm tra được bản nháp của nhiệm vụ, thử lại sau"));
        }

        @Test
        void id_sai_400_sai_role_403_khong_token_401() throws Exception {
            mvc.perform(as(BUSINESS, delete("/api/v1/tasks/x"))).andExpect(status().isBadRequest());
            mvc.perform(as(KOC, delete(TASK))).andExpect(status().isForbidden());
            mvc.perform(delete(TASK)).andExpect(status().isUnauthorized());
        }
    }

    // ============================================================ PUT /tasks/{id}/weight
    @Nested
    @DisplayName("PUT /tasks/{id}/weight")
    class Weight {

        @ParameterizedTest
        @ValueSource(strings = {"0.01", "50", "100"})
        void happy_200_bien(String w) throws Exception {
            mvc.perform(json(BUSINESS, put(TASK + "/weight"), "{\"weightPercent\":" + w + "}")).andExpect(status().isOk());
        }

        @ParameterizedTest(name = "không hợp lệ: {0}")
        @ValueSource(strings = {"{}", "{\"weightPercent\":null}", "{\"weightPercent\":0}", "{\"weightPercent\":-0.01}",
                "{\"weightPercent\":100.01}", "{\"weightPercent\":12.345}", "{\"weightPercent\":\"abc\"}",
                "{\"weightPercent\":}", "[]"})
        void khong_hop_le_400(String body) throws Exception {
            mvc.perform(json(BUSINESS, put(TASK + "/weight"), body)).andExpect(status().isBadRequest());
            verify(collaboration, never()).changeTaskWeight(any(), any(), any());
        }

        @Test
        void tong_vuot_100_422_da_chot_409_sai_role_403() throws Exception {
            when(collaboration.changeTaskWeight(any(), any(), any()))
                    .thenThrow(new DomainRuleViolationException("vượt 100%")).thenThrow(new ConflictException("đã chốt"));
            mvc.perform(json(BUSINESS, put(TASK + "/weight"), "{\"weightPercent\":60}"))
                    .andExpect(status().isUnprocessableEntity());
            mvc.perform(json(BUSINESS, put(TASK + "/weight"), "{\"weightPercent\":60}")).andExpect(status().isConflict());
            mvc.perform(json(KOC, put(TASK + "/weight"), "{\"weightPercent\":60}")).andExpect(status().isForbidden());
        }
    }

    // ============================================================ PUT /tasks/{id}/score
    @Nested
    @DisplayName("PUT /tasks/{id}/score")
    class Score {

        @ParameterizedTest
        @ValueSource(ints = {0, 5, 10})
        void happy_200_bien(int score) throws Exception {
            mvc.perform(json(BUSINESS, put(TASK + "/score"), "{\"score\":" + score + "}")).andExpect(status().isOk());
            verify(collaboration).scoreTask(any(), eq(ID), eq(score));
        }

        @ParameterizedTest(name = "không hợp lệ: {0}")
        @ValueSource(strings = {"{}", "{\"score\":null}", "{\"score\":-1}", "{\"score\":11}", "{\"score\":\"tam\"}",
                "{\"score\":99999999999}", "{\"score\":true}", "{score:5}"})
        void khong_hop_le_400(String body) throws Exception {
            mvc.perform(json(BUSINESS, put(TASK + "/score"), body)).andExpect(status().isBadRequest());
            verify(collaboration, never()).scoreTask(any(), any(), anyInt());
        }

        @Test
        void diem_thap_phan_phai_400() throws Exception {
            mvc.perform(json(BUSINESS, put(TASK + "/score"), "{\"score\":7.5}")).andExpect(status().isBadRequest());
        }

        @Test
        void task_chua_done_422_sai_role_403() throws Exception {
            when(collaboration.scoreTask(any(), any(), anyInt()))
                    .thenThrow(new DomainRuleViolationException("Task chưa DONE"));
            mvc.perform(json(BUSINESS, put(TASK + "/score"), "{\"score\":5}")).andExpect(status().isUnprocessableEntity());
            mvc.perform(json(KOC, put(TASK + "/score"), "{\"score\":5}")).andExpect(status().isForbidden());
        }
    }

    // ============================================================ PUT /tasks/{id}/achieved-percent
    @Nested
    @DisplayName("PUT /tasks/{id}/achieved-percent")
    class AchievedPercent {

        @ParameterizedTest
        @ValueSource(strings = {"0", "0.01", "55.5", "100", "100.00"})
        void happy_200_bien(String p) throws Exception {
            mvc.perform(json(BUSINESS, put(TASK + "/achieved-percent"), "{\"achievedPercent\":" + p + "}"))
                    .andExpect(status().isOk());
        }

        @ParameterizedTest(name = "không hợp lệ: {0}")
        @ValueSource(strings = {"{}", "{\"achievedPercent\":null}", "{\"achievedPercent\":-0.01}",
                "{\"achievedPercent\":100.01}", "{\"achievedPercent\":150}", "{\"achievedPercent\":50.123}",
                "{\"achievedPercent\":\"50%\"}", "{\"achievedPercent\":"})
        void khong_hop_le_400(String body) throws Exception {
            mvc.perform(json(BUSINESS, put(TASK + "/achieved-percent"), body)).andExpect(status().isBadRequest());
            verify(collaboration, never()).overrideAchievedPercent(any(), any(), any(), any());
        }

        @Test
        void task_khong_co_kpi_422_da_chot_409_sai_role_403() throws Exception {
            when(collaboration.overrideAchievedPercent(any(), any(), any(), any()))
                    .thenThrow(new DomainRuleViolationException("Task không có KPI"))
                    .thenThrow(new ConflictException("Đã chốt"));
            String url = TASK + "/achieved-percent";
            mvc.perform(json(BUSINESS, put(url), "{\"achievedPercent\":50}")).andExpect(status().isUnprocessableEntity());
            mvc.perform(json(BUSINESS, put(url), "{\"achievedPercent\":50}")).andExpect(status().isConflict());
            mvc.perform(json(KOC, put(url), "{\"achievedPercent\":50}")).andExpect(status().isForbidden());
            mvc.perform(put(url).contentType("application/json").content("{\"achievedPercent\":50}"))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        void reason_truyen_xuong_use_case_va_tra_ve_trong_response() throws Exception {
            Task t = Task.restore(UUID.randomUUID(), ID, "V", null, null, TaskStatus.DONE, new BigDecimal("50"), null,
                    new Task.Kpi(1000L, null, 800L, 0L, null, new BigDecimal("40"), true, "Đăng trễ 2 ngày"), null);
            when(collaboration.overrideAchievedPercent(any(), any(), any(), eq("  Đăng trễ 2 ngày "))).thenReturn(t);
            mvc.perform(json(BUSINESS, put(TASK + "/achieved-percent"),
                            "{\"achievedPercent\":40,\"reason\":\"  Đăng trễ 2 ngày \"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.achievedPercentReason").value("Đăng trễ 2 ngày"))
                    .andExpect(jsonPath("$.kpiMeasuredPercent").value(80.0))
                    .andExpect(jsonPath("$.statusBeforeOverdue").doesNotExist())
                    .andExpect(jsonPath("$.editable").value(false));
        }

        @Test
        void khong_gui_reason_thi_use_case_nhan_null() throws Exception {
            mvc.perform(json(BUSINESS, put(TASK + "/achieved-percent"), "{\"achievedPercent\":90}"))
                    .andExpect(status().isOk());
            verify(collaboration).overrideAchievedPercent(any(), any(), any(), isNull());
        }

        @Test
        void reason_sai_kieu_hoac_qua_dai_400() throws Exception {
            String url = TASK + "/achieved-percent";
            mvc.perform(json(BUSINESS, put(url), "{\"achievedPercent\":10,\"reason\":{\"a\":1}}"))
                    .andExpect(status().isBadRequest());
            mvc.perform(json(BUSINESS, put(url), "{\"achievedPercent\":10,\"reason\":[\"abcde\"]}"))
                    .andExpect(status().isBadRequest());
            mvc.perform(json(BUSINESS, put(url), "{\"achievedPercent\":10,\"reason\":\"" + "x".repeat(2001) + "\"}"))
                    .andExpect(status().isBadRequest());
            verify(collaboration, never()).overrideAchievedPercent(any(), any(), any(), any());
        }

        @Test
        void thieu_reason_khi_ha_thap_422() throws Exception {
            when(collaboration.overrideAchievedPercent(any(), any(), any(), any()))
                    .thenThrow(new DomainRuleViolationException("% đạt thấp hơn số đo (80%) — nhập lý do"));
            mvc.perform(json(BUSINESS, put(TASK + "/achieved-percent"), "{\"achievedPercent\":10}"))
                    .andExpect(status().isUnprocessableEntity());
        }
    }

    // ============================================================ POST /workspaces/{id}/scores/finalize
    @Nested
    @DisplayName("POST /workspaces/{id}/scores/finalize")
    class Finalize {

        @Test
        void happy_200() throws Exception {
            mvc.perform(as(BUSINESS, post(WS + "/scores/finalize"))).andExpect(status().isOk());
        }

        @Test
        void chua_du_diem_422_sai_role_403_id_sai_400() throws Exception {
            when(collaboration.finalizeScores(any(), any()))
                    .thenThrow(new DomainRuleViolationException("Task chưa chấm điểm"));
            mvc.perform(as(BUSINESS, post(WS + "/scores/finalize"))).andExpect(status().isUnprocessableEntity());
            mvc.perform(as(KOC, post(WS + "/scores/finalize"))).andExpect(status().isForbidden());
            mvc.perform(as(BUSINESS, post("/api/v1/workspaces/x/scores/finalize"))).andExpect(status().isBadRequest());
        }
    }

    // ============================================================ GET /workspaces/{id}/tasks
    @Nested
    @DisplayName("GET /workspaces/{id}/tasks")
    class ListWorkspaceTasks {

        @ParameterizedTest
        @ValueSource(strings = {BUSINESS, KOC, ADMIN})
        void happy_200(String role) throws Exception {
            mvc.perform(as(role, get(WS + "/tasks"))).andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].title").value("Quay video"));
        }

        @Test
        void tra_trang_thai_truoc_qua_han_va_editable() throws Exception {
            Task neverStarted = Task.restore(UUID.randomUUID(), ID, "Chưa làm", null, Instant.parse("2026-01-01T00:00:00Z"),
                    TaskStatus.OVERDUE, TaskStatus.PENDING, BigDecimal.TEN, null, Task.Kpi.NONE, null);
            Task started = Task.restore(UUID.randomUUID(), ID, "Đang làm", null, Instant.parse("2026-01-01T00:00:00Z"),
                    TaskStatus.OVERDUE, TaskStatus.IN_PROGRESS, BigDecimal.TEN, null, Task.Kpi.NONE, null);
            when(collaboration.listTasks(any(), any())).thenReturn(List.of(neverStarted, started, Fixtures.task()));
            mvc.perform(as(BUSINESS, get(WS + "/tasks"))).andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].statusBeforeOverdue").value("PENDING"))
                    .andExpect(jsonPath("$[0].editable").value(true))
                    .andExpect(jsonPath("$[1].statusBeforeOverdue").value("IN_PROGRESS"))
                    .andExpect(jsonPath("$[1].editable").value(false))
                    .andExpect(jsonPath("$[2].editable").value(true))
                    .andExpect(jsonPath("$[2].kpiMeasuredPercent").doesNotExist());
        }

        @Test
        void id_sai_400_khong_token_401() throws Exception {
            mvc.perform(as(KOC, get("/api/v1/workspaces/x/tasks"))).andExpect(status().isBadRequest());
            mvc.perform(get(WS + "/tasks")).andExpect(status().isUnauthorized());
        }
    }

    // ============================================================ POST /tasks/{id}/{action}
    @Nested
    @DisplayName("POST /tasks/{id}/{action} — đổi trạng thái task")
    class ChangeStatus {

        @ParameterizedTest(name = "action={0} → {1}")
        @CsvSource({"start, START", "submit, SUBMIT", "request-revision, REQUEST_REVISION", "complete, COMPLETE",
                "START, START", "Request-Revision, REQUEST_REVISION"})
        void happy_200(String action, TaskAction expected) throws Exception {
            mvc.perform(as(KOC, post(TASK + "/" + action))).andExpect(status().isOk());
            verify(collaboration).changeTaskStatus(any(), eq(ID), eq(expected));
        }

        @ParameterizedTest(name = "action không tồn tại: {0}")
        @ValueSource(strings = {"approve", "finish", "start_", "request_revisionx", "%20"})
        void action_sai_400(String action) throws Exception {
            mvc.perform(as(KOC, post(TASK + "/" + action))).andExpect(status().isBadRequest());
            verify(collaboration, never()).changeTaskStatus(any(), any(), any());
        }

        @Test
        void id_sai_400_khong_token_401() throws Exception {
            mvc.perform(as(KOC, post("/api/v1/tasks/x/start"))).andExpect(status().isBadRequest());
            mvc.perform(post(TASK + "/start")).andExpect(status().isUnauthorized());
        }

        @Test
        void sai_vai_tro_cho_action_403_chuyen_sai_422() throws Exception {
            when(collaboration.changeTaskStatus(any(), any(), any()))
                    .thenThrow(new OperationNotPermittedException("Chỉ KOC được start"))
                    .thenThrow(new DomainRuleViolationException("Không thể submit từ PENDING"));
            mvc.perform(as(BUSINESS, post(TASK + "/start"))).andExpect(status().isForbidden());
            mvc.perform(as(KOC, post(TASK + "/submit"))).andExpect(status().isUnprocessableEntity());
        }
    }

    // ============================================================ POST /tasks/{id}/sync-approved-draft
    @Nested
    @DisplayName("POST /tasks/{id}/sync-approved-draft")
    class SyncApprovedDraft {

        @ParameterizedTest
        @ValueSource(strings = {KOC, BUSINESS})
        void happy_200_truyen_token_nguoi_goi(String role) throws Exception {
            mvc.perform(as(role, post(TASK + "/sync-approved-draft"))).andExpect(status().isOk());
            verify(collaboration).reconcileApprovedDraft(any(), eq(ID), eq(role));
        }

        @Test
        void sai_role_403_id_sai_400_khong_token_401() throws Exception {
            mvc.perform(as(ADMIN, post(TASK + "/sync-approved-draft"))).andExpect(status().isForbidden());
            mvc.perform(as(KOC, post("/api/v1/tasks/x/sync-approved-draft"))).andExpect(status().isBadRequest());
            mvc.perform(post(TASK + "/sync-approved-draft")).andExpect(status().isUnauthorized());
        }
    }

    // ============================================================ POST /tasks/{id}/reopen-revision
    @Nested
    @DisplayName("POST /tasks/{id}/reopen-revision")
    class ReopenRevision {

        private final String url = TASK + "/reopen-revision";
        private final String valid = "{\"draftId\":\"" + UUID.randomUUID() + "\",\"deadline\":\"" + DEADLINE + "\"}";

        @Test
        void happy_200() throws Exception {
            mvc.perform(json(BUSINESS, post(url), valid)).andExpect(status().isOk());
            verify(collaboration).reopenRevision(any(), eq(ID), any(), eq(Instant.parse(DEADLINE)), eq(BUSINESS));
        }

        @ParameterizedTest(name = "không hợp lệ: {0}")
        @ValueSource(strings = {"{}", "{\"deadline\":\"2027-03-01T10:00:00Z\"}",
                "{\"draftId\":\"" + "11111111-1111-1111-1111-111111111111" + "\"}",
                "{\"draftId\":null,\"deadline\":\"2027-03-01T10:00:00Z\"}",
                "{\"draftId\":\"abc\",\"deadline\":\"2027-03-01T10:00:00Z\"}",
                "{\"draftId\":\"11111111-1111-1111-1111-111111111111\",\"deadline\":\"mai\"}",
                "{\"draftId\":\"11111111-1111-1111-1111-111111111111\",\"deadline\":\"2027-03-01\"}",
                "{\"draftId\":"})
        void khong_hop_le_400(String body) throws Exception {
            mvc.perform(json(BUSINESS, post(url), body)).andExpect(status().isBadRequest());
            verify(collaboration, never()).reopenRevision(any(), any(), any(), any(), any());
        }

        @Test
        void loi_nghiep_vu_va_quyen() throws Exception {
            when(collaboration.reopenRevision(any(), any(), any(), any(), any()))
                    .thenThrow(new DomainRuleViolationException("deadline phải ở tương lai"))
                    .thenThrow(new NotFoundException("Draft", ID));
            mvc.perform(json(BUSINESS, post(url), valid)).andExpect(status().isUnprocessableEntity());
            mvc.perform(json(BUSINESS, post(url), valid)).andExpect(status().isNotFound());
            mvc.perform(json(KOC, post(url), valid)).andExpect(status().isForbidden());
            mvc.perform(post(url).contentType("application/json").content(valid)).andExpect(status().isUnauthorized());
        }
    }

    // ============================================================ POST /tasks/{id}/extend-deadline
    @Nested
    @DisplayName("POST /tasks/{id}/extend-deadline")
    class ExtendDeadline {

        private final String url = TASK + "/extend-deadline";

        @Test
        void happy_200() throws Exception {
            mvc.perform(json(BUSINESS, post(url), "{\"deadline\":\"" + DEADLINE + "\"}")).andExpect(status().isOk());
        }

        @ParameterizedTest(name = "không hợp lệ: {0}")
        @ValueSource(strings = {"{}", "{\"deadline\":null}", "{\"deadline\":\"\"}", "{\"deadline\":\"2027/03/01\"}",
                "{\"deadline\":[]}", "{"})
        void khong_hop_le_400(String body) throws Exception {
            mvc.perform(json(BUSINESS, post(url), body)).andExpect(status().isBadRequest());
            verify(collaboration, never()).extendOverdue(any(), any(), any());
        }

        @Test
        void task_khong_overdue_422_sai_role_403() throws Exception {
            when(collaboration.extendOverdue(any(), any(), any()))
                    .thenThrow(new DomainRuleViolationException("Task không OVERDUE"));
            mvc.perform(json(BUSINESS, post(url), "{\"deadline\":\"" + DEADLINE + "\"}"))
                    .andExpect(status().isUnprocessableEntity());
            mvc.perform(json(KOC, post(url), "{\"deadline\":\"" + DEADLINE + "\"}")).andExpect(status().isForbidden());
        }
    }

    // ============================================================ GET /tasks/{id}/revision-deadline
    @Nested
    @DisplayName("GET /tasks/{id}/revision-deadline?draftId=")
    class RevisionDeadline {

        private final String url = TASK + "/revision-deadline";

        @Test
        void happy_200_khong_co_revision_tra_null() throws Exception {
            mvc.perform(as(BUSINESS, get(url).param("draftId", ID.toString()))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.deadline").doesNotExist());
        }

        @Test
        void happy_200_co_revision() throws Exception {
            Instant d = Instant.parse(DEADLINE);
            when(collaboration.taskRevision(any(), any(), any())).thenReturn(Optional.of(
                    new Revision(ID, ID, ID, ID, ID, "T", d, d, d, d)));
            mvc.perform(as(BUSINESS, get(url).param("draftId", ID.toString()))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.deadline").value(DEADLINE));
        }

        @Test
        void thieu_hoac_sai_draftId_400() throws Exception {
            mvc.perform(as(BUSINESS, get(url))).andExpect(status().isBadRequest());
            mvc.perform(as(BUSINESS, get(url).param("draftId", "abc"))).andExpect(status().isBadRequest());
            mvc.perform(as(BUSINESS, get(url).param("draftId", ""))).andExpect(status().isBadRequest());
        }

        @Test
        void sai_role_403() throws Exception {
            mvc.perform(as(KOC, get(url).param("draftId", ID.toString()))).andExpect(status().isForbidden());
        }
    }

    // ============================================================ GET /tasks/late-submissions
    @Nested
    @DisplayName("GET /tasks/late-submissions")
    class LateSubmissions {

        private final String url = "/api/v1/tasks/late-submissions";

        @ParameterizedTest
        @ValueSource(strings = {ADMIN, MODERATOR})
        void happy_200(String role) throws Exception {
            mvc.perform(as(role, get(url))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.hasMore").value(false));
            verify(collaboration).lateSubmissions(any(), eq(21), eq(0L));
        }

        @Test
        void has_more_khi_tra_du_size_cong_1() throws Exception {
            Instant d = Instant.parse(DEADLINE);
            Revision r = new Revision(ID, ID, ID, ID, ID, "T", d, d, d, d);
            when(collaboration.lateSubmissions(any(), anyInt(), anyLong())).thenReturn(List.of(r, r));
            mvc.perform(as(ADMIN, get(url).param("page", "3").param("size", "1"))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items.length()").value(1))
                    .andExpect(jsonPath("$.hasMore").value(true));
            verify(collaboration).lateSubmissions(any(), eq(2), eq(3L));
        }

        @ParameterizedTest(name = "phân trang sai: page={0} size={1}")
        @CsvSource({"-1, 20", "0, 0", "0, 101", "0, -5", "abc, 20", "0, x"})
        void phan_trang_sai_400(String page, String size) throws Exception {
            mvc.perform(as(ADMIN, get(url).param("page", page).param("size", size))).andExpect(status().isBadRequest());
        }

        @ParameterizedTest
        @ValueSource(strings = {BUSINESS, KOC})
        void sai_role_403(String role) throws Exception {
            mvc.perform(as(role, get(url))).andExpect(status().isForbidden());
        }
    }

    // ============================================================ GET /tasks/mine
    @Nested
    @DisplayName("GET /tasks/mine")
    class MyTasks {

        @Test
        void happy_200() throws Exception {
            mvc.perform(as(KOC, get("/api/v1/tasks/mine"))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[0].campaignName").value("Chiến dịch Tết"));
        }

        @ParameterizedTest(name = "phân trang sai: page={0} size={1}")
        @CsvSource({"-1, 10", "0, 0", "0, 101", "x, 10"})
        void phan_trang_sai_400(String page, String size) throws Exception {
            mvc.perform(as(KOC, get("/api/v1/tasks/mine").param("page", page).param("size", size)))
                    .andExpect(status().isBadRequest());
        }

        @Test
        void sai_role_403_khong_token_401() throws Exception {
            mvc.perform(as(BUSINESS, get("/api/v1/tasks/mine"))).andExpect(status().isForbidden());
            mvc.perform(get("/api/v1/tasks/mine")).andExpect(status().isUnauthorized());
        }
    }

    // ============================================================ GET /tasks
    @Nested
    @DisplayName("GET /tasks — task OVERDUE")
    class OverdueTasks {

        @ParameterizedTest
        @ValueSource(strings = {BUSINESS, ADMIN, MODERATOR})
        void happy_200(String role) throws Exception {
            mvc.perform(as(role, get("/api/v1/tasks").param("status", "OVERDUE"))).andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].campaignId").value(ID.toString()));
        }

        @Test
        void sai_role_403_khong_token_401() throws Exception {
            mvc.perform(as(KOC, get("/api/v1/tasks"))).andExpect(status().isForbidden());
            mvc.perform(get("/api/v1/tasks")).andExpect(status().isUnauthorized());
        }
    }

    // ============================================================ POST/GET /workspaces/{id}/messages
    @Nested
    @DisplayName("POST/GET /workspaces/{id}/messages")
    class Messages {

        @ParameterizedTest
        @ValueSource(strings = {BUSINESS, KOC})
        void gui_happy_201(String role) throws Exception {
            mvc.perform(json(role, post(WS + "/messages"), "{\"message\":\"Xin chào\"}")).andExpect(status().isCreated())
                    .andExpect(jsonPath("$.message").value("Xin chào"));
        }

        @ParameterizedTest(name = "tin nhắn không hợp lệ: {0}")
        @ValueSource(strings = {"{}", "{\"message\":null}", "{\"message\":\"\"}", "{\"message\":\"   \"}",
                "{\"message\":[\"a\"]}", "{\"message\":{}}", "{\"message\":"})
        void gui_khong_hop_le_400(String body) throws Exception {
            mvc.perform(json(KOC, post(WS + "/messages"), body)).andExpect(status().isBadRequest());
            verify(collaboration, never()).sendMessage(any(), any(), any());
        }

        @Test
        void gui_khong_phai_thanh_vien_403_khong_token_401() throws Exception {
            when(collaboration.sendMessage(any(), any(), any())).thenThrow(new OperationNotPermittedException("no"));
            mvc.perform(json(KOC, post(WS + "/messages"), "{\"message\":\"hi\"}")).andExpect(status().isForbidden());
            mvc.perform(post(WS + "/messages").contentType("application/json").content("{\"message\":\"hi\"}"))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        void xem_happy_200() throws Exception {
            mvc.perform(as(KOC, get(WS + "/messages"))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[0].message").value("Xin chào"));
        }

        @ParameterizedTest(name = "phân trang sai: page={0} size={1}")
        @CsvSource({"-1, 50", "0, 0", "0, 101", "a, 50"})
        void xem_phan_trang_sai_400(String page, String size) throws Exception {
            mvc.perform(as(KOC, get(WS + "/messages").param("page", page).param("size", size)))
                    .andExpect(status().isBadRequest());
        }

        @Test
        void id_sai_400() throws Exception {
            mvc.perform(as(KOC, get("/api/v1/workspaces/x/messages"))).andExpect(status().isBadRequest());
            mvc.perform(json(KOC, post("/api/v1/workspaces/x/messages"), "{\"message\":\"hi\"}"))
                    .andExpect(status().isBadRequest());
        }
    }
}
