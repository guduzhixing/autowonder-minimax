package com.aliyun.autowonder.aiusage.minimax;

import com.aliyun.autowonder.aiusage.minimax.MiniMaxPlanConfig.UsageSemantics;
import com.aliyun.autowonder.aiusage.minimax.dto.MiniMaxModelQuotaVO;
import com.aliyun.autowonder.aiusage.minimax.dto.MiniMaxPlanUsageVO;
import com.aliyun.autowonder.aiusage.minimax.dto.MiniMaxQuotaWindowVO;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

@Component
public class MiniMaxPlanResponseParser {

    private static final Logger log = LoggerFactory.getLogger(MiniMaxPlanResponseParser.class);

    public static final String STATE_OK = "OK";
    public static final String STATE_UNCONFIGURED = "UNCONFIGURED";
    public static final String STATE_DISABLED = "DISABLED";
    public static final String STATE_AUTH_FAILED = "AUTH_FAILED";
    public static final String STATE_UPSTREAM_ERROR = "UPSTREAM_ERROR";
    public static final String STATE_NETWORK_ERROR = "NETWORK_ERROR";

    public static final String ERROR_COOKIE_REQUIRED = "COOKIE_REQUIRED";
    public static final String ERROR_UNAUTHORIZED = "UNAUTHORIZED";
    public static final String ERROR_RATE_LIMITED = "RATE_LIMITED";
    public static final String ERROR_HTTP_ERROR = "HTTP_ERROR";
    public static final String ERROR_TIMEOUT = "TIMEOUT";
    public static final String ERROR_NETWORK = "NETWORK";
    public static final String ERROR_PARSE = "PARSE";
    public static final String ERROR_UPSTREAM_STATUS = "UPSTREAM_STATUS";
    public static final String ERROR_INVALID_CONFIG = "INVALID_CONFIG";

    public static final String STATUS_COUNTING = "COUNTING";
    public static final String STATUS_EXHAUSTED = "EXHAUSTED";
    public static final String STATUS_UNLIMITED = "UNLIMITED";
    public static final String STATUS_UNKNOWN = "UNKNOWN";

    private static final long EPOCH_MILLIS_THRESHOLD = 1_000_000_000_000L;
    private static final long MAX_INTERVAL_WINDOW_SECONDS = 18_000L;
    private static final long MAX_WEEKLY_WINDOW_SECONDS = 604_800L;

    private final ObjectMapper objectMapper;

    public MiniMaxPlanResponseParser() {
        this.objectMapper = new ObjectMapper();
    }

