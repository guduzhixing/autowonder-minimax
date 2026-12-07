import { i18n } from '@/shared/i18n';
import type { ModelOption, ModelProviderPresetVO, WireProtocol } from './types';

export const MODEL_ID_REGEX = /^[A-Za-z0-9][A-Za-z0-9._:/@+-]{0,127}$/;
export const HTTP_URL_MAX_LENGTH = 512;

export const MINIMAX_MODEL_IDS = [
  'MiniMax-M4',
  'MiniMax-M3.1-Flash',
  'MiniMax-M2.7',
  'MiniMax-M2.7-highspeed',
  'MiniMax-M2.5',
  'MiniMax-M2.5-highspeed',
  'MiniMax-M2.1',
] as const;

export const MINIMAX_DEFAULT_MODEL = 'MiniMax-M4';

const MINIMAX_MODELS: ModelOption[] = MINIMAX_MODEL_IDS.map((id) => ({ value: id, label: id }));

const ANTHROPIC_MODELS: ModelOption[] = [
  'claude-sonnet-4-5',
  'claude-opus-4-1',
  'claude-haiku-4-5',
].map((id) => ({ value: id, label: id }));

const OPENAI_MODELS: ModelOption[] = [
  'gpt-5-codex',
  'gpt-5',
  'gpt-5-mini',
].map((id) => ({ value: id, label: id }));

export const MODEL_PROVIDER_PRESETS: readonly ModelProviderPresetVO[] = [
  {
    id: 'minimax_cn',
    label: i18n.t('modelProvider:provider.minimax_cn'),
    wireProtocols: ['anthropic', 'openai'],
    defaultWireProtocol: 'anthropic',
    anthropicBaseUrl: 'https://api.minimaxi.com/anthropic',
    openaiBaseUrl: 'https://api.minimaxi.com/v1',
    defaultModel: MINIMAX_DEFAULT_MODEL,
    models: MINIMAX_MODELS,
    credentialEnvVars: { anthropic: 'ANTHROPIC_AUTH_TOKEN', openai: 'OPENAI_API_KEY' },
    requiresBaseUrl: false,
    supportsPlanUsage: true,
  },
  {
    id: 'minimax_global',
    label: i18n.t('modelProvider:provider.minimax_global'),
    wireProtocols: ['anthropic', 'openai'],
    defaultWireProtocol: 'anthropic',
    anthropicBaseUrl: 'https://api.minimax.io/anthropic',
    openaiBaseUrl: 'https://api.minimax.io/v1',
    defaultModel: MINIMAX_DEFAULT_MODEL,
    models: MINIMAX_MODELS,
    credentialEnvVars: { anthropic: 'ANTHROPIC_AUTH_TOKEN', openai: 'OPENAI_API_KEY' },
    requiresBaseUrl: false,
    supportsPlanUsage: true,
  },
  {
    id: 'anthropic',
    label: i18n.t('modelProvider:provider.anthropic'),
    wireProtocols: ['anthropic'],
    defaultWireProtocol: 'anthropic',
    anthropicBaseUrl: 'https://api.anthropic.com',
    openaiBaseUrl: null,
    defaultModel: 'claude-sonnet-4-5',
    models: ANTHROPIC_MODELS,
    credentialEnvVars: { anthropic: 'ANTHROPIC_API_KEY' },
    requiresBaseUrl: false,
    supportsPlanUsage: false,
  },
  {
    id: 'openai',
    label: i18n.t('modelProvider:provider.openai'),
    wireProtocols: ['openai'],
    defaultWireProtocol: 'openai',
    anthropicBaseUrl: null,
    openaiBaseUrl: 'https://api.openai.com/v1',
    defaultModel: 'gpt-5-codex',
    models: OPENAI_MODELS,
    credentialEnvVars: { openai: 'OPENAI_API_KEY' },
    requiresBaseUrl: false,
    supportsPlanUsage: false,
  },
  {
    id: 'custom',
    label: i18n.t('modelProvider:provider.custom'),
    wireProtocols: ['anthropic', 'openai'],
    defaultWireProtocol: 'anthropic',
    anthropicBaseUrl: null,
    openaiBaseUrl: null,
    defaultModel: null,
    models: [],
    credentialEnvVars: { anthropic: 'ANTHROPIC_AUTH_TOKEN', openai: 'OPENAI_API_KEY' },
    requiresBaseUrl: true,
    supportsPlanUsage: false,
  },
];

const KNOWN_PROVIDER_KEYS = new Set(['minimax_cn', 'minimax_global', 'anthropic', 'openai', 'custom']);

export function isValidModelId(value?: string | null): boolean {
  if (!value) return false;
  return MODEL_ID_REGEX.test(value.trim());
}

export function isValidHttpUrl(value?: string | null): boolean {
  if (!value) return false;
  const trimmed = value.trim();
  if (trimmed.length === 0 || trimmed.length > HTTP_URL_MAX_LENGTH) return false;
  return /^https?:\/\/.+$/i.test(trimmed);
}

export function findModelProviderPreset(
  id?: string | null,
  providers: readonly ModelProviderPresetVO[] = MODEL_PROVIDER_PRESETS,
): ModelProviderPresetVO | undefined {
  if (!id) return undefined;
  return providers.find((item) => item.id === id);
}

export function defaultBaseUrlForProtocol(
  preset?: ModelProviderPresetVO | null,
  protocol?: WireProtocol | string | null,
): string | null {
  if (!preset) return null;
  const effective = protocol ?? preset.defaultWireProtocol;
  return effective === 'openai' ? preset.openaiBaseUrl : preset.anthropicBaseUrl;
}

export function resolveSuggestedModels(
  preset?: ModelProviderPresetVO | null,
  customModelsCsv?: string | null,
): ModelOption[] {
  const seen = new Set<string>();
  const result: ModelOption[] = [];
  for (const option of preset?.models ?? []) {
    if (!seen.has(option.value)) {
      seen.add(option.value);
      result.push(option);
    }
  }
  if (customModelsCsv) {
    for (const raw of customModelsCsv.split(',')) {
      const id = raw.trim();
      if (id && isValidModelId(id) && !seen.has(id)) {
        seen.add(id);
        result.push({ value: id, label: id });
      }
    }
  }
  return result;
}

export function getLocalizedProviderLabel(id?: string | null, fallback?: string | null): string {
  if (id && KNOWN_PROVIDER_KEYS.has(id)) {
    return i18n.t(`modelProvider:provider.${id as 'minimax_cn' | 'minimax_global' | 'anthropic' | 'openai' | 'custom'}`);
  }
  return fallback || id || '';
}

export function isMiniMaxProvider(id?: string | null): boolean {
  return id === 'minimax_cn' || id === 'minimax_global';
}
