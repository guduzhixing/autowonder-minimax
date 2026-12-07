package com.aliyun.autowonder.aiusage.minimax;

import com.aliyun.autowonder.aiusage.minimax.dto.MiniMaxModelQuotaVO;
import com.aliyun.autowonder.aiusage.minimax.dto.MiniMaxPlanInfoVO;
import com.aliyun.autowonder.aiusage.minimax.dto.MiniMaxPlanUsageVO;
import com.aliyun.autowonder.aiusage.minimax.dto.MiniMaxQuotaWindowVO;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

@Component
public class MiniMaxPlanMockFixture {

    private static final long FIVE_HOURS_MS = 5L * 60 * 60 * 1000;
    private static final long SEVEN_DAYS_MS = 7L * 24 * 60 * 60 * 1000;
    private static final long DEFAULT_INTERVAL_REMAINS_MS = 2L * 60 * 60 * 1000;
    private static final long DEFAULT_WEEKLY_REMAINS_MS = 3L * 24 * 60 * 60 * 1000;
    private static final int DEFAULT_MOCK_EXPIRY_DAYS = 25;

    public MiniMaxPlanUsageVO build(MiniMaxPlanConfig config, long nowMs, long minRefreshIntervalMs) {
        MiniMaxPlanUsageVO vo = new MiniMaxPlanUsageVO();
        vo.setState(MiniMaxPlanResponseParser.STATE_OK);
        vo.setSource("MOCK");
        vo.setErrorKind(null);
        vo.setUpstreamStatusCode(0);
        vo.setUpstreamStatusMessage("mock");
        vo.setHttpStatus(200);
        vo.setRegion(config.getRegion());
        vo.setEndpointHost(config.getEndpointHost());
        vo.setKeyConfigured(false);
        vo.setKeySource(MiniMaxPlanConfigResolver.KEY_SOURCE_NONE);
        vo.setKeyMasked(null);
        vo.setUsageSemantics(config.getUsageSemantics().name());
        vo.setPlan(buildPlanInfo(config.getPlanInfo(), nowMs));
        vo.setFetchedAt(nowMs);
        vo.setCacheTtlSeconds(config.getCacheTtlSeconds());
        vo.setNextRefreshAllowedAt(nowMs + Math.max(0L, minRefreshIntervalMs));
        vo.setStale(false);
        vo.setThrottled(false);

        List<MiniMaxModelQuotaVO> models = new ArrayList<>();
        // M Plan Scale (月度会员) reports a single percentage-only "general" bucket: every count field is 0.
        models.add(buildPercentModel("general", 100.0, 99.0, nowMs));

        vo.setModels(models);
        vo.setSummary(MiniMaxPlanResponseParser.selectSummary(models, config.getDefaultModel()));
        return vo;
    }

    private MiniMaxPlanInfoVO buildPlanInfo(MiniMaxPlanInfoVO configured, long nowMs) {
        MiniMaxPlanInfoVO info = configured == null ? new MiniMaxPlanInfoVO() : configured.copy();
        if (info.getTierName() == null || info.getTierName().isBlank()) {
            info.setTierName("M Plan Scale");
        }
        if (info.getBillingCycle() == null || info.getBillingCycle().isBlank()) {
            info.setBillingCycle(MiniMaxPlanConfigResolver.BILLING_CYCLE_MONTHLY);
        }
        if (info.getExpiresAt() == null || info.getExpiresAt().isBlank()) {
            LocalDate expiry = Instant.ofEpochMilli(nowMs)
                    .atZone(ZoneId.systemDefault())
                    .toLocalDate()
                    .plusDays(DEFAULT_MOCK_EXPIRY_DAYS);
            info.setExpiresAt(expiry.toString());
            info.setDaysUntilExpiry(DEFAULT_MOCK_EXPIRY_DAYS);
        }
        return info;
    }

    private MiniMaxModelQuotaVO buildPercentModel(
            String modelName,
            double intervalRemainingPercent,
            double weeklyRemainingPercent,
            long nowMs) {
        MiniMaxModelQuotaVO model = new MiniMaxModelQuotaVO();
        model.setModelName(modelName);

        long intervalEnd = nowMs + DEFAULT_INTERVAL_REMAINS_MS;
        long intervalStart = intervalEnd - FIVE_HOURS_MS;
        model.setInterval(buildPercentWindow(
                intervalRemainingPercent, intervalStart, intervalEnd, DEFAULT_INTERVAL_REMAINS_MS));

        long weeklyEnd = nowMs + DEFAULT_WEEKLY_REMAINS_MS;
        long weeklyStart = weeklyEnd - SEVEN_DAYS_MS;
        model.setWeekly(buildPercentWindow(
                weeklyRemainingPercent, weeklyStart, weeklyEnd, DEFAULT_WEEKLY_REMAINS_MS));
        return model;
    }

    private MiniMaxQuotaWindowVO buildPercentWindow(
            double remainingPercent,
            long startTime,
            long endTime,
            long remainsMs) {
        MiniMaxQuotaWindowVO window = new MiniMaxQuotaWindowVO();
        window.setTotal(null);
        window.setUsed(null);
        window.setRemaining(null);
        window.setRemainingPercent(MiniMaxPlanResponseParser.round1(remainingPercent));
        window.setUsedPercent(MiniMaxPlanResponseParser.round1(100.0 - remainingPercent));
        window.setStartTime(startTime);
        window.setEndTime(endTime);
        window.setRemainsMs(remainsMs);
        window.setResetAt(endTime);
        window.setLimited(true);
        window.setStatus(remainingPercent <= 0
                ? MiniMaxPlanResponseParser.STATUS_EXHAUSTED
                : MiniMaxPlanResponseParser.STATUS_COUNTING);
        return window;
    }
}