    public MiniMaxPlanUsageVO parse(
            int httpStatus,
            String responseBody,
            UsageSemantics usageSemantics,
            String preferredModel,
            long fetchedAtMs) {
        UsageSemantics semantics = usageSemantics == null ? UsageSemantics.REMAINING : usageSemantics;
        MiniMaxPlanUsageVO vo = new MiniMaxPlanUsageVO();
        vo.setHttpStatus(httpStatus);
        vo.setUsageSemantics(semantics.name());
        vo.setFetchedAt(fetchedAtMs);
        vo.setModels(new ArrayList<>());

        JsonNode root = tryParseObject(responseBody);
        BaseResp baseResp = extractBaseResp(root);
        vo.setUpstreamStatusCode(baseResp.statusCode);
        vo.setUpstreamStatusMessage(baseResp.statusMsg);

        if (httpStatus == 401 || httpStatus == 403) {
            vo.setState(STATE_AUTH_FAILED);
            vo.setErrorKind(ERROR_UNAUTHORIZED);
            return vo;
        }
        if (httpStatus == 429) {
            vo.setState(STATE_UPSTREAM_ERROR);
            vo.setErrorKind(ERROR_RATE_LIMITED);
            return vo;
        }
        if (httpStatus < 200 || httpStatus >= 300) {
            if (baseResp.statusCode != null && baseResp.statusCode == 1004) {
                vo.setState(STATE_AUTH_FAILED);
                vo.setErrorKind(ERROR_COOKIE_REQUIRED);
                return vo;
            }
            if (baseResp.statusCode != null && (baseResp.statusCode == 1008 || baseResp.statusCode == 2049)) {
                vo.setState(STATE_AUTH_FAILED);
                vo.setErrorKind(ERROR_UNAUTHORIZED);
                return vo;
            }
            vo.setState(STATE_UPSTREAM_ERROR);
            vo.setErrorKind(ERROR_HTTP_ERROR);
            return vo;
        }

        if (root == null) {
            vo.setState(STATE_UPSTREAM_ERROR);
            vo.setErrorKind(ERROR_PARSE);
            return vo;
        }

        if (baseResp.statusCode != null && baseResp.statusCode != 0) {
            if (baseResp.statusCode == 1004) {
                vo.setState(STATE_AUTH_FAILED);
                vo.setErrorKind(ERROR_COOKIE_REQUIRED);
            } else if (baseResp.statusCode == 1008 || baseResp.statusCode == 2049) {
                vo.setState(STATE_AUTH_FAILED);
                vo.setErrorKind(ERROR_UNAUTHORIZED);
            } else {
                vo.setState(STATE_UPSTREAM_ERROR);
                vo.setErrorKind(ERROR_UPSTREAM_STATUS);
            }
            return vo;
        }

        List<MiniMaxModelQuotaVO> models = parseModels(root.get("model_remains"), semantics, fetchedAtMs);
        vo.setState(STATE_OK);
        vo.setErrorKind(null);
        vo.setModels(models);
        vo.setSummary(selectSummary(models, preferredModel));
        return vo;
    }

    public static MiniMaxModelQuotaVO selectSummary(List<MiniMaxModelQuotaVO> models, String preferredModel) {
        if (models == null || models.isEmpty()) {
            return null;
        }
        if (preferredModel != null && !preferredModel.trim().isEmpty()) {
            String target = preferredModel.trim();
            for (MiniMaxModelQuotaVO model : models) {
                if (model != null && model.getModelName() != null && target.equalsIgnoreCase(model.getModelName())) {
                    return model.copy();
                }
            }
        }
        MiniMaxModelQuotaVO best = models.get(0);
        long bestTotal = intervalTotalOrNegOne(best);
        for (int i = 1; i < models.size(); i++) {
            MiniMaxModelQuotaVO candidate = models.get(i);
            long candidateTotal = intervalTotalOrNegOne(candidate);
            if (candidateTotal > bestTotal) {
                best = candidate;
                bestTotal = candidateTotal;
            }
        }
        return best == null ? null : best.copy();
    }

    private static long intervalTotalOrNegOne(MiniMaxModelQuotaVO model) {
        if (model == null || model.getInterval() == null || model.getInterval().getTotal() == null) {
            return -1L;
        }
        return model.getInterval().getTotal();
    }

    private List<MiniMaxModelQuotaVO> parseModels(JsonNode modelRemainsNode, UsageSemantics semantics, long fetchedAtMs) {
        List<MiniMaxModelQuotaVO> models = new ArrayList<>();
        if (modelRemainsNode == null || !modelRemainsNode.isArray()) {
            return models;
        }
        for (JsonNode entry : modelRemainsNode) {
            if (entry == null || !entry.isObject()) {
                continue;
            }
            MiniMaxModelQuotaVO modelVO = new MiniMaxModelQuotaVO();
            String modelName = readString(entry, "model_name");
            if (modelName == null) {
                modelName = readString(entry, "modelName");
            }
            if (modelName == null) {
                modelName = readString(entry, "model");
            }
            modelVO.setModelName(modelName == null ? "unknown" : modelName);
            modelVO.setInterval(parseIntervalWindow(entry, semantics, fetchedAtMs));
            modelVO.setWeekly(parseWeeklyWindow(entry, semantics, fetchedAtMs));
            models.add(modelVO);
        }
        return models;
    }

