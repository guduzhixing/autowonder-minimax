package com.aliyun.autowonder.aiusage.minimax;

import com.aliyun.autowonder.access.RequireWorkspaceAccess;
import com.aliyun.autowonder.access.WorkspaceAccessAspect;
import com.aliyun.autowonder.access.WorkspaceAccessDeniedException;
import com.aliyun.autowonder.access.WorkspaceAccessLevel;
import com.aliyun.autowonder.aiusage.minimax.dto.MiniMaxModelQuotaVO;
import com.aliyun.autowonder.aiusage.minimax.dto.MiniMaxPlanInfoVO;
import com.aliyun.autowonder.aiusage.minimax.dto.MiniMaxPlanTestRequest;
import com.aliyun.autowonder.aiusage.minimax.dto.MiniMaxPlanUsageVO;
import com.aliyun.autowonder.aiusage.minimax.dto.MiniMaxQuotaWindowVO;
import com.aliyun.autowonder.common.error.BizException;
import com.aliyun.autowonder.common.error.ErrorCode;
import com.aliyun.autowonder.context.AutoWonderContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.lang.reflect.Method;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class MiniMaxPlanUsageControllerTest {

    private static final long WORKSPACE_ID = 77L;

    private MiniMaxPlanUsageService usageService;
    private MiniMaxPlanUsageController controller;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        AutoWonderContext.destroy();
        AutoWonderContext ctx = AutoWonderContext.get();
        ctx.setUserId(100L);
        ctx.setCurrentWorkspaceId(WORKSPACE_ID);
        ctx.setWorkspaceAccessLevel(WorkspaceAccessLevel.ADMIN);

        usageService = mock(MiniMaxPlanUsageService.class);
        controller = new MiniMaxPlanUsageController(usageService);
        mockMvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    @AfterEach
    void tearDown() {
        AutoWonderContext.destroy();
    }

    @Test
    void verifiesWorkspaceAccessAnnotationsMatchContract() throws NoSuchMethodException {
        RequireWorkspaceAccess classAnn = MiniMaxPlanUsageController.class.getAnnotation(RequireWorkspaceAccess.class);
        assertNotNull(classAnn);
        assertEquals(WorkspaceAccessLevel.READ_ONLY, classAnn.value());
        assertEquals("access.action.view_ai_usage", classAnn.actionKey());

        Method testMethod = MiniMaxPlanUsageController.class.getMethod("testConnection", MiniMaxPlanTestRequest.class);
        RequireWorkspaceAccess testAnn = testMethod.getAnnotation(RequireWorkspaceAccess.class);
        assertNotNull(testAnn);
        assertEquals(WorkspaceAccessLevel.ADMIN, testAnn.value());
        assertEquals("access.action.manage_system_settings", testAnn.actionKey());
    }

    @Test
    void enforcesWorkspaceAccessLevelThroughAspect() {
        AspectJProxyFactory factory = new AspectJProxyFactory(controller);
        factory.addAspect(new WorkspaceAccessAspect());
        MiniMaxPlanUsageController proxied = factory.getProxy();

        when(usageService.getUsage(WORKSPACE_ID, false)).thenReturn(sampleUsageVo());
        when(usageService.testConnection(eq(WORKSPACE_ID), any())).thenReturn(sampleUsageVo());

        // READ_ONLY user can call GET but is denied on POST /test
        AutoWonderContext.get().setWorkspaceAccessLevel(WorkspaceAccessLevel.READ_ONLY);
        assertTrue(proxied.getUsage(false).isSuccess());
        assertThrows(WorkspaceAccessDeniedException.class, () -> proxied.testConnection(new MiniMaxPlanTestRequest()));

        // ADMIN user can call POST /test
        AutoWonderContext.get().setWorkspaceAccessLevel(WorkspaceAccessLevel.ADMIN);
        assertTrue(proxied.testConnection(new MiniMaxPlanTestRequest()).isSuccess());
    }

    @Test
    void getEndpointSerializesExactJsonSchemaAndPassesRefreshParam() throws Exception {
        when(usageService.getUsage(WORKSPACE_ID, true)).thenReturn(sampleUsageVo());

        MvcResult result = mockMvc.perform(get("/api/ai-usage/minimax-plan").param("refresh", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.state").value("OK"))
                .andExpect(jsonPath("$.data.source").value("LIVE"))
                .andExpect(jsonPath("$.data.upstreamStatusCode").value(0))
                .andExpect(jsonPath("$.data.upstreamStatusMessage").value("success"))
                .andExpect(jsonPath("$.data.httpStatus").value(200))
                .andExpect(jsonPath("$.data.region").value("cn"))
                .andExpect(jsonPath("$.data.endpointHost").value("api.minimaxi.com"))
                .andExpect(jsonPath("$.data.keyConfigured").value(true))
                .andExpect(jsonPath("$.data.keySource").value("PLAN_SETTING"))
                .andExpect(jsonPath("$.data.keyMasked").value("sk-c****abcd"))
                .andExpect(jsonPath("$.data.usageSemantics").value("REMAINING"))
                .andExpect(jsonPath("$.data.plan.tierName").value("M Plan Scale"))
                .andExpect(jsonPath("$.data.plan.billingCycle").value("MONTHLY"))
                .andExpect(jsonPath("$.data.plan.expiresAt").value("2027-03-04"))
                .andExpect(jsonPath("$.data.plan.daysUntilExpiry").value(87))
                .andExpect(jsonPath("$.data.cacheTtlSeconds").value(60))
                .andExpect(jsonPath("$.data.stale").value(false))
                .andExpect(jsonPath("$.data.throttled").value(false))
                .andExpect(jsonPath("$.data.summary.modelName").value("MiniMax-M2.7"))
                .andExpect(jsonPath("$.data.summary.interval.total").value(4500))
                .andExpect(jsonPath("$.data.summary.interval.usedPercent").value(20.0))
                .andExpect(jsonPath("$.data.summary.interval.remainingPercent").value(80.0))
                .andExpect(jsonPath("$.data.summary.weekly.total").value(45000))
                .andExpect(jsonPath("$.data.summary.weekly.usedPercent").value(11.1))
                .andExpect(jsonPath("$.data.summary.weekly.remainingPercent").value(88.9))
                .andExpect(jsonPath("$.data.models[0].modelName").value("MiniMax-M2.7"))
                .andReturn();

        String json = result.getResponse().getContentAsString();
        assertFalse(json.contains("sk-cp-raw-secret"));
        verify(usageService).getUsage(WORKSPACE_ID, true);
    }

    @Test
    void postTestEndpointAcceptsRequestPayloadAndEmptyBody() throws Exception {
        when(usageService.testConnection(eq(WORKSPACE_ID), any())).thenReturn(sampleUsageVo());

        mockMvc.perform(post("/api/ai-usage/minimax-plan/test")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"region\":\"cn\",\"apiKey\":\"sk-cp-raw-secret-abcd\",\"usageSemantics\":\"remaining\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.keyMasked").value("sk-c****abcd"));

        mockMvc.perform(post("/api/ai-usage/minimax-plan/test"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        verify(usageService, times(2)).testConnection(eq(WORKSPACE_ID), any());
    }

    @Test
    void rejectsMissingWorkspaceId() {
        AutoWonderContext.get().setCurrentWorkspaceId(null);

        BizException ex = assertThrows(BizException.class, () -> controller.getUsage(false));
        assertEquals(ErrorCode.WORKSPACE_NOT_MEMBER.getCode(), ex.getCode());
    }

    private MiniMaxPlanUsageVO sampleUsageVo() {
        MiniMaxPlanInfoVO plan = new MiniMaxPlanInfoVO();
        plan.setTierName("M Plan Scale");
        plan.setBillingCycle("MONTHLY");
        plan.setExpiresAt("2027-03-04");
        plan.setDaysUntilExpiry(87);

        MiniMaxQuotaWindowVO interval = new MiniMaxQuotaWindowVO();
        interval.setTotal(4500L);
        interval.setUsed(900L);
        interval.setRemaining(3600L);
        interval.setUsedPercent(20.0);
        interval.setRemainingPercent(80.0);
        interval.setStartTime(1765065600000L);
        interval.setEndTime(1765083600000L);
        interval.setRemainsMs(7200000L);
        interval.setResetAt(1765083600000L);
        interval.setLimited(true);
        interval.setStatus("COUNTING");

        MiniMaxQuotaWindowVO weekly = new MiniMaxQuotaWindowVO();
        weekly.setTotal(45000L);
        weekly.setUsed(5000L);
        weekly.setRemaining(40000L);
        weekly.setUsedPercent(11.1);
        weekly.setRemainingPercent(88.9);
        weekly.setStartTime(1764547200000L);
        weekly.setEndTime(1765152000000L);
        weekly.setRemainsMs(259200000L);
        weekly.setResetAt(1765152000000L);
        weekly.setLimited(true);
        weekly.setStatus("COUNTING");

        MiniMaxModelQuotaVO model = new MiniMaxModelQuotaVO();
        model.setModelName("MiniMax-M2.7");
        model.setInterval(interval);
        model.setWeekly(weekly);

        MiniMaxPlanUsageVO vo = new MiniMaxPlanUsageVO();
        vo.setState("OK");
        vo.setSource("LIVE");
        vo.setUpstreamStatusCode(0);
        vo.setUpstreamStatusMessage("success");
        vo.setHttpStatus(200);
        vo.setRegion("cn");
        vo.setEndpointHost("api.minimaxi.com");
        vo.setKeyConfigured(true);
        vo.setKeySource("PLAN_SETTING");
        vo.setKeyMasked("sk-c****abcd");
        vo.setUsageSemantics("REMAINING");
        vo.setPlan(plan);
        vo.setFetchedAt(1765070000000L);
        vo.setCacheTtlSeconds(60);
        vo.setNextRefreshAllowedAt(1765070010000L);
        vo.setStale(false);
        vo.setThrottled(false);
        vo.setSummary(model);
        vo.setModels(List.of(model));
        return vo;
    }
}
