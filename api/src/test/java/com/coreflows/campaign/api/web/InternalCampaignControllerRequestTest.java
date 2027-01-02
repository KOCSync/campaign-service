package com.coreflows.campaign.api.web;

import com.coreflows.campaign.core.domain.exception.NotFoundException;
import com.coreflows.campaign.core.domain.model.CampaignStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** GET /api/v1/internal/campaigns/{id}/status — content-service (job nền) đọc trạng thái campaign. */
class InternalCampaignControllerRequestTest extends ApiRequestTestBase {

    private static final String URL = "/api/v1/internal/campaigns/" + ID + "/status";

    @ParameterizedTest(name = "status {0}")
    @EnumSource(CampaignStatus.class)
    void happy_tra_ten_enum(CampaignStatus value) throws Exception {
        when(campaignStatuses.statusOf(ID)).thenReturn(value);
        mvc.perform(get(URL).header("X-Internal-Secret", INTERNAL_SECRET))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(ID.toString()))
                .andExpect(jsonPath("$.status").value(value.name()));
    }

    @Test
    void campaign_khong_ton_tai_404() throws Exception {
        when(campaignStatuses.statusOf(ID)).thenThrow(new NotFoundException("Campaign", ID));
        mvc.perform(get(URL).header("X-Internal-Secret", INTERNAL_SECRET)).andExpect(status().isNotFound());
    }

    @ParameterizedTest(name = "secret sai: \"{0}\"")
    @ValueSource(strings = {"", " ", "wrong", "test-internal-secret ", "TEST-INTERNAL-SECRET"})
    void secret_sai_403(String secret) throws Exception {
        mvc.perform(get(URL).header("X-Internal-Secret", secret)).andExpect(status().isForbidden());
        verifyNoInteractions(campaignStatuses);
    }

    @Test
    void thieu_secret_403_jwt_khong_thay_duoc() throws Exception {
        mvc.perform(get(URL)).andExpect(status().isForbidden());
        mvc.perform(as(ADMIN, get(URL))).andExpect(status().isForbidden());
        verifyNoInteractions(campaignStatuses);
    }

    @Test
    void id_sai_dinh_dang_400() throws Exception {
        mvc.perform(get("/api/v1/internal/campaigns/not-a-uuid/status").header("X-Internal-Secret", INTERNAL_SECRET))
                .andExpect(status().isBadRequest());
    }
}
