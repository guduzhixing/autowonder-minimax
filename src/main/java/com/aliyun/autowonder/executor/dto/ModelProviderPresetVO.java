package com.aliyun.autowonder.executor.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Map;

/**
 * Wire representation of a supported model provider preset.
 */
@Data
@AllArgsConstructor
@NoArgsConstructor
public class ModelProviderPresetVO {
    private String id;
    private String label;
    private List<String> wireProtocols;
    private String defaultWireProtocol;
    private String anthropicBaseUrl;
    private String openaiBaseUrl;
    private String defaultModel;
    private List<SelectOptionVO> models;
    private Map<String, String> credentialEnvVars;
    private boolean requiresBaseUrl;
    private boolean supportsPlanUsage;
}
