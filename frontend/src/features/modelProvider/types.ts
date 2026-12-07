export type ModelProviderId = 'minimax_cn' | 'minimax_global' | 'anthropic' | 'openai' | 'custom' | (string & {});

export type WireProtocol = 'anthropic' | 'openai';

export interface ModelOption {
  value: string;
  label: string;
}

export interface ModelProviderPresetVO {
  id: ModelProviderId;
  label: string;
  wireProtocols: WireProtocol[];
  defaultWireProtocol: WireProtocol;
  anthropicBaseUrl: string | null;
  openaiBaseUrl: string | null;
  defaultModel: string | null;
  models: ModelOption[];
  credentialEnvVars: Partial<Record<WireProtocol, string>>;
  requiresBaseUrl: boolean;
  supportsPlanUsage: boolean;
}
