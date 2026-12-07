import { i18n } from '@/shared/i18n';
import {
  MINIMAX_DEFAULT_MODEL as PROVIDER_MINIMAX_DEFAULT_MODEL,
  MINIMAX_MODEL_IDS as PROVIDER_MINIMAX_MODEL_IDS,
} from '@/features/modelProvider/presets';
import type { WireProtocol } from '@/features/modelProvider/types';
import type {
  ExecutorClientKindVO,
  ExecutorLaunchOptionsVO,
  ExecutorModelCatalogProvider,
  LaunchArgPolicyVO,
} from './api';

export type ExecutorSelectOption = { value: string; label: string };

export type ExecutorModelOptions = {
  contextWindows: ExecutorSelectOption[];
  reasoningEfforts: ExecutorSelectOption[];
  defaultContextWindow: string;
  defaultReasoningEffort: string;
};

export type ExecutorLaunchOptions = {
  model: string;
  reasoningEffort: string;
  contextWindow: string;
};

export type ExecutorModelSource = 'CATALOG' | 'STATIC' | 'FREEFORM';

export interface ExecutorProviderDescriptor {
  clientKind: string;
  /** Catalog provider for CATALOG families; undefined for FREEFORM/STATIC families. */
  provider?: ExecutorModelCatalogProvider;
  modelSource: ExecutorModelSource;
  /** Suggested models for FREEFORM/STATIC families. */
  staticModels?: ExecutorSelectOption[];
  defaultModel?: string;
  defaultContextWindow: string;
  allowReasoningNone: boolean;
  launchArgPolicy: LaunchArgPolicyVO;
  supportsModelProvider: boolean;
  defaultWireProtocol?: WireProtocol | null;
  defaultModelProvider?: string | null;
  persistsModel: boolean;
  creatable: boolean;
}

function contextWindowLabel(value: string): string {
  const tokens = Number(value);
  return tokens >= 1_000_000 ? `${tokens / 1_000_000}M` : `${tokens / 1_000}K`;
}

export const CONTEXT_WINDOWS: ExecutorSelectOption[] = ['1000000', '400000', '260000']
  .map((value) => ({ value, label: contextWindowLabel(value) }));

export function reasoningEffortOptions(allowNone: boolean): ExecutorSelectOption[] {
  const options: ExecutorSelectOption[] = [
    { value: 'max', label: i18n.t('executor:reasonMax') },
    { value: 'xhigh', label: i18n.t('executor:reasonExtraHigh') },
    { value: 'high', label: i18n.t('executor:reasonHigh') },
    { value: 'medium', label: i18n.t('executor:reasonMedium') },
    { value: 'low', label: i18n.t('executor:reasonLow') },
  ];
  if (allowNone) options.push({ value: 'none', label: i18n.t('executor:reasonNone') });
  return options;
}

export const MINIMAX_MODEL_IDS: readonly string[] = [...PROVIDER_MINIMAX_MODEL_IDS];

export const MINIMAX_STATIC_MODELS: ExecutorSelectOption[] = MINIMAX_MODEL_IDS.map((id) => ({ value: id, label: id }));

export const MINIMAX_DEFAULT_MODEL = PROVIDER_MINIMAX_DEFAULT_MODEL;

export function isMinimaxStaticModel(model?: string | null): boolean {
  return !!model && MINIMAX_MODEL_IDS.includes(model);
}

const QODER_DESCRIPTOR_DEFAULTS = {
  modelSource: 'CATALOG' as const,
  defaultContextWindow: '260000',
  allowReasoningNone: true,
  launchArgPolicy: { model: true, reasoningEffort: true, contextWindow: true, tokenAware: true },
  supportsModelProvider: false,
  defaultWireProtocol: null,
  defaultModelProvider: null,
  persistsModel: true,
  creatable: true,
};