    private MiniMaxQuotaWindowVO parseIntervalWindow(JsonNode entry, UsageSemantics semantics, long fetchedAtMs) {
        Long total = readLong(entry, "current_interval_total_count");
        Long explicitRemaining = readLong(entry, "current_interval_remaining_count");
        Long explicitConsumed = firstNonNull(
                readLong(entry, "current_interval_used_count"),
                readLong(entry, "current_interval_consumed_count"));
        Long ambiguousUsage = readLong(entry, "current_interval_usage_count");
        Integer statusCode = readInt(entry, "current_interval_status");
        Double remainingPercentField = readDouble(entry, "current_interval_remaining_percent");

        Long rawStart = readLong(entry, "start_time");
        Long rawEnd = readLong(entry, "end_time");
        Long startTime = normalizeEpochMs(rawStart);
        Long endTime = normalizeEpochMs(rawEnd);
        boolean epochInSeconds = isEpochSeconds(rawStart) || isEpochSeconds(rawEnd);
        Long remainsMs = normalizeRemainsMs(
                readLong(entry, "remains_time"), endTime, fetchedAtMs, MAX_INTERVAL_WINDOW_SECONDS, epochInSeconds);
        Long resetAt = resolveResetAt(endTime, remainsMs, fetchedAtMs);

        MiniMaxQuotaWindowVO window = buildWindowCounts(
                total, explicitRemaining, explicitConsumed, ambiguousUsage, semantics);
        window.setStartTime(startTime);
        window.setEndTime(endTime);
        window.setRemainsMs(remainsMs);
        window.setResetAt(resetAt);

        if (total == null || total <= 0) {
            if (remainingPercentField != null) {
                applyPercentOnlyWindow(window, remainingPercentField, statusCode);
            } else {
                window.setLimited(false);
                window.setStatus(STATUS_UNLIMITED);
            }
        } else {
            window.setLimited(true);
            if (statusCode != null && statusCode == 2) {
                window.setStatus(STATUS_EXHAUSTED);
            } else if (window.getRemaining() != null && window.getRemaining() <= 0) {
                window.setStatus(STATUS_EXHAUSTED);
            } else {
                window.setStatus(STATUS_COUNTING);
            }
        }
        return window;
    }

    private MiniMaxQuotaWindowVO parseWeeklyWindow(JsonNode entry, UsageSemantics semantics, long fetchedAtMs) {
        Long total = readLong(entry, "current_weekly_total_count");
        Long explicitRemaining = readLong(entry, "current_weekly_remaining_count");
        Long explicitConsumed = firstNonNull(
                readLong(entry, "current_weekly_used_count"),
                readLong(entry, "current_weekly_consumed_count"));
        Long ambiguousUsage = readLong(entry, "current_weekly_usage_count");
        Double remainingPercentField = readDouble(entry, "current_weekly_remaining_percent");

        Long rawStart = readLong(entry, "weekly_start_time");
        Long rawEnd = readLong(entry, "weekly_end_time");
        Long startTime = normalizeEpochMs(rawStart);
        Long endTime = normalizeEpochMs(rawEnd);
        boolean epochInSeconds = isEpochSeconds(rawStart) || isEpochSeconds(rawEnd);
        Long remainsMs = normalizeRemainsMs(
                readLong(entry, "weekly_remains_time"), endTime, fetchedAtMs, MAX_WEEKLY_WINDOW_SECONDS, epochInSeconds);
        Long resetAt = resolveResetAt(endTime, remainsMs, fetchedAtMs);
        Integer weeklyStatusCode = readInt(entry, "current_weekly_status");

        MiniMaxQuotaWindowVO window = buildWindowCounts(
                total, explicitRemaining, explicitConsumed, ambiguousUsage, semantics);
        window.setStartTime(startTime);
        window.setEndTime(endTime);
        window.setRemainsMs(remainsMs);
        window.setResetAt(resetAt);

        if (total == null || total <= 0) {
            if (remainingPercentField != null) {
                applyPercentOnlyWindow(window, remainingPercentField, weeklyStatusCode);
            } else {
                window.setLimited(false);
                window.setStatus(STATUS_UNLIMITED);
            }
            return window;
        }

        if (weeklyStatusCode != null) {
            switch (weeklyStatusCode) {
                case 1 -> {
                    window.setLimited(true);
                    window.setStatus(STATUS_COUNTING);
                }
                case 2 -> {
                    window.setLimited(true);
                    window.setStatus(STATUS_EXHAUSTED);
                }
                case 3 -> {
                    // A counted window is never UNLIMITED; status 3 only means unlimited when no counts exist.
                    window.setLimited(true);
                    window.setStatus(STATUS_COUNTING);
                }
                default -> {
                    window.setLimited(true);
                    window.setStatus(STATUS_UNKNOWN);
                }
            }
        } else {
            window.setLimited(true);
            if (window.getRemaining() != null && window.getRemaining() <= 0) {
                window.setStatus(STATUS_EXHAUSTED);
            } else {
                window.setStatus(STATUS_COUNTING);
            }
        }
        return window;
    }

