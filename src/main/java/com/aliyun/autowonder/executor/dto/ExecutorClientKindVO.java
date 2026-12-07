package com.aliyun.autowonder.executor.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Registered executor client kind metadata including its effective creatable flag and model/provider capabilities.
 */
@Data
@AllArgsConstructor
@NoArgsConstructor
public class ExecutorClientKindVO {
    private String clientKind;
    private String provider;
    private String label;
    private String labelKey;
    private String descriptionKey;
    private boolean creatable;
    private String modelSource;
    private boolean supportsModelProvider;
    private String defaultWireProtocol;
    private String defaultModelProvider;
    private LaunchArgPolicyVO launchArgPolicy;
}
