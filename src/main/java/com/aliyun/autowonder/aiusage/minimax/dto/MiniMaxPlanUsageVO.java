package com.aliyun.autowonder.aiusage.minimax.dto;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Data
public class MiniMaxPlanUsageVO {

    private String state;
    private String source;
    private String errorKind;
    private Integer upstreamStatusCode;
    private String upstreamStatusMessage;
    private Integer httpStatus;
    private String region;
    private String endpointHost;
    private boolean keyConfigured;
    private String keySource;
    private String keyMasked;
    private String usageSemantics;
    private MiniMaxPlanInfoVO plan;
    private Long fetchedAt;
    private int cacheTtlSeconds;
    private Long nextRefreshAllowedAt;
    private boolean stale;
    private boolean throttled;
    private MiniMaxModelQuotaVO summary;
    private List<MiniMaxModelQuotaVO> models = new ArrayList<>();

    public MiniMaxPlanUsageVO copy() {
        MiniMaxPlanUsageVO clone = new MiniMaxPlanUsageVO();
        clone.setState(state);
        clone.setSource(source);
        clone.setErrorKind(errorKind);
        clone.setUpstreamStatusCode(upstreamStatusCode);
        clone.setUpstreamStatusMessage(upstreamStatusMessage);
        clone.setHttpStatus(httpStatus);
        clone.setRegion(region);
        clone.setEndpointHost(endpointHost);
        clone.setKeyConfigured(keyConfigured);
        clone.setKeySource(keySource);
        clone.setKeyMasked(keyMasked);
        clone.setUsageSemantics(usageSemantics);
        clone.setPlan(plan == null ? null : plan.copy());
        clone.setFetchedAt(fetchedAt);
        clone.setCacheTtlSeconds(cacheTtlSeconds);
        clone.setNextRefreshAllowedAt(nextRefreshAllowedAt);
        clone.setStale(stale);
        clone.setThrottled(throttled);
        clone.setSummary(summary == null ? null : summary.copy());
        List<MiniMaxModelQuotaVO> copiedModels = new ArrayList<>();
        if (models != null) {
            for (MiniMaxModelQuotaVO model : models) {
                if (model != null) {
                    copiedModels.add(model.copy());
                }
            }
        }
        clone.setModels(copiedModels);
        return clone;
    }
}
