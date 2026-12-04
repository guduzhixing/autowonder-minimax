import { i18n } from '@/shared/i18n';
import type { ExecutorModelCatalogProvider } from './api';

// ─── Generic executor provider options (descriptor registry) ─────────────
// Mirrors the server-side provider descriptor contract
// (docs-minimax/executor-provider-contract.md): adding an executor family is
// adding one descriptor here plus one entry in the page's CLIENT_KINDS list.
// Families come in two model-source flavours:
// - CATALOG: models come from the live provider catalog (Qoder family); this
//   module only carries the family's defaults, the catalog data itself stays
//   in qoderOptions.ts.
// - STATIC: models are a fixed local table mirrored from the server's
//   launchOptions (MiniMax families); Claude Code and Codex share the single
//   MINIMAX_STATIC_MODELS table object — never copy it per family.

export type ExecutorSelectOption = { value: string; label: string };

export type ExecutorModelOptions = {
  contextWindows: ExecutorSelectOption[];
  reasoningEfforts: ExecutorSelectOption[];
  defaultContextWindow: string;
  defaultReasoningEffort: string;
};

export type ExecutorLaunchOptions = {
  model: string;
  contextWindow: string;
  reasoningEffort: string;
};

export type ExecutorModelSource = 'CATALOG' | 'STATIC';

export interface ExecutorProviderDescriptor {
  clientKind: string;
  /** Catalog provider for CATALOG families; undefined for STATIC families. */
  provider?: ExecutorModelCatalogProvider;
  modelSource: ExecutorModelSource;
  /** STATIC families only; the shared table object for MiniMax families. */
  staticModels?: ExecutorSelectOption[];
  /** STATIC families only. */
  defaultModel?: string;
  defaultContextWindow: string;
  /** MiniMax-M4 cannot disable thinking, so MiniMax families never offer `none`. */
  allowReasoningNone: boolean;
}

// Context-window labels are canonical count abbreviations, identical in every
// locale, so the label is derived from the numeric value instead of repeating
// it as a UI string literal (same pattern as the MiniMax model labels below).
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

// Model ids are proper nouns shown verbatim in every locale, so the label is
// derived from the id instead of repeating it as a UI string literal.
export const MINIMAX_MODEL_IDS = ['MiniMax-M4', 'MiniMax-M3.1-Flash'];

export const MINIMAX_STATIC_MODELS: ExecutorSelectOption[] = MINIMAX_MODEL_IDS.map((id) => ({ value: id, label: id }));

export const MINIMAX_DEFAULT_MODEL = 'MiniMax-M4';

export function isMinimaxStaticModel(model?: string | null): boolean {
  return !!model && MINIMAX_MODEL_IDS.includes(model);
}

const QODER_DESCRIPTOR_DEFAULTS = {
  modelSource: 'CATALOG' as const,
  defaultContextWindow: '260000',
  allowReasoningNone: true,
};

/**
 * The creatable executor families, in registry order: Claude Code first (the
 * default), the two Qoder CLIs in their established relative order (CN before
 * international), Codex last. The create form lists kinds in exactly this
 * order.
 */
export const EXECUTOR_PROVIDER_REGISTRY: ExecutorProviderDescriptor[] = [
  {
    clientKind: 'CLAUDE_CODE',
    modelSource: 'STATIC',
    staticModels: MINIMAX_STATIC_MODELS,
    defaultModel: MINIMAX_DEFAULT_MODEL,
    defaultContextWindow: '1000000',
    allowReasoningNone: false,
  },
  { clientKind: 'QODER_CN_CLI', provider: 'qodercn', ...QODER_DESCRIPTOR_DEFAULTS },
  { clientKind: 'QODER_CLI', provider: 'qoder', ...QODER_DESCRIPTOR_DEFAULTS },
  {
    clientKind: 'CODEX_CLI',
    modelSource: 'STATIC',
    staticModels: MINIMAX_STATIC_MODELS,
    defaultModel: MINIMAX_DEFAULT_MODEL,
    defaultContextWindow: '1000000',
    allowReasoningNone: false,
  },
];

export const CREATABLE_CLIENT_KIND_ORDER: string[] = EXECUTOR_PROVIDER_REGISTRY.map((d) => d.clientKind);

export function descriptorForClientKind(kind?: string | null): ExecutorProviderDescriptor | undefined {
  return kind ? EXECUTOR_PROVIDER_REGISTRY.find((d) => d.clientKind === kind) : undefined;
}

export function isStaticModelClientKind(kind?: string | null): boolean {
  return descriptorForClientKind(kind)?.modelSource === 'STATIC';
}

export function isCatalogModelClientKind(kind?: string | null): boolean {
  return descriptorForClientKind(kind)?.modelSource === 'CATALOG';
}

/** The STATIC family's model options, or [] for CATALOG/unknown kinds. */
export function staticModelOptionsForClientKind(kind?: string | null): ExecutorSelectOption[] {
  return descriptorForClientKind(kind)?.staticModels ?? [];
}

export function chooseStaticModel(options: ExecutorSelectOption[], defaultModel: string, saved?: string): string {
  if (saved && options.some((option) => option.value === saved)) return saved;
  return options.find((option) => option.value === defaultModel)?.value ?? options[0]?.value ?? '';
}

export function optionsForModel(kind: string | null | undefined, model: string): ExecutorModelOptions {
  const descriptor = descriptorForClientKind(kind);
  if (descriptor?.modelSource === 'STATIC') {
    return {
      contextWindows: CONTEXT_WINDOWS,
      reasoningEfforts: reasoningEffortOptions(descriptor.allowReasoningNone),
      defaultContextWindow: descriptor.defaultContextWindow,
      defaultReasoningEffort: 'medium',
    };
  }
  // CATALOG (Qoder) semantics, unchanged from the original qoderOptions:
  // `ultimate` defaults to high effort, everything else to medium.
  return {
    contextWindows: CONTEXT_WINDOWS,
    reasoningEfforts: reasoningEffortOptions(true),
    defaultContextWindow: descriptor?.defaultContextWindow ?? '260000',
    defaultReasoningEffort: model === 'ultimate' ? 'high' : 'medium',
  };
}

/**
 * Normalizes a (model, reasoningEffort, contextWindow) triple against one
 * family's option space: values the family offers are kept, anything else
 * falls back to the family default. This is the single normalization rule
 * every family switch and model change goes through.
 */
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

/** The family's full default triple — what a switch into the family resets to. */
export function defaultLaunchOptionsForKind(kind?: string | null): ExecutorLaunchOptions {
  const descriptor = descriptorForClientKind(kind);
  if (descriptor?.modelSource === 'STATIC') {
    return resolveLaunchOptionsForKind(kind, descriptor.defaultModel!, {});
  }
  // CATALOG families reset to the catalog-preferred `auto` triple; the live
  // catalog effect refines the model once catalog data arrives.
  return resolveLaunchOptionsForKind(kind, 'auto', {});
}
