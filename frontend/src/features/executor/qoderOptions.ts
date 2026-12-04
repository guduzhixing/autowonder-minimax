import { i18n } from '@/shared/i18n';
import type { ExecutorModelCatalogModel, ExecutorModelCatalogProvider } from './api';
import {
  chooseStaticModel,
  descriptorForClientKind,
  isMinimaxStaticModel,
  MINIMAX_DEFAULT_MODEL,
  optionsForModel,
  resolveLaunchOptionsForKind,
  staticModelOptionsForClientKind,
  type ExecutorLaunchOptions,
  type ExecutorModelOptions,
  type ExecutorSelectOption,
} from './executorOptions';

// Compatibility facade: the generic per-family option resolution lives in
// executorOptions.ts (descriptor registry). This module keeps the historical
// Qoder/Claude export names and signatures so existing imports
// (ExecutorListPage, ModelUpgradePolicyEditor, tests) keep working unchanged.

export type QoderSelectOption = ExecutorSelectOption;

export type QoderModelOptions = ExecutorModelOptions;

export type QoderLaunchOptions = ExecutorLaunchOptions;

const QODER_MODELS: { value: string; label?: string; key?: 'modelAuto' | 'modelUltimate' | 'modelPerformance' | 'modelEfficient' | 'modelLite' }[] = [
  { value: 'auto', key: 'modelAuto' },
  { value: 'ultimate', key: 'modelUltimate' },
  { value: 'performance', key: 'modelPerformance' },
  { value: 'efficient', key: 'modelEfficient' },
  { value: 'lite', key: 'modelLite' },
  { value: 'qmodel_38max', label: 'Qwen3.8-Max' },
  { value: 'qfmodel', label: 'Qwen3.8-Flash' },
  { value: 'qmodel_latest', label: 'Qwen3.7-Max' },
  { value: 'qmodel', label: 'Qwen3.7-Plus' },
  { value: 'kmodel_latest', label: 'Kimi-K3' },
  { value: 'kmodel', label: 'Kimi-K2.7-Code' },
  { value: 'gmodel', label: 'GLM-5.3' },
  { value: 'gfmodel', label: 'GLM-5.3-Flash' },
  { value: 'dmodel', label: 'DeepSeek-V4-Pro' },
  { value: 'dfmodel', label: 'DeepSeek-V4-Flash' },
  { value: 'mmodel', label: 'MiniMax-M3' },
];

export function qoderProviderForClientKind(kind?: string | null): ExecutorModelCatalogProvider | undefined {
  return descriptorForClientKind(kind)?.provider;
}

export function resolveQoderModelOptions(models?: ExecutorModelCatalogModel[] | null): QoderSelectOption[] {
  return models?.length
    ? models.map(({ id, name }) => ({ value: id, label: name }))
    : QODER_MODELS.map(({ value, label, key }) => ({ value, label: key ? i18n.t(`executor:${key}`) : label! }));
}

export function chooseQoderModel(options: QoderSelectOption[], saved?: string): string {
  if (saved && options.some((option) => option.value === saved)) return saved;
  return options.find((option) => option.value === 'auto')?.value ?? options[0]?.value ?? '';
}

export function qoderOptionsForModel(model: string): QoderModelOptions {
  return optionsForModel('QODER_CLI', model);
}

export function resolveQoderLaunchOptions(model: string, current: Partial<QoderLaunchOptions>): QoderLaunchOptions {
  return resolveLaunchOptionsForKind('QODER_CLI', model, current);
}

// ─── Claude Code family (MiniMax models) ─────────────────────────────────
// The Claude Code executor runs on MiniMax models through the Anthropic-compatible
// endpoint. There is no live provider catalog for it: the server (#2) returns the
// same static list from launchOptions, so the create form mirrors it locally.
// The data itself is the shared MiniMax static table in executorOptions.ts,
// which the Codex family reuses as well.
// MiniMax-M4 cannot disable thinking, so the reasoning list never offers `none`.

export const CLAUDE_DEFAULT_MODEL = MINIMAX_DEFAULT_MODEL;

export function isClaudeModel(model?: string | null): boolean {
  return isMinimaxStaticModel(model);
}

export function resolveClaudeModelOptions(): QoderSelectOption[] {
  return staticModelOptionsForClientKind('CLAUDE_CODE');
}

export function chooseClaudeModel(options: QoderSelectOption[], saved?: string): string {
  return chooseStaticModel(options, CLAUDE_DEFAULT_MODEL, saved);
}

export function claudeOptionsForModel(model: string): QoderModelOptions {
  return optionsForModel('CLAUDE_CODE', model);
}

export function resolveClaudeLaunchOptions(model: string, current: Partial<QoderLaunchOptions>): QoderLaunchOptions {
  return resolveLaunchOptionsForKind('CLAUDE_CODE', model, current);
}
