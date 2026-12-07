package com.aliyun.autowonder.aiusage.minimax;

import com.aliyun.autowonder.aiusage.minimax.MiniMaxPlanConfig.UsageSemantics;
import com.aliyun.autowonder.aiusage.minimax.dto.MiniMaxModelQuotaVO;
import com.aliyun.autowonder.aiusage.minimax.dto.MiniMaxPlanUsageVO;
import com.aliyun.autowonder.aiusage.minimax.dto.MiniMaxQuotaWindowVO;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class MiniMaxPlanResponseParserTest {

    private static final long FETCHED_AT = 1765076400000L;
    private final MiniMaxPlanResponseParser parser = new MiniMaxPlanResponseParser();

    private String loadFixture(String name) throws IOException {
        try (InputStream is = getClass().getClassLoader().getResourceAsStream("minimax/" + name)) {
            assertNotNull(is, "Fixture missing: " + name);
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void parsesScaleNormalFixtureWithRemainingSemantics() throws IOException {
        String body = loadFixture("scale-normal.json");

        MiniMaxPlanUsageVO vo = parser.parse(200, body, UsageSemantics.REMAINING, "MiniMax-M2.7", FETCHED_AT);

        assertEquals("OK", vo.getState());
        assertNull(vo.getErrorKind());
        assertEquals(0, vo.getUpstreamStatusCode());
        assertEquals("success", vo.getUpstreamStatusMessage());
        assertEquals(200, vo.getHttpStatus());
        assertEquals("REMAINING", vo.getUsageSemantics());
        assertEquals(1, vo.getModels().size());
        assertNotNull(vo.getSummary());
        assertEquals("MiniMax-M2.7", vo.getSummary().getModelName());

        MiniMaxQuotaWindowVO interval = vo.getSummary().getInterval();
        assertEquals(4500L, interval.getTotal());
        assertEquals(900L, interval.getUsed());
        assertEquals(3600L, interval.getRemaining());
        assertEquals(20.0, interval.getUsedPercent());
        assertEquals(80.0, interval.getRemainingPercent());
        assertEquals(1765065600000L, interval.getStartTime());
        assertEquals(1765083600000L, interval.getEndTime());
        assertEquals(7200000L, interval.getRemainsMs());
        assertEquals(1765083600000L, interval.getResetAt());
        assertTrue(interval.isLimited());
        assertEquals("COUNTING", interval.getStatus());

        MiniMaxQuotaWindowVO weekly = vo.getSummary().getWeekly();
        assertEquals(45000L, weekly.getTotal());
        assertEquals(5000L, weekly.getUsed());
        assertEquals(40000L, weekly.getRemaining());
        assertEquals(11.1, weekly.getUsedPercent());
        assertEquals(88.9, weekly.getRemainingPercent());
        assertEquals(1764547200000L, weekly.getStartTime());
        assertEquals(1765152000000L, weekly.getEndTime());
        assertEquals(259200000L, weekly.getRemainsMs());
        assertEquals(1765152000000L, weekly.getResetAt());
        assertTrue(weekly.isLimited());
        assertEquals("COUNTING", weekly.getStatus());
    }

    @Test
    void parsesScaleNormalFixtureWithConsumedSemantics() throws IOException {
        String body = loadFixture("scale-normal.json");

        MiniMaxPlanUsageVO vo = parser.parse(200, body, UsageSemantics.CONSUMED, null, FETCHED_AT);

        assertEquals("OK", vo.getState());
        assertEquals("CONSUMED", vo.getUsageSemantics());
        MiniMaxQuotaWindowVO interval = vo.getSummary().getInterval();
        assertEquals(3600L, interval.getUsed());
        assertEquals(900L, interval.getRemaining());
        assertEquals(80.0, interval.getUsedPercent());
        assertEquals(20.0, interval.getRemainingPercent());

        MiniMaxQuotaWindowVO weekly = vo.getSummary().getWeekly();
        assertEquals(40000L, weekly.getUsed());
        assertEquals(5000L, weekly.getRemaining());
        assertEquals(88.9, weekly.getUsedPercent());
        assertEquals(11.1, weekly.getRemainingPercent());
    }

    @Test
    void prefersExplicitRemainingAndNormalizesSecondsTimestamps() throws IOException {
        String body = loadFixture("scale-remaining-fields.json");

        // Even with CONSUMED semantics, explicit *_remaining_count takes precedence
        MiniMaxPlanUsageVO vo = parser.parse(200, body, UsageSemantics.CONSUMED, null, FETCHED_AT);

        MiniMaxQuotaWindowVO interval = vo.getSummary().getInterval();
        assertEquals(3000L, interval.getRemaining());
        assertEquals(1500L, interval.getUsed());
        assertEquals(33.3, interval.getUsedPercent());
        assertEquals(66.7, interval.getRemainingPercent());
        assertEquals(1765065600000L, interval.getStartTime());
        assertEquals(1765083600000L, interval.getEndTime());
        assertEquals(7200000L, interval.getRemainsMs());

        MiniMaxQuotaWindowVO weekly = vo.getSummary().getWeekly();
        assertEquals(35000L, weekly.getRemaining());
        assertEquals(10000L, weekly.getUsed());
        assertEquals(259200000L, weekly.getRemainsMs());
    }

    @Test
    void prefersExplicitConsumedAndUsedFieldsOverSemantics() throws IOException {
        String body = loadFixture("scale-consumed-fields.json");

        // Even with REMAINING semantics, explicit *_consumed_count / *_used_count takes precedence
        MiniMaxPlanUsageVO vo = parser.parse(200, body, UsageSemantics.REMAINING, null, FETCHED_AT);

        MiniMaxQuotaWindowVO interval = vo.getSummary().getInterval();
        assertEquals(1125L, interval.getUsed());
        assertEquals(3375L, interval.getRemaining());
        assertEquals(25.0, interval.getUsedPercent());
        assertEquals(75.0, interval.getRemainingPercent());

        MiniMaxQuotaWindowVO weekly = vo.getSummary().getWeekly();
        assertEquals(9000L, weekly.getUsed());
        assertEquals(36000L, weekly.getRemaining());
        assertEquals(20.0, weekly.getUsedPercent());
        assertEquals(80.0, weekly.getRemainingPercent());
    }

    @Test
    void handlesMultiModelWeeklyStatesAndSummarySelection() throws IOException {
        String body = loadFixture("scale-multi-model.json");

        // Case-insensitive match against preferred model
        MiniMaxPlanUsageVO preferredMatch = parser.parse(200, body, UsageSemantics.REMAINING, "minimax-m2.5", FETCHED_AT);
        assertEquals("MiniMax-M2.5", preferredMatch.getSummary().getModelName());

        // Fallback to max interval.total (first tie winner -> MiniMax-M2.7)
        MiniMaxPlanUsageVO maxFallback = parser.parse(200, body, UsageSemantics.REMAINING, "non-existent", FETCHED_AT);
        assertEquals("MiniMax-M2.7", maxFallback.getSummary().getModelName());
        assertEquals(3, maxFallback.getModels().size());

        // Model 0: weekly total=0 & status=3 -> UNLIMITED, limited=false
        MiniMaxModelQuotaVO m25 = maxFallback.getModels().get(0);
        assertFalse(m25.getWeekly().isLimited());
        assertEquals("UNLIMITED", m25.getWeekly().getStatus());
        assertNull(m25.getWeekly().getUsedPercent());

        // Model 2: interval remaining=0 -> EXHAUSTED, weekly status=2 -> EXHAUSTED
        MiniMaxModelQuotaVO m27hs = maxFallback.getModels().get(2);
        assertEquals("EXHAUSTED", m27hs.getInterval().getStatus());
        assertEquals("EXHAUSTED", m27hs.getWeekly().getStatus());
    }

    @Test
    void parsesLivePercentOnlyScaleResponseAsCountingNotUnlimited() throws IOException {
        String body = loadFixture("scale-live-percent-only.json");

        MiniMaxPlanUsageVO vo = parser.parse(200, body, UsageSemantics.REMAINING, null, FETCHED_AT);

        assertEquals("OK", vo.getState());
        assertNull(vo.getErrorKind());
        assertEquals(0, vo.getUpstreamStatusCode());
        assertEquals("success", vo.getUpstreamStatusMessage());
        assertEquals(1, vo.getModels().size());
        assertNotNull(vo.getSummary());
        assertEquals("general", vo.getSummary().getModelName());

        MiniMaxQuotaWindowVO interval = vo.getSummary().getInterval();
        assertNull(interval.getTotal());
        assertNull(interval.getUsed());
        assertNull(interval.getRemaining());
        assertEquals(100.0, interval.getRemainingPercent());
        assertEquals(0.0, interval.getUsedPercent());
        assertTrue(interval.isLimited());
        // status 3 + a remaining percentage is an active subscription, never UNLIMITED.
        assertEquals("COUNTING", interval.getStatus());
        assertEquals(1796590800000L, interval.getStartTime());
        assertEquals(1796608800000L, interval.getEndTime());
        assertEquals(690153L, interval.getRemainsMs());
        assertEquals(1796608800000L, interval.getResetAt());

        MiniMaxQuotaWindowVO weekly = vo.getSummary().getWeekly();
        assertNull(weekly.getTotal());
        assertNull(weekly.getUsed());
        assertNull(weekly.getRemaining());
        assertEquals(99.0, weekly.getRemainingPercent());
        assertEquals(1.0, weekly.getUsedPercent());
        assertTrue(weekly.isLimited());
        assertEquals("COUNTING", weekly.getStatus());
        assertEquals(1796595690953L, weekly.getStartTime());
        assertEquals(1797200490953L, weekly.getEndTime());
        assertEquals(592381106L, weekly.getRemainsMs());
        assertEquals(1797200490953L, weekly.getResetAt());
    }

    @Test
    void percentOnlyWindowsHonourExhaustedStatusCodesAndClamping() {
        String payload = """
                {
                  "base_resp": {"status_code": 0, "status_msg": "success"},
                  "model_remains": [
                    {
                      "model_name": "general",
                      "current_interval_total_count": 0,
                      "current_interval_usage_count": 0,
                      "current_interval_status": 2,
                      "current_interval_remaining_percent": 0,
                      "current_weekly_total_count": 0,
                      "current_weekly_usage_count": 0,
                      "current_weekly_status": 1,
                      "current_weekly_remaining_percent": 0
                    },
                    {
                      "model_name": "over",
                      "current_interval_total_count": 0,
                      "current_interval_remaining_percent": 140,
                      "current_weekly_total_count": 0,
                      "current_weekly_remaining_percent": -20
                    }
                  ]
                }
                """;

        MiniMaxPlanUsageVO vo = parser.parse(200, payload, UsageSemantics.REMAINING, "general", FETCHED_AT);

        MiniMaxQuotaWindowVO interval = vo.getSummary().getInterval();
        assertEquals("EXHAUSTED", interval.getStatus());
        assertEquals(0.0, interval.getRemainingPercent());
        assertEquals(100.0, interval.getUsedPercent());
        assertTrue(interval.isLimited());
        assertEquals("EXHAUSTED", vo.getSummary().getWeekly().getStatus());

        MiniMaxModelQuotaVO over = vo.getModels().get(1);
        assertEquals(100.0, over.getInterval().getRemainingPercent());
        assertEquals(0.0, over.getInterval().getUsedPercent());
        assertEquals("COUNTING", over.getInterval().getStatus());
        assertEquals(0.0, over.getWeekly().getRemainingPercent());
        assertEquals(100.0, over.getWeekly().getUsedPercent());
        assertEquals("EXHAUSTED", over.getWeekly().getStatus());
    }

    @Test
    void percentAbsentAndZeroTotalStaysUnlimited() {
        String payload = """
                {
                  "base_resp": {"status_code": 0, "status_msg": "success"},
                  "model_remains": [
                    {
                      "model_name": "general",
                      "current_interval_total_count": 0,
                      "current_weekly_total_count": 0,
                      "current_weekly_status": 3
                    }
                  ]
                }
                """;

        MiniMaxPlanUsageVO vo = parser.parse(200, payload, UsageSemantics.REMAINING, null, FETCHED_AT);

        assertEquals("UNLIMITED", vo.getSummary().getInterval().getStatus());
        assertFalse(vo.getSummary().getInterval().isLimited());
        assertNull(vo.getSummary().getInterval().getRemainingPercent());
        assertEquals("UNLIMITED", vo.getSummary().getWeekly().getStatus());
        assertFalse(vo.getSummary().getWeekly().isLimited());
        assertNull(vo.getSummary().getWeekly().getRemainingPercent());
    }

    @Test
    void mapsErrorStatusCodesAndHttpErrors() throws IOException {
        MiniMaxPlanUsageVO cookie = parser.parse(
                200, loadFixture("error-cookie-required-1004.json"), UsageSemantics.REMAINING, null, FETCHED_AT);
        assertEquals("AUTH_FAILED", cookie.getState());
        assertEquals("COOKIE_REQUIRED", cookie.getErrorKind());
        assertEquals(1004, cookie.getUpstreamStatusCode());
        assertEquals("cookie is missing", cookie.getUpstreamStatusMessage());

        MiniMaxPlanUsageVO unauth1008 = parser.parse(
                200, loadFixture("error-unauthorized-1008.json"), UsageSemantics.REMAINING, null, FETCHED_AT);
        assertEquals("AUTH_FAILED", unauth1008.getState());
        assertEquals("UNAUTHORIZED", unauth1008.getErrorKind());
        assertEquals(1008, unauth1008.getUpstreamStatusCode());

        MiniMaxPlanUsageVO unauth2049 = parser.parse(
                200, "{\"base_resp\":{\"status_code\":2049,\"status_msg\":\"invalid api key\"}}",
                UsageSemantics.REMAINING, null, FETCHED_AT);
        assertEquals("AUTH_FAILED", unauth2049.getState());
        assertEquals("UNAUTHORIZED", unauth2049.getErrorKind());

        MiniMaxPlanUsageVO http401 = parser.parse(401, "{}", UsageSemantics.REMAINING, null, FETCHED_AT);
        assertEquals("AUTH_FAILED", http401.getState());
        assertEquals("UNAUTHORIZED", http401.getErrorKind());
        assertEquals(401, http401.getHttpStatus());

        MiniMaxPlanUsageVO http403 = parser.parse(403, "Forbidden", UsageSemantics.REMAINING, null, FETCHED_AT);
        assertEquals("AUTH_FAILED", http403.getState());
        assertEquals("UNAUTHORIZED", http403.getErrorKind());

        MiniMaxPlanUsageVO http429 = parser.parse(429, "Too Many Requests", UsageSemantics.REMAINING, null, FETCHED_AT);
        assertEquals("UPSTREAM_ERROR", http429.getState());
        assertEquals("RATE_LIMITED", http429.getErrorKind());

        MiniMaxPlanUsageVO http502 = parser.parse(502, "Bad Gateway", UsageSemantics.REMAINING, null, FETCHED_AT);
        assertEquals("UPSTREAM_ERROR", http502.getState());
        assertEquals("HTTP_ERROR", http502.getErrorKind());

        MiniMaxPlanUsageVO otherStatus = parser.parse(
                200, "{\"base_resp\":{\"status_code\":5001,\"status_msg\":\"upstream busy\"}}",
                UsageSemantics.REMAINING, null, FETCHED_AT);
        assertEquals("UPSTREAM_ERROR", otherStatus.getState());
        assertEquals("UPSTREAM_STATUS", otherStatus.getErrorKind());
        assertEquals(5001, otherStatus.getUpstreamStatusCode());
        assertEquals("upstream busy", otherStatus.getUpstreamStatusMessage());

        MiniMaxPlanUsageVO badJson = parser.parse(200, "<html>502</html>", UsageSemantics.REMAINING, null, FETCHED_AT);
        assertEquals("UPSTREAM_ERROR", badJson.getState());
        assertEquals("PARSE", badJson.getErrorKind());
    }

    @Test
    void handlesEmptyModelRemainsAndResetAtFallbackAndClamping() {
        MiniMaxPlanUsageVO empty = parser.parse(
                200, "{\"base_resp\":{\"status_code\":0,\"status_msg\":\"success\"}}",
                UsageSemantics.REMAINING, null, FETCHED_AT);
        assertEquals("OK", empty.getState());
        assertTrue(empty.getModels().isEmpty());
        assertNull(empty.getSummary());

        String overflowPayload = """
                {
                  "base_resp": {"status_code": 0, "status_msg": "ok"},
                  "model_remains": [
                    {
                      "model_name": "MiniMax-M2.7",
                      "remains_time": 3600,
                      "current_interval_total_count": 100,
                      "current_interval_usage_count": 250,
                      "current_weekly_total_count": 1000,
                      "current_weekly_usage_count": 500,
                      "current_weekly_status": 99
                    }
                  ]
                }
                """;
        MiniMaxPlanUsageVO clamped = parser.parse(200, overflowPayload, UsageSemantics.REMAINING, null, FETCHED_AT);
        MiniMaxQuotaWindowVO interval = clamped.getSummary().getInterval();
        assertEquals(100L, interval.getRemaining());
        assertEquals(0L, interval.getUsed());
        assertEquals(3600000L, interval.getRemainsMs());
        assertEquals(FETCHED_AT + 3600000L, interval.getResetAt());
        assertEquals("UNKNOWN", clamped.getSummary().getWeekly().getStatus());
    }
}