    /**
     * M Plan Scale subscriptions report percentage-only quotas: every count field is 0/absent while
     * {@code *_remaining_percent} carries the real signal. Such a window is limited and countable, never
     * UNLIMITED, so the UI can render a progress bar.
     */
    private static void applyPercentOnlyWindow(
            MiniMaxQuotaWindowVO window, Double rawRemainingPercent, Integer statusCode) {
        double remainingPercent = clampPercent(rawRemainingPercent);
        window.setTotal(null);
        window.setUsed(null);
        window.setRemaining(null);
        window.setRemainingPercent(round1(remainingPercent));
        window.setUsedPercent(round1(clampPercent(100.0 - remainingPercent)));
        window.setLimited(true);
        if (statusCode != null && statusCode == 2) {
            window.setStatus(STATUS_EXHAUSTED);
        } else if (remainingPercent <= 0) {
            window.setStatus(STATUS_EXHAUSTED);
        } else {
            // status 1 (counting) and status 3 (active with percentages) both render as a live progress bar.
            window.setStatus(STATUS_COUNTING);
        }
    }

    private static double clampPercent(Double value) {
        double raw = value == null ? 0.0 : value;
        return Math.max(0.0, Math.min(100.0, raw));
    }

    private MiniMaxQuotaWindowVO buildWindowCounts(
            Long total,
            Long explicitRemaining,
            Long explicitConsumed,
            Long ambiguousUsage,
            UsageSemantics semantics) {
        MiniMaxQuotaWindowVO window = new MiniMaxQuotaWindowVO();
        window.setTotal(total);

        Long used = null;
        Long remaining = null;

        if (explicitRemaining != null) {
            remaining = explicitRemaining;
            if (total != null && total > 0) {
                used = total - remaining;
            } else if (explicitConsumed != null) {
                used = explicitConsumed;
            }
        } else if (explicitConsumed != null) {
            used = explicitConsumed;
            if (total != null && total > 0) {
                remaining = total - used;
            }
        } else if (ambiguousUsage != null) {
            if (semantics == UsageSemantics.CONSUMED) {
                used = ambiguousUsage;
                if (total != null && total > 0) {
                    remaining = total - used;
                }
            } else {
                remaining = ambiguousUsage;
                if (total != null && total > 0) {
                    used = total - remaining;
                }
            }
        }

        if (total != null && total > 0) {
            if (used != null) {
                used = clamp(used, 0L, total);
            }
            if (remaining != null) {
                remaining = clamp(remaining, 0L, total);
            }
            window.setUsed(used);
            window.setRemaining(remaining);
            window.setUsedPercent(used != null ? round1(used * 100.0 / total) : null);
            window.setRemainingPercent(remaining != null ? round1(remaining * 100.0 / total) : null);
        } else {
            window.setUsed(used != null ? Math.max(0L, used) : null);
            window.setRemaining(remaining != null ? Math.max(0L, remaining) : null);
            window.setUsedPercent(null);
            window.setRemainingPercent(null);
        }
        return window;
    }

    static boolean isEpochSeconds(Long raw) {
        return raw != null && raw > 0 && raw < EPOCH_MILLIS_THRESHOLD;
    }

