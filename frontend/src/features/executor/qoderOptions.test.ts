import { i18n } from '@/shared/i18n';
import { describe, expect, it } from 'vitest';
import {
  chooseClaudeModel,
  chooseQoderModel,
  claudeOptionsForModel,
  isClaudeModel,
  qoderOptionsForModel,
  qoderProviderForClientKind,
  resolveClaudeLaunchOptions,
  resolveClaudeModelOptions,
  resolveQoderModelOptions,
} from './qoderOptions';

describe('qoder model catalog helpers', () => {
  it.each([
    ['QODER_CLI', 'qoder'],
    ['QODER_CN_CLI', 'qodercn'],
    ['CLAUDE_CODE', undefined],
    [undefined, undefined],
    // 历史数据的 clientKind 为 null 时同样不算 Qoder 系，不得解析出 provider
    [null, undefined],
  ])('maps %s to its catalog provider', (clientKind, provider) => {
    expect(qoderProviderForClientKind(clientKind)).toBe(provider);
  });

  it('uses dynamic catalog IDs and names instead of static models', () => {
    expect(resolveQoderModelOptions([
      { id: 'qoder-model-id', name: 'Qoder dynamic model' },
      { id: 'second-model-id', name: 'Second dynamic model' },
    ])).toEqual([
      { value: 'qoder-model-id', label: 'Qoder dynamic model' },
      { value: 'second-model-id', label: 'Second dynamic model' },
    ]);
  });

  it('returns every static fallback option for an empty catalog', () => {
    for (const catalog of [[], undefined]) {
      expect(resolveQoderModelOptions(catalog).map(({ value }) => value)).toEqual([
        'auto', 'ultimate', 'performance', 'efficient', 'lite',
        'qmodel_38max', 'qfmodel', 'qmodel_latest', 'qmodel',
        'kmodel_latest', 'kmodel', 'gmodel', 'gfmodel',
        'dmodel', 'dfmodel', 'mmodel',
      ]);
    }
  });

  it('keeps a saved model when it remains in the resolved options', () => {
    const options = resolveQoderModelOptions([{ id: 'qoder-model-id', name: 'Qoder dynamic model' }]);

    expect(chooseQoderModel(options, 'qoder-model-id')).toBe('qoder-model-id');
  });

  it('chooses auto when available and otherwise the first model for stale preferences', () => {
    expect(chooseQoderModel(resolveQoderModelOptions([]), 'removed-model')).toBe('auto');
    expect(chooseQoderModel([
      { value: 'qoder-model-id', label: 'Qoder dynamic model' },
      { value: 'second-model-id', label: 'Second dynamic model' },
    ], 'removed-model')).toBe('qoder-model-id');
    expect(chooseQoderModel([], 'removed-model')).toBe('');
  });
});

it('resolves current-locale fallback options without changing defaults or catalog names', async () => {
  await i18n.changeLanguage('zh-CN');
  expect(resolveQoderModelOptions([])[0]).toEqual({ value: 'auto', label: '自动（默认）' });
  expect(qoderOptionsForModel('ultimate').reasoningEfforts[2]).toEqual({ value: 'high', label: '高' });
  await i18n.changeLanguage('en-US');
  expect(resolveQoderModelOptions([])[0]).toEqual({ value: 'auto', label: 'Auto (default)' });
  expect(qoderOptionsForModel('ultimate').defaultReasoningEffort).toBe('high');
  expect(qoderOptionsForModel('__proto__').defaultReasoningEffort).toBe('medium');
  expect(resolveQoderModelOptions([{ id: 'auto', name: '用户模型名称' }])[0].label).toBe('用户模型名称');
  await i18n.changeLanguage('zh-CN');
});

describe('claude (MiniMax) model helpers', () => {
  it('offers confirmed MiniMax models with MiniMax-M4 as default', () => {
    expect(resolveClaudeModelOptions().map(({ value }) => value)).toEqual([
      'MiniMax-M4', 'MiniMax-M3.1-Flash',
      'MiniMax-M2.7', 'MiniMax-M2.7-highspeed', 'MiniMax-M2.5', 'MiniMax-M2.5-highspeed', 'MiniMax-M2.1',
    ]);
    expect(chooseClaudeModel(resolveClaudeModelOptions(), undefined)).toBe('MiniMax-M4');
    expect(chooseClaudeModel(resolveClaudeModelOptions(), 'MiniMax-M2.5')).toBe('MiniMax-M2.5');
    // Qoder 的 auto 等旧值不得串入 Claude 家族
    expect(chooseClaudeModel(resolveClaudeModelOptions(), 'auto')).toBe('MiniMax-M4');
  });

  it('recognizes only MiniMax ids as claude-family models', () => {
    expect(isClaudeModel('MiniMax-M4')).toBe(true);
    expect(isClaudeModel('MiniMax-M3.1-Flash')).toBe(true);
    expect(isClaudeModel('MiniMax-M2.7')).toBe(true);
    expect(isClaudeModel('MiniMax-M2.5-highspeed')).toBe(true);
    expect(isClaudeModel('auto')).toBe(false);
    expect(isClaudeModel('mmodel')).toBe(false);
    expect(isClaudeModel(null)).toBe(false);
    expect(isClaudeModel(undefined)).toBe(false);
  });

  it('never offers reasoning none and defaults to 1M context with medium effort', () => {
    const options = claudeOptionsForModel('MiniMax-M4');
    expect(options.reasoningEfforts.map(({ value }) => value)).toEqual(['max', 'xhigh', 'high', 'medium', 'low']);
    expect(options.defaultContextWindow).toBe('1000000');
    expect(options.defaultReasoningEffort).toBe('medium');
  });

  it('repairs invalid reasoning/context while preserving valid shared windows', () => {
    expect(resolveClaudeLaunchOptions('MiniMax-M4', { reasoningEffort: 'none', contextWindow: '260000' })).toEqual({
      model: 'MiniMax-M4', reasoningEffort: 'medium', contextWindow: '260000',
    });
    expect(resolveClaudeLaunchOptions('MiniMax-M4', { reasoningEffort: 'bogus', contextWindow: '999' })).toEqual({
      model: 'MiniMax-M4', reasoningEffort: 'medium', contextWindow: '1000000',
    });
    expect(resolveClaudeLaunchOptions('MiniMax-M4', {})).toEqual({
      model: 'MiniMax-M4', reasoningEffort: 'medium', contextWindow: '1000000',
    });
    expect(resolveClaudeLaunchOptions('MiniMax-M4', { reasoningEffort: 'low', contextWindow: '1000000' })).toEqual({
      model: 'MiniMax-M4', reasoningEffort: 'low', contextWindow: '1000000',
    });
  });
});
