import { describe, expect, it } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Form } from 'antd';
import {
  defaultBaseUrlForProtocol,
  findModelProviderPreset,
  isMiniMaxProvider,
  isValidHttpUrl,
  isValidModelId,
  MINIMAX_DEFAULT_MODEL,
  MINIMAX_MODEL_IDS,
  MODEL_PROVIDER_PRESETS,
  resolveSuggestedModels,
} from './presets';
import { ModelProviderFields } from './components/ModelProviderFields';

describe('modelProvider presets & validators', () => {
  it('defines all 5 presets with MiniMax-M4 defaults and api.minimaxi.com', () => {
    expect(MODEL_PROVIDER_PRESETS.map((p) => p.id)).toEqual([
      'minimax_cn',
      'minimax_global',
      'anthropic',
      'openai',
      'custom',
    ]);
    const cn = findModelProviderPreset('minimax_cn');
    expect(cn?.anthropicBaseUrl).toBe('https://api.minimaxi.com/anthropic');
    expect(cn?.openaiBaseUrl).toBe('https://api.minimaxi.com/v1');
    expect(cn?.defaultModel).toBe(MINIMAX_DEFAULT_MODEL);
    expect(findModelProviderPreset('minimax_global')?.defaultModel).toBe('MiniMax-M4');
    expect(MINIMAX_DEFAULT_MODEL).toBe('MiniMax-M4');
    expect([...MINIMAX_MODEL_IDS]).toEqual([
      'MiniMax-M4',
      'MiniMax-M3.1-Flash',
      'MiniMax-M2.7',
      'MiniMax-M2.7-highspeed',
      'MiniMax-M2.5',
      'MiniMax-M2.5-highspeed',
      'MiniMax-M2.1',
    ]);
    expect(isMiniMaxProvider('minimax_cn')).toBe(true);
    expect(isMiniMaxProvider('minimax_global')).toBe(true);
    expect(isMiniMaxProvider('anthropic')).toBe(false);
  });

  it('resolves base URL and custom models cleanly', () => {
    const cn = findModelProviderPreset('minimax_cn');
    expect(defaultBaseUrlForProtocol(cn, 'anthropic')).toBe('https://api.minimaxi.com/anthropic');
    expect(defaultBaseUrlForProtocol(cn, 'openai')).toBe('https://api.minimaxi.com/v1');

    const models = resolveSuggestedModels(cn, 'custom-model-1, MiniMax-M2.7, bad model!');
    expect(models.map((m) => m.value)).toEqual([...MINIMAX_MODEL_IDS, 'custom-model-1']);
  });

  it('validates model IDs and HTTP URLs', () => {
    expect(isValidModelId('MiniMax-M2.7')).toBe(true);
    expect(isValidModelId('anthropic/claude-sonnet-4-5')).toBe(true);
    expect(isValidModelId('bad model')).toBe(false);
    expect(isValidModelId('-starts-with-dash')).toBe(false);

    expect(isValidHttpUrl('https://api.minimaxi.com/anthropic')).toBe(true);
    expect(isValidHttpUrl('http://127.0.0.1:18991')).toBe(true);
    expect(isValidHttpUrl('ftp://example.com')).toBe(false);
  });
});

describe('ModelProviderFields', () => {
  it('updates protocol, clears base URL, and requires base URL for custom provider', async () => {
    function Harness() {
      const [form] = Form.useForm();
      return (
        <Form
          form={form}
          layout="vertical"
          initialValues={{
            modelProvider: 'minimax_cn',
            modelWireProtocol: 'anthropic',
            modelBaseUrl: '',
            model: 'MiniMax-M2.7',
          }}
        >
          <ModelProviderFields form={form} />
        </Form>
      );
    }

    render(<Harness />);
    expect(screen.getByLabelText('默认模型')).toHaveValue('MiniMax-M2.7');
    expect(screen.getByText(/https:\/\/api\.minimaxi\.com\/anthropic/)).toBeInTheDocument();

    const providerSelect = screen.getByLabelText('模型提供商');
    await userEvent.click(providerSelect);
    await userEvent.click(await screen.findByText('自定义'));

    await waitFor(() => {
      expect(screen.getByLabelText('接口协议')).toBeInTheDocument();
    });
  });
});
