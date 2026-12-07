import { AutoComplete, Form, Input, Select, Switch } from 'antd';
import type { FormInstance } from 'antd/es/form';
import { useTranslation } from 'react-i18next';
import {
  defaultBaseUrlForProtocol,
  findModelProviderPreset,
  getLocalizedProviderLabel,
  isValidHttpUrl,
  isValidModelId,
  MODEL_PROVIDER_PRESETS,
  resolveSuggestedModels,
} from '../presets';
import type { ModelOption, ModelProviderPresetVO, WireProtocol } from '../types';

export interface ModelAutoCompleteProps {
  id?: string;
  value?: string;
  onChange?: (value: string) => void;
  options: ModelOption[];
  placeholder?: string;
  disabled?: boolean;
  allowClear?: boolean;
  'aria-label'?: string;
}

export function ModelAutoComplete({
  id,
  value,
  onChange,
  options,
  placeholder,
  disabled,
  allowClear = true,
  'aria-label': ariaLabel,
}: ModelAutoCompleteProps) {
  return (
    <AutoComplete
      id={id}
      value={value}
      onChange={onChange}
      options={options}
      placeholder={placeholder}
      disabled={disabled}
      allowClear={allowClear}
      aria-label={ariaLabel}
      filterOption={(inputValue, option) => {
        const query = inputValue.trim().toLowerCase();
        if (!query) return true;
        return String(option?.value ?? '').toLowerCase().includes(query)
          || String(option?.label ?? '').toLowerCase().includes(query);
      }}
    />
  );
}

export interface ModelProviderFieldNames {
  provider: string;
  wireProtocol: string;
  baseUrl: string;
  model: string;
  injectModelEnv: string;
}

const DEFAULT_FIELD_NAMES: ModelProviderFieldNames = {
  provider: 'modelProvider',
  wireProtocol: 'modelWireProtocol',
  baseUrl: 'modelBaseUrl',
  model: 'model',
  injectModelEnv: 'injectModelEnv',
};

export interface ModelProviderFieldsProps {
  form: FormInstance;
  providers?: readonly ModelProviderPresetVO[];
  fieldNames?: Partial<ModelProviderFieldNames>;
  customModelsCsv?: string | null;
  showInjectEnv?: boolean;
  showModelField?: boolean;
  disabled?: boolean;
  modelLabel?: string;
  modelExtra?: string;
  requiredModel?: boolean;
  resetModelOnProviderChange?: boolean;
}

export function ModelProviderFields({
  form,
  providers = MODEL_PROVIDER_PRESETS,
  fieldNames: customFieldNames,
  customModelsCsv,
  showInjectEnv = false,
  showModelField = true,
  disabled = false,
  modelLabel,
  modelExtra,
  requiredModel = false,
  resetModelOnProviderChange = true,
}: ModelProviderFieldsProps) {
  const { t } = useTranslation('modelProvider');
  const names: ModelProviderFieldNames = { ...DEFAULT_FIELD_NAMES, ...customFieldNames };

  const providerId = Form.useWatch(names.provider, form) as string | undefined;
  const wireProtocol = Form.useWatch(names.wireProtocol, form) as WireProtocol | undefined;

  const activePreset = findModelProviderPreset(providerId, providers);
  const availableProtocols: WireProtocol[] = activePreset?.wireProtocols?.length
    ? activePreset.wireProtocols
    : ['anthropic', 'openai'];
  const effectiveProtocol: WireProtocol = wireProtocol && availableProtocols.includes(wireProtocol)
    ? wireProtocol
    : (activePreset?.defaultWireProtocol ?? availableProtocols[0]);
  const defaultUrl = defaultBaseUrlForProtocol(activePreset, effectiveProtocol);
  const suggestedModels = resolveSuggestedModels(activePreset, customModelsCsv);
  const credentialEnvVar = activePreset?.credentialEnvVars?.[effectiveProtocol];

  const handleProviderChange = (nextProviderId: string) => {
    const nextPreset = findModelProviderPreset(nextProviderId, providers);
    const nextProtocols = nextPreset?.wireProtocols ?? ['anthropic', 'openai'];
    const currentProtocol = form.getFieldValue(names.wireProtocol) as WireProtocol | undefined;
    const nextProtocol = currentProtocol && nextProtocols.includes(currentProtocol)
      ? currentProtocol
      : (nextPreset?.defaultWireProtocol ?? nextProtocols[0]);

    const patch: Record<string, unknown> = {
      [names.wireProtocol]: nextProtocol,
      [names.baseUrl]: '',
    };
    if (resetModelOnProviderChange && nextPreset?.defaultModel) {
      patch[names.model] = nextPreset.defaultModel;
    }
    form.setFieldsValue(patch);
  };

  return (
    <>
      <Form.Item
        label={t('fields.provider')}
        name={names.provider}
        extra={credentialEnvVar ? t('fields.credentialHint', { envVar: credentialEnvVar }) : undefined}
      >
        <Select
          disabled={disabled}
          placeholder={t('fields.providerPlaceholder')}
          onChange={handleProviderChange}
          options={providers.map((item) => ({
            value: item.id,
            label: getLocalizedProviderLabel(item.id, item.label),
          }))}
        />
      </Form.Item>

      <Form.Item label={t('fields.wireProtocol')} name={names.wireProtocol}>
        <Select
          disabled={disabled}
          placeholder={t('fields.wireProtocolPlaceholder')}
          options={availableProtocols.map((protocol) => ({
            value: protocol,
            label: t(`protocol.${protocol}`),
          }))}
        />
      </Form.Item>

      <Form.Item
        label={t('fields.baseUrl')}
        name={names.baseUrl}
        extra={defaultUrl ? t('fields.baseUrlDefaultHint', { url: defaultUrl }) : undefined}
        rules={[
          {
            validator: (_, value: string | undefined) => {
              const trimmed = value?.trim() ?? '';
              if (!trimmed) {
                if (activePreset?.requiresBaseUrl) {
                  return Promise.reject(new Error(t('fields.baseUrlCustomRequired')));
                }
                return Promise.resolve();
              }
              return isValidHttpUrl(trimmed)
                ? Promise.resolve()
                : Promise.reject(new Error(t('fields.baseUrlInvalid')));
            },
          },
        ]}
      >
        <Input
          disabled={disabled}
          placeholder={defaultUrl ?? t('fields.baseUrlPlaceholder')}
          allowClear
        />
      </Form.Item>

      {showModelField && (
        <Form.Item
          label={modelLabel ?? t('fields.model')}
          name={names.model}
          extra={modelExtra}
          rules={[
            {
              validator: (_, value: string | undefined) => {
                const trimmed = value?.trim() ?? '';
                if (!trimmed) {
                  return requiredModel
                    ? Promise.reject(new Error(t('fields.modelRequired')))
                    : Promise.resolve();
                }
                return isValidModelId(trimmed)
                  ? Promise.resolve()
                  : Promise.reject(new Error(t('fields.modelInvalid')));
              },
            },
          ]}
        >
          <ModelAutoComplete
            disabled={disabled}
            options={suggestedModels}
            placeholder={t('fields.modelPlaceholder')}
          />
        </Form.Item>
      )}

      {showInjectEnv && (
        <Form.Item
          label={t('fields.injectModelEnv')}
          name={names.injectModelEnv}
          valuePropName="checked"
          extra={t('fields.injectModelEnvHint')}
        >
          <Switch disabled={disabled} />
        </Form.Item>
      )}
    </>
  );
}
