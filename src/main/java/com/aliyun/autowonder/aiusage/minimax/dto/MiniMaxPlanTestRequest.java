package com.aliyun.autowonder.aiusage.minimax.dto;

import lombok.Data;

@Data
public class MiniMaxPlanTestRequest {

    private String region;
    private String remainsUrl;
    private String apiKey;
    private String usageSemantics;

    @Override
    public String toString() {
        return "MiniMaxPlanTestRequest{"
                + "region='" + region + '\''
                + ", remainsUrl='" + remainsUrl + '\''
                + ", apiKey=" + (apiKey == null || apiKey.isBlank() ? "<empty>" : "<redacted>")
                + ", usageSemantics='" + usageSemantics + '\''
                + '}';
    }
}
