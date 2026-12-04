import { describe, expect, it } from 'vitest';
import {
  CREATABLE_CLIENT_KIND_ORDER,
  defaultLaunchOptionsForKind,
  descriptorForClientKind,
  EXECUTOR_PROVIDER_REGISTRY,
  isCatalogModelClientKind,
  isMinimaxStaticModel,
  isStaticModelClientKind,
  MINIMAX_STATIC_MODELS,
  optionsForModel,
  resolveLaunchOptionsForKind,
  staticModelOptionsForClientKind,
} from './executorOptions';
import { qoderProviderForClientKind, resolveClaudeModelOptions } from './qoderOptions';

describe('executor provider registry', () => {
  it('lists creatable kinds in registry order: Claude, Qoder CN, Qoder, Codex', () => {
    expect(EXECUTOR_PROVIDER_REGISTRY.map((d) => d.clientKind)).toEqual([
      'CLAUDE_CODE', 'QODER_CN_CLI', 'QODER_CLI', 'CODEX_CLI',
    ]);
    expect(CREATABLE_CLIENT_KIND_ORDER).toEqual([
      'CLAUDE_CODE', 'QODER_CN_CLI', 'QODER_CLI', 'CODEX_CLI',
    ]);
  });

  it('shares one MiniMax static table object between the Claude and Codex descriptors', () => {
    const claude = descriptorForClientKind('CLAUDE_CODE');
    const codex = descriptorForClientKind('CODEX_CLI');
    expect(claude?.staticModels).toBe(MINIMAX_STATIC_MODELS);
    expect(codex?.staticModels).toBe(MINIMAX_STATIC_MODELS);
    expect(codex?.staticModels).toBe(claude?.staticModels);
    expect(staticModelOptionsForClientKind('CODEX_CLI')).toBe(staticModelOptionsForClientKind('CLAUDE_CODE'));
    expect(MINIMAX_STATIC_MODELS.map(({ value }) => value)).toEqual(['MiniMax-M4', 'MiniMax-M3.1-Flash']);
  });

  it('describes the Codex family as STATIC MiniMax with M4/1M defaults and no reasoning none', () => {
    const codex = descriptorForClientKind('CODEX_CLI');
    expect(codex?.modelSource).toBe('STATIC');
    expect(codex?.defaultModel).toBe('MiniMax-M4');
    expect(codex?.defaultContextWindow).toBe('1000000');
    expect(codex?.allowReasoningNone).toBe(false);
    expect(codex?.provider).toBeUndefined();
  });

  it('describes the Qoder family as CATALOG with its catalog providers', () => {
    expect(descriptorForClientKind('QODER_CLI')).toMatchObject({
      modelSource: 'CATALOG', provider: 'qoder', defaultContextWindow: '260000', allowReasoningNone: true,
    });
    expect(descriptorForClientKind('QODER_CN_CLI')).toMatchObject({
      modelSource: 'CATALOG', provider: 'qodercn', defaultContextWindow: '260000', allowReasoningNone: true,
    });
  });

  it('rejects unknown and legacy kinds', () => {
    expect(descriptorForClientKind('CURSOR_CLI')).toBeUndefined();
    expect(descriptorForClientKind('bogus')).toBeUndefined();
    expect(descriptorForClientKind(null)).toBeUndefined();
    expect(descriptorForClientKind(undefined)).toBeUndefined();
    expect(isStaticModelClientKind('CODEX_CLI')).toBe(true);
    expect(isStaticModelClientKind('QODER_CLI')).toBe(false);
    expect(isCatalogModelClientKind('QODER_CN_CLI')).toBe(true);
    expect(isCatalogModelClientKind('CLAUDE_CODE')).toBe(false);
    expect(staticModelOptionsForClientKind('QODER_CLI')).toEqual([]);
  });
});

describe('generic launch option resolution', () => {
  it('gives Codex the same option space as Claude: no none, 1M default, medium default', () => {
    const options = optionsForModel('CODEX_CLI', 'MiniMax-M4');
    expect(options.reasoningEfforts.map(({ value }) => value)).toEqual(['max', 'xhigh', 'high', 'medium', 'low']);
    expect(options.defaultContextWindow).toBe('1000000');
    expect(options.defaultReasoningEffort).toBe('medium');
    expect(optionsForModel('CODEX_CLI', 'MiniMax-M3.1-Flash')).toEqual(optionsForModel('CLAUDE_CODE', 'MiniMax-M3.1-Flash'));
  });

  it('keeps Qoder option semantics: none offered, ultimate defaults to high, 260K default', () => {
    const options = optionsForModel('QODER_CLI', 'ultimate');
    expect(options.reasoningEfforts.map(({ value }) => value)).toContain('none');
    expect(options.defaultReasoningEffort).toBe('high');
    expect(options.defaultContextWindow).toBe('260000');
    expect(optionsForModel('QODER_CN_CLI', 'auto').defaultReasoningEffort).toBe('medium');
  });

  it('returns the full default triple per family for switch resets', () => {
    expect(defaultLaunchOptionsForKind('CODEX_CLI')).toEqual({
      model: 'MiniMax-M4', reasoningEffort: 'medium', contextWindow: '1000000',
    });
    expect(defaultLaunchOptionsForKind('CLAUDE_CODE')).toEqual({
      model: 'MiniMax-M4', reasoningEffort: 'medium', contextWindow: '1000000',
    });
    expect(defaultLaunchOptionsForKind('QODER_CLI')).toEqual({
      model: 'auto', reasoningEffort: 'medium', contextWindow: '260000',
    });
    expect(defaultLaunchOptionsForKind('QODER_CN_CLI')).toEqual({
      model: 'auto', reasoningEffort: 'medium', contextWindow: '260000',
    });
  });

  it('normalizes cross-family residue on switch: none and bogus windows never survive into Codex', () => {
    // 从 Qoder 切过来时 none 必须被修掉，但两家共有的 260000 窗口是合法值，保留
    expect(resolveLaunchOptionsForKind('CODEX_CLI', 'MiniMax-M4', { reasoningEffort: 'none', contextWindow: '260000' })).toEqual({
      model: 'MiniMax-M4', reasoningEffort: 'medium', contextWindow: '260000',
    });
    expect(resolveLaunchOptionsForKind('CODEX_CLI', 'MiniMax-M4', { reasoningEffort: 'bogus', contextWindow: '999' })).toEqual({
      model: 'MiniMax-M4', reasoningEffort: 'medium', contextWindow: '1000000',
    });
    // 反方向：none 在 Qoder 家族是合法值，切回时保留
    expect(resolveLaunchOptionsForKind('QODER_CLI', 'auto', { reasoningEffort: 'none', contextWindow: '1000000' })).toEqual({
      model: 'auto', reasoningEffort: 'none', contextWindow: '1000000',
    });
  });

  it('recognizes only shared MiniMax ids as static-family models', () => {
    expect(isMinimaxStaticModel('MiniMax-M4')).toBe(true);
    expect(isMinimaxStaticModel('MiniMax-M3.1-Flash')).toBe(true);
    expect(isMinimaxStaticModel('auto')).toBe(false);
    expect(isMinimaxStaticModel(null)).toBe(false);
  });
});

describe('qoderOptions facade delegation', () => {
  it('serves the Claude static table from the registry and no catalog provider for Codex', () => {
    expect(resolveClaudeModelOptions()).toBe(staticModelOptionsForClientKind('CLAUDE_CODE'));
    expect(qoderProviderForClientKind('CODEX_CLI')).toBeUndefined();
    expect(qoderProviderForClientKind('CLAUDE_CODE')).toBeUndefined();
  });
});