export const EXECUTOR_PROVIDER_REGISTRY: ExecutorProviderDescriptor[] = [
  {
    clientKind: 'CLAUDE_CODE',
    modelSource: 'FREEFORM',
    staticModels: MINIMAX_STATIC_MODELS,
    defaultModel: MINIMAX_DEFAULT_MODEL,
    defaultContextWindow: '1000000',
    allowReasoningNone: false,
    launchArgPolicy: { model: false, reasoningEffort: false, contextWindow: false, tokenAware: false },
    supportsModelProvider: true,
    defaultWireProtocol: 'anthropic',
    defaultModelProvider: 'minimax_cn',
    persistsModel: true,
    creatable: true,
  },
  { clientKind: 'QODER_CN_CLI', provider: 'qodercn', ...QODER_DESCRIPTOR_DEFAULTS },
  { clientKind: 'QODER_CLI', provider: 'qoder', ...QODER_DESCRIPTOR_DEFAULTS },
  {
    clientKind: 'CODEX_CLI',
    modelSource: 'FREEFORM',
    staticModels: MINIMAX_STATIC_MODELS,
    defaultModel: MINIMAX_DEFAULT_MODEL,
    defaultContextWindow: '1000000',
    allowReasoningNone: false,
    launchArgPolicy: { model: true, reasoningEffort: true, contextWindow: false, tokenAware: true },
    supportsModelProvider: true,
    defaultWireProtocol: 'openai',
    defaultModelProvider: 'minimax_cn',
    persistsModel: true,
    creatable: true,
  },
  {
    clientKind: 'OPENCODE',
    modelSource: 'FREEFORM',
    staticModels: MINIMAX_STATIC_MODELS,
    defaultModel: MINIMAX_DEFAULT_MODEL,
    defaultContextWindow: '1000000',
    allowReasoningNone: false,
    launchArgPolicy: { model: false, reasoningEffort: false, contextWindow: false, tokenAware: false },
    supportsModelProvider: true,
    defaultWireProtocol: 'openai',
    defaultModelProvider: 'minimax_cn',
    persistsModel: true,
    creatable: true,
  },
  {
    clientKind: 'GEMINI_CLI',
    modelSource: 'FREEFORM',
    staticModels: [],
    defaultContextWindow: '1000000',
    allowReasoningNone: true,
    launchArgPolicy: { model: false, reasoningEffort: false, contextWindow: false, tokenAware: false },
    supportsModelProvider: true,
    defaultWireProtocol: 'openai',
    defaultModelProvider: 'custom',
    persistsModel: true,
    creatable: false,
  },
  {
    clientKind: 'CURSOR_CLI',
    modelSource: 'FREEFORM',
    staticModels: [],
    defaultContextWindow: '260000',
    allowReasoningNone: true,
    launchArgPolicy: { model: false, reasoningEffort: false, contextWindow: false, tokenAware: false },
    supportsModelProvider: false,
    defaultWireProtocol: null,
    defaultModelProvider: null,
    persistsModel: false,
    creatable: false,
  },
];

export const CREATABLE_CLIENT_KIND_ORDER: string[] = EXECUTOR_PROVIDER_REGISTRY
  .filter((d) => d.creatable)
  .map((d) => d.clientKind);

export function descriptorForClientKind(kind?: string | null): ExecutorProviderDescriptor | undefined {
  return kind ? EXECUTOR_PROVIDER_REGISTRY.find((d) => d.clientKind === kind) : undefined;
}

export function isStaticModelClientKind(kind?: string | null): boolean {
  const source = descriptorForClientKind(kind)?.modelSource;
  return source === 'STATIC' || source === 'FREEFORM';
}

export function isCatalogModelClientKind(kind?: string | null): boolean {
  return descriptorForClientKind(kind)?.modelSource === 'CATALOG';
}

export function staticModelOptionsForClientKind(kind?: string | null): ExecutorSelectOption[] {
  return descriptorForClientKind(kind)?.staticModels ?? [];
}

export function chooseStaticModel(options: ExecutorSelectOption[], defaultModel: string, saved?: string): string {
  if (saved && options.some((option) => option.value === saved)) return saved;
  return options.find((option) => option.value === defaultModel)?.value ?? options[0]?.value ?? '';
}

