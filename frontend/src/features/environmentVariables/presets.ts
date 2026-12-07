import type { ParseKeys } from 'i18next';

export type EnvironmentVariablePresetKey =
  | 'qoder'
  | 'qodercn'
  | 'minimax_api_key'
  | 'anthropic_auth_token'
  | 'anthropic_api_key'
  | 'anthropic_base_url'
  | 'anthropic_model'
  | 'openai_api_key'
  | 'openai_base_url';

export interface EnvironmentVariablePreset {
  key: EnvironmentVariablePresetKey;
  name: string;
  tokenUrl?: string;
  secret: boolean;
  initialValue?: string;
  labelKey: ParseKeys<'environmentVariables'>;
  hintKey: ParseKeys<'environmentVariables'>;
  descriptionKey: ParseKeys<'environmentVariables'>;
}

export interface QoderPatPreset {
  key: 'qoder' | 'qodercn';
  name: 'QODER_PERSONAL_ACCESS_TOKEN' | 'QODERCN_PERSONAL_ACCESS_TOKEN';
  tokenUrl: string;
  labelKey: 'presetQoderPat' | 'presetQoderCnPat';
  hintKey: 'presetQoderPatHint' | 'presetQoderCnPatHint';
  descriptionKey: 'patDescription' | 'patDescriptionCn';
}

export const QODER_PAT_PRESETS: readonly QoderPatPreset[] = [
  {
    key: 'qoder',
    name: 'QODER_PERSONAL_ACCESS_TOKEN',
    tokenUrl: 'https://qoder.com/account/integrations',
    labelKey: 'presetQoderPat',
    hintKey: 'presetQoderPatHint',
    descriptionKey: 'patDescription',
  },
  {
    key: 'qodercn',
    name: 'QODERCN_PERSONAL_ACCESS_TOKEN',
    tokenUrl: 'https://qoder.cn/account/integrations',
    labelKey: 'presetQoderCnPat',
    hintKey: 'presetQoderCnPatHint',
    descriptionKey: 'patDescriptionCn',
  },
];

export const ENVIRONMENT_VARIABLE_PRESETS: readonly EnvironmentVariablePreset[] = [
  {
    key: 'qoder',
    name: 'QODER_PERSONAL_ACCESS_TOKEN',
    tokenUrl: 'https://qoder.com/account/integrations',
    secret: true,
    labelKey: 'presetQoderPat',
    hintKey: 'presetQoderPatHint',
    descriptionKey: 'patDescription',
  },
  {
    key: 'qodercn',
    name: 'QODERCN_PERSONAL_ACCESS_TOKEN',
    tokenUrl: 'https://qoder.cn/account/integrations',
    secret: true,
    labelKey: 'presetQoderCnPat',
    hintKey: 'presetQoderCnPatHint',
    descriptionKey: 'patDescriptionCn',
  },
  {
    key: 'minimax_api_key',
    name: 'MINIMAX_API_KEY',
    secret: true,
    labelKey: 'presetMinimaxApiKey',
    hintKey: 'presetMinimaxApiKeyHint',
    descriptionKey: 'minimaxApiKeyDescription',
  },
  {
    key: 'anthropic_auth_token',
    name: 'ANTHROPIC_AUTH_TOKEN',
    secret: true,
    labelKey: 'presetAnthropicAuthToken',
    hintKey: 'presetAnthropicAuthTokenHint',
    descriptionKey: 'anthropicAuthTokenDescription',
  },
  {
    key: 'anthropic_api_key',
    name: 'ANTHROPIC_API_KEY',
    secret: true,
    labelKey: 'presetAnthropicApiKey',
    hintKey: 'presetAnthropicApiKeyHint',
    descriptionKey: 'anthropicApiKeyDescription',
  },
  {
    key: 'anthropic_base_url',
    name: 'ANTHROPIC_BASE_URL',
    secret: false,
    initialValue: 'https://api.minimaxi.com/anthropic',
    labelKey: 'presetAnthropicBaseUrl',
    hintKey: 'presetAnthropicBaseUrlHint',
    descriptionKey: 'anthropicBaseUrlDescription',
  },
  {
    key: 'anthropic_model',
    name: 'ANTHROPIC_MODEL',
    secret: false,
    initialValue: 'MiniMax-M2.7',
    labelKey: 'presetAnthropicModel',
    hintKey: 'presetAnthropicModelHint',
    descriptionKey: 'anthropicModelDescription',
  },
  {
    key: 'openai_api_key',
    name: 'OPENAI_API_KEY',
    secret: true,
    labelKey: 'presetOpenaiApiKey',
    hintKey: 'presetOpenaiApiKeyHint',
    descriptionKey: 'openaiApiKeyDescription',
  },
  {
    key: 'openai_base_url',
    name: 'OPENAI_BASE_URL',
    secret: false,
    initialValue: 'https://api.minimaxi.com/v1',
    labelKey: 'presetOpenaiBaseUrl',
    hintKey: 'presetOpenaiBaseUrlHint',
    descriptionKey: 'openaiBaseUrlDescription',
  },
];
