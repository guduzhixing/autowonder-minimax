package com.aliyun.autowonder.executor.dto;

import com.aliyun.autowonder.executor.ExecutorProviderDescriptor;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * DTO exposing which CLI launch flags the platform transmits for a client kind.
 */
@Data
@AllArgsConstructor
@NoArgsConstructor
public class LaunchArgPolicyVO {
    private boolean model;
    private boolean reasoningEffort;
    private boolean contextWindow;
    private boolean tokenAware;

    public static LaunchArgPolicyVO from(ExecutorProviderDescriptor.LaunchArgPolicy policy) {
        if (policy == null) {
            return new LaunchArgPolicyVO(false, false, false, false);
        }
        return new LaunchArgPolicyVO(policy.model(), policy.reasoningEffort(),
                policy.contextWindow(), policy.tokenAware());
    }
}