export function optionsForModel(kind: string | null | undefined, model: string): ExecutorModelOptions {
  const descriptor = descriptorForClientKind(kind);
  if (descriptor && descriptor.modelSource !== 'CATALOG') {
    return {
      contextWindows: CONTEXT_WINDOWS,
      reasoningEfforts: reasoningEffortOptions(descriptor.allowReasoningNone),
      defaultContextWindow: descriptor.defaultContextWindow,
      defaultReasoningEffort: 'medium',
    };
  }
  return {
    contextWindows: CONTEXT_WINDOWS,
    reasoningEfforts: reasoningEffortOptions(true),
    defaultContextWindow: descriptor?.defaultContextWindow ?? '260000',
    defaultReasoningEffort: model === 'ultimate' ? 'high' : 'medium',
  };
}

export function resolveLaunchOptionsForKind(
  kind: string | null | undefined,
  model: string,
  current: Partial<ExecutorLaunchOptions>,
): ExecutorLaunchOptions {
  const options = optionsForModel(kind, model);
  return {
    model,
    reasoningEffort: options.reasoningEfforts.some(({ value }) => value === current.reasoningEffort)
      ? current.reasoningEffort! : options.defaultReasoningEffort,
    contextWindow: options.contextWindows.some(({ value }) => value === current.contextWindow)
      ? current.contextWindow! : options.defaultContextWindow,
  };
}

export function defaultLaunchOptionsForKind(kind?: string | null): ExecutorLaunchOptions {
  const descriptor = descriptorForClientKind(kind);
  if (descriptor && descriptor.modelSource !== 'CATALOG') {
    return resolveLaunchOptionsForKind(kind, descriptor.defaultModel ?? '', {});
  }
  return resolveLaunchOptionsForKind(kind, 'auto', {});
}

export interface ClientKindCapabilities {
  clientKind: string;
  modelSource: ExecutorModelSource;
  allowCustomModel: boolean;
  launchArgPolicy: LaunchArgPolicyVO;
  persistsModel: boolean;
  supportsModelProvider: boolean;
  defaultWireProtocol: WireProtocol | null;
  defaultModelProvider: string | null;
  defaultModel: string | null;
  catalogProvider?: ExecutorModelCatalogProvider;
}

export function resolveClientKindCapabilities(
  kind?: string | null,
  liveOptions?: ExecutorLaunchOptionsVO | null,
  liveKind?: ExecutorClientKindVO | null,
): ClientKindCapabilities | null {
  if (!kind) return null;
  const descriptor = descriptorForClientKind(kind);
  const modelSource = liveOptions?.modelSource ?? liveKind?.modelSource ?? descriptor?.modelSource ?? 'FREEFORM';
  const launchArgPolicy = liveOptions?.launchArgPolicy ?? liveKind?.launchArgPolicy ?? descriptor?.launchArgPolicy ?? {
    model: false,
    reasoningEffort: false,
    contextWindow: false,
    tokenAware: false,
  };
  const supportsModelProvider = liveOptions?.supportsModelProvider ?? liveKind?.supportsModelProvider ?? descriptor?.supportsModelProvider ?? false;
  const persistsModel = liveOptions?.persistsModel ?? (launchArgPolicy.model || supportsModelProvider);
  return {
    clientKind: kind,
    modelSource,
    allowCustomModel: liveOptions?.allowCustomModel ?? (modelSource === 'FREEFORM'),
    launchArgPolicy,
    persistsModel,
    supportsModelProvider,
    defaultWireProtocol: liveOptions?.defaultWireProtocol ?? liveKind?.defaultWireProtocol ?? descriptor?.defaultWireProtocol ?? null,
    defaultModelProvider: liveOptions?.defaultModelProvider ?? liveKind?.defaultModelProvider ?? descriptor?.defaultModelProvider ?? null,
    defaultModel: liveOptions?.defaultModel ?? descriptor?.defaultModel ?? null,
    catalogProvider: descriptor?.provider,
  };
}