    static Long normalizeEpochMs(Long raw) {
        if (raw == null || raw <= 0) {
            return null;
        }
        return raw < EPOCH_MILLIS_THRESHOLD ? raw * 1000L : raw;
    }

    static Long normalizeRemainsMs(
            Long raw,
            Long endTimeMs,
            long fetchedAtMs,
            long maxWindowSeconds,
            boolean epochInSeconds) {
        if (raw == null) {
            if (endTimeMs != null && endTimeMs > fetchedAtMs) {
                return endTimeMs - fetchedAtMs;
            }
            return null;
        }
        if (raw <= 0) {
            return 0L;
        }
        if (epochInSeconds && raw <= maxWindowSeconds) {
            return raw * 1000L;
        }
        if (endTimeMs != null && endTimeMs > fetchedAtMs) {
            long expectedMs = endTimeMs - fetchedAtMs;
            long toleranceMs = Math.max(60_000L, expectedMs / 10);
            long diffAsMs = Math.abs(raw - expectedMs);
            long diffAsSec = Math.abs(raw * 1000L - expectedMs);
            if (diffAsSec <= toleranceMs && diffAsSec < diffAsMs) {
                return raw * 1000L;
            }
            if (diffAsMs <= toleranceMs && diffAsMs <= diffAsSec) {
                return raw;
            }
        }
        return raw <= maxWindowSeconds ? raw * 1000L : raw;
    }

    private static Long resolveResetAt(Long endTimeMs, Long remainsMs, long fetchedAtMs) {
        if (endTimeMs != null && endTimeMs > 0) {
            return endTimeMs;
        }
        if (remainsMs != null) {
            return fetchedAtMs + Math.max(0L, remainsMs);
        }
        return null;
    }

    static double round1(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    private static long clamp(long value, long min, long max) {
        return Math.max(min, Math.min(max, value));
    }

    private JsonNode tryParseObject(String body) {
        if (body == null || body.trim().isEmpty()) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(body);
            return node != null && node.isObject() ? node : null;
        } catch (Exception e) {
            log.debug("MiniMax Plan response body is not valid JSON object");
            return null;
        }
    }

    private BaseResp extractBaseResp(JsonNode root) {
        if (root == null) {
            return new BaseResp(null, null);
        }
        JsonNode baseResp = root.get("base_resp");
        if (baseResp == null || !baseResp.isObject()) {
            return new BaseResp(null, null);
        }
        return new BaseResp(readInt(baseResp, "status_code"), readString(baseResp, "status_msg"));
    }

    private static String readString(JsonNode node, String field) {
        if (node == null || !node.has(field)) {
            return null;
        }
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        String text = value.asText(null);
        if (text == null) {
            return null;
        }
        String trimmed = text.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static Integer readInt(JsonNode node, String field) {
        Long value = readLong(node, field);
        if (value == null) {
            return null;
        }
        if (value > Integer.MAX_VALUE || value < Integer.MIN_VALUE) {
            return null;
        }
        return value.intValue();
    }

    private static Double readDouble(JsonNode node, String field) {
        if (node == null || !node.has(field)) {
            return null;
        }
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (value.isNumber()) {
            double number = value.doubleValue();
            return Double.isFinite(number) ? number : null;
        }
        if (value.isTextual()) {
            String text = value.asText().trim();
            if (text.isEmpty()) {
                return null;
            }
            try {
                double parsed = Double.parseDouble(text);
                return Double.isFinite(parsed) ? parsed : null;
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    private static Long readLong(JsonNode node, String field) {
        if (node == null || !node.has(field)) {
            return null;
        }
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (value.isIntegralNumber()) {
            return value.longValue();
        }
        if (value.isFloatingPointNumber()) {
            return Math.round(value.doubleValue());
        }
        if (value.isTextual()) {
            String text = value.asText().trim();
            if (text.isEmpty()) {
                return null;
            }
            try {
                return Long.parseLong(text);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    @SafeVarargs
    private static <T> T firstNonNull(T... values) {
        for (T v : values) {
            if (v != null) {
                return v;
            }
        }
        return null;
    }

    private record BaseResp(Integer statusCode, String statusMsg) {
    }
}
