package com.aliyun.autowonder.aiusage.minimax;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "autowonder.minimax.plan")
public class MiniMaxPlanProperties {

    private boolean mockEnabled = false;
    private String apiKey = "";
    private int connectTimeoutMs = 3000;
    private int readTimeoutMs = 5000;
    private int minRefreshIntervalSeconds = 10;
    private int errorCacheSeconds = 15;
    private int staleMaxAgeSeconds = 600;
    private boolean allowInsecureHttp = false;
    private String cnRemainsUrl = "https://api.minimaxi.com/v1/api/openplatform/coding_plan/remains";
    private String globalRemainsUrl = "https://api.minimax.io/v1/api/openplatform/coding_plan/remains";
}
