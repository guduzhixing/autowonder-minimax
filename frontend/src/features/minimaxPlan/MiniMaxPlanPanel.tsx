import { useEffect, useMemo, useState } from 'react';
import {
  Alert,
  Button,
  Card,
  Col,
  Form,
  Input,
  InputNumber,
  Progress,
  Row,
  Select,
  Space,
  Spin,
  Switch,
  Tag,
  Typography,
  message,
} from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { Table } from '@/shared/theme/ThemedTable';
import { AwStrokeIcon } from '@/shared/ui/AwStrokeIcon';
import { useAccessCommand } from '@/shared/auth/useAccessCommand';
import { useAuthStore } from '@/shared/auth/store';
import { formatDateTime, formatNumber } from '@/shared/i18n/format';
import { unwrapJsonScalar } from '@/shared/lib/unwrapJsonScalar';
import { isValidHttpUrl } from '@/features/modelProvider/presets';
import { listSettingsByGroup, updateSettings } from '@/features/settings/api';
import type { SettingItem } from '@/features/settings/api';
import { MINIMAX_PLAN_QUERY_KEY, useMiniMaxPlanUsage, useRefreshMiniMaxPlanUsage, useTestMiniMaxPlanConnection } from './hooks';
import type { MiniMaxModelQuotaVO, MiniMaxQuotaWindowVO } from './types';
import {
  formatCountdownDuration,
  formatPercentValue,
  isWindowExhausted,
  resolvePlanErrorBanner,
  resolveWindowDisplay,
  resolveWindowUsedPercent,
  shouldShowWindowProgress,
} from './utils';

const { Text } = Typography;

interface MiniMaxPlanFormValues {
  minimax_plan_enabled: boolean;
  minimax_plan_region: 'cn' | 'global' | 'custom';
  minimax_plan_remains_url: string;
  minimax_plan_api_key: string;
  minimax_plan_tier: string;
  minimax_plan_billing_cycle: 'MONTHLY' | 'YEARLY';
  minimax_plan_expires_at: string;
  minimax_plan_usage_semantics: 'remaining' | 'consumed';
  minimax_plan_cache_ttl_seconds: number;
}

const WEEKLY_STATUS_COLORS: Record<string, string> = {
  COUNTING: 'processing',
  EXHAUSTED: 'error',
  UNLIMITED: 'success',
  UNKNOWN: 'default',
};

function renderWindowSummaryText(
  window: MiniMaxQuotaWindowVO | null | undefined,
  t: ReturnType<typeof useTranslation<'minimaxPlan'>>['t'],
): string {
  const display = resolveWindowDisplay(window);
  if (display.kind === 'percent') {
    return t('percentQuotaLabel', {
      remaining: formatPercentValue(display.remainingPercent),
      used: formatPercentValue(display.usedPercent),
    });
  }
  if (display.kind === 'count') {
    return t('usedLabel', {
      used: formatNumber(display.used),
      total: formatNumber(display.total),
    });
  }
  return t('unlimited');
}

function renderWindowRemainingText(
  window: MiniMaxQuotaWindowVO | null | undefined,
  t: ReturnType<typeof useTranslation<'minimaxPlan'>>['t'],
): string | null {
  const display = resolveWindowDisplay(window);
  if (display.kind !== 'count' || display.remaining == null) return null;
  return t('remainingLabel', { remaining: formatNumber(display.remaining) });
}

function renderModelName(
  modelName: string,
  t: ReturnType<typeof useTranslation<'minimaxPlan'>>['t'],
): string {
  if (modelName === 'general') return t('modelName.general', { raw: modelName });
  return modelName;
}

export function MiniMaxPlanPanel() {
  const { t } = useTranslation('minimaxPlan');
  const queryClient = useQueryClient();
  const runAccessCommand = useAccessCommand();
  const accessLevel = useAuthStore((state) => state.accessLevel);
  const isAdmin = accessLevel === 'ADMIN';
  const [form] = Form.useForm<MiniMaxPlanFormValues>();
  const [nowMs, setNowMs] = useState(() => Date.now());

  const usageQuery = useMiniMaxPlanUsage(true);
  const refreshMut = useRefreshMiniMaxPlanUsage();
  const testMut = useTestMiniMaxPlanConnection();

  const settingsQuery = useQuery({
    queryKey: ['settings', 'AI'],
    queryFn: () => listSettingsByGroup('AI'),
  });

  useEffect(() => {
    const timer = window.setInterval(() => setNowMs(Date.now()), 30_000);
    return () => window.clearInterval(timer);
  }, []);

  useEffect(() => {
    if (!settingsQuery.data) return;
    const map = new Map(settingsQuery.data.map((item) => [item.key, unwrapJsonScalar(item.valueJson)]));
    const enabledRaw = map.get('minimax_plan_enabled');
    const regionRaw = map.get('minimax_plan_region');
    const cycleRaw = map.get('minimax_plan_billing_cycle');
    const semanticsRaw = map.get('minimax_plan_usage_semantics');
    const ttlRaw = Number(map.get('minimax_plan_cache_ttl_seconds') || '60');

    form.setFieldsValue({
      minimax_plan_enabled: enabledRaw ? enabledRaw !== 'false' : true,
      minimax_plan_region: regionRaw === 'global' || regionRaw === 'custom' ? regionRaw : 'cn',
      minimax_plan_remains_url: map.get('minimax_plan_remains_url') ?? '',
      minimax_plan_api_key: map.get('minimax_plan_api_key') ?? '',
      minimax_plan_tier: map.get('minimax_plan_tier') ?? '',
      minimax_plan_billing_cycle: cycleRaw === 'YEARLY' ? 'YEARLY' : 'MONTHLY',
      minimax_plan_expires_at: map.get('minimax_plan_expires_at') ?? '',
      minimax_plan_usage_semantics: semanticsRaw === 'consumed' ? 'consumed' : 'remaining',
      minimax_plan_cache_ttl_seconds: Number.isFinite(ttlRaw) && ttlRaw >= 15 && ttlRaw <= 600 ? ttlRaw : 60,
    });
  }, [form, settingsQuery.data]);

  const region = Form.useWatch('minimax_plan_region', form);

  const saveMut = useMutation({
    mutationFn: async () => {
      const values = await form.validateFields();
      const items: SettingItem[] = [
        { key: 'minimax_plan_enabled', valueJson: String(Boolean(values.minimax_plan_enabled)), secret: false },
        { key: 'minimax_plan_region', valueJson: values.minimax_plan_region || 'cn', secret: false },
        { key: 'minimax_plan_remains_url', valueJson: (values.minimax_plan_remains_url ?? '').trim(), secret: false },
        { key: 'minimax_plan_tier', valueJson: (values.minimax_plan_tier ?? '').trim(), secret: false },
        { key: 'minimax_plan_billing_cycle', valueJson: values.minimax_plan_billing_cycle || 'MONTHLY', secret: false },
        { key: 'minimax_plan_expires_at', valueJson: (values.minimax_plan_expires_at ?? '').trim(), secret: false },
        { key: 'minimax_plan_usage_semantics', valueJson: values.minimax_plan_usage_semantics || 'remaining', secret: false },
        { key: 'minimax_plan_cache_ttl_seconds', valueJson: String(values.minimax_plan_cache_ttl_seconds ?? 60), secret: false },
      ];
      const apiKey = (values.minimax_plan_api_key ?? '').trim();
      if (apiKey && !/^\*+$/.test(apiKey) && !apiKey.includes('****')) {
        items.push({ key: 'minimax_plan_api_key', valueJson: apiKey, secret: true });
      }
      await updateSettings('AI', items);
    },
    onSuccess: () => {
      message.success(t('configSaved'));
      queryClient.invalidateQueries({ queryKey: ['settings', 'AI'] });
      queryClient.invalidateQueries({ queryKey: MINIMAX_PLAN_QUERY_KEY });
    },
  });

  const handleTestConnection = async () => {
    const values = form.getFieldsValue();
    const apiKey = (values.minimax_plan_api_key ?? '').trim();
    const result = await testMut.mutateAsync({
      region: values.minimax_plan_region || undefined,
      remainsUrl: (values.minimax_plan_remains_url ?? '').trim() || undefined,
      apiKey: apiKey && !/^\*+$/.test(apiKey) && !apiKey.includes('****') ? apiKey : undefined,
      usageSemantics: values.minimax_plan_usage_semantics || undefined,
    });
    queryClient.setQueryData(MINIMAX_PLAN_QUERY_KEY, result);
    if (result.state === 'OK') {
      message.success(t('testSuccess'));
    } else {
      const detail = result.upstreamStatusMessage || result.errorKind || result.state;
      message.warning(t('testFailed', { detail }));
    }
  };

  const data = usageQuery.data;
  const errorBanner = data ? resolvePlanErrorBanner(data) : null;
  const refreshBlocked = Boolean(data?.nextRefreshAllowedAt && data.nextRefreshAllowedAt > nowMs);

  const modelColumns: ColumnsType<MiniMaxModelQuotaVO> = useMemo(() => [
    {
      title: t('columns.model'),
      dataIndex: 'modelName',
      key: 'modelName',
      render: (modelName: string) => renderModelName(modelName, t),
    },
    {
      title: t('columns.interval'),
      key: 'interval',
      render: (_, row) => (
        <Space direction="vertical" size={2} style={{ width: '100%', minWidth: 160 }}>
          {shouldShowWindowProgress(row.interval) ? (
            <Progress percent={resolveWindowUsedPercent(row.interval)} size="small" />
          ) : null}
          <Text type="secondary">{renderWindowSummaryText(row.interval, t)}</Text>
        </Space>
      ),
    },
    {
      title: t('columns.weekly'),
      key: 'weekly',
      render: (_, row) => (
        <Space direction="vertical" size={2} style={{ width: '100%', minWidth: 160 }}>
          {shouldShowWindowProgress(row.weekly) ? (
            <Progress percent={resolveWindowUsedPercent(row.weekly)} size="small" />
          ) : null}
          <Text type="secondary">{renderWindowSummaryText(row.weekly, t)}</Text>
        </Space>
      ),
    },
    {
      title: t('columns.status'),
      key: 'status',
      render: (_, row) => {
        const status = row.weekly?.status || 'UNKNOWN';
        return (
          <Tag color={WEEKLY_STATUS_COLORS[status] ?? 'default'}>
            {t(`weeklyStatus.${status as 'COUNTING' | 'EXHAUSTED' | 'UNLIMITED' | 'UNKNOWN'}`, { defaultValue: status })}
          </Tag>
        );
      },
    },
  ], [t]);

  if (usageQuery.isLoading && !data) {
    return <Spin />;
  }

  const summary = data?.summary;
  const intervalReset = formatCountdownDuration(summary?.interval?.resetAt, nowMs);
  const weeklyReset = formatCountdownDuration(summary?.weekly?.resetAt, nowMs);
  const hasSource = Boolean(data?.source && data.source !== 'NONE');
  const isCustomRegion = region === 'custom';
  const expiryDaysText = typeof data?.plan?.daysUntilExpiry === 'number'
    ? ` (${t('daysRemaining', { days: data.plan.daysUntilExpiry })})`
    : '';

  return (
    <Space direction="vertical" size="middle" style={{ width: '100%' }}>
      <Card
        size="small"
        title={(
          <Space wrap>
            <span>{t('title')}</span>
            {data?.plan?.tierName && <Tag color="blue">{data.plan.tierName}</Tag>}
            {data?.stale && <Tag color="warning">{t('staleBadge')}</Tag>}
            {hasSource && data && (
              <Tag>{t(`source.${data.source}`)}</Tag>
            )}
          </Space>
        )}
        extra={(
          <Space>
            <Button
              size="small"
              icon={<AwStrokeIcon name="refresh" />}
              loading={refreshMut.isPending}
              disabled={refreshBlocked}
              onClick={() => refreshMut.mutate()}
            >
              {t('refresh')}
            </Button>
            {isAdmin && (
              <Button
                size="small"
                loading={testMut.isPending}
                onClick={() => runAccessCommand('ADMIN', t('testConnection'), handleTestConnection)}
              >
                {t('testConnection')}
              </Button>
            )}
          </Space>
        )}
      >
        <Space direction="vertical" size="middle" style={{ width: '100%' }}>
          {data?.throttled && (
            <Alert type="info" showIcon message={t('throttledNotice')} />
          )}

          {errorBanner && (
            <Alert
              type={errorBanner.type}
              showIcon
              message={t(`states.${errorBanner.stateKey}.title`)}
              description={t(`states.${errorBanner.stateKey}.description`, { detail: errorBanner.detail ?? '' })}
            />
          )}

          {data?.plan && (
            <Space wrap size="middle">
              <Text strong>{data.plan.tierName || t('defaultTierName')}</Text>
              {data.plan.billingCycle && (
                <Tag>{t(`billingCycle.${data.plan.billingCycle === 'YEARLY' ? 'YEARLY' : 'MONTHLY'}`)}</Tag>
              )}
              {data.plan.expiresAt && (
                <Text type="secondary">
                  {t('expiresAt', { date: data.plan.expiresAt })}
                  {expiryDaysText}
                </Text>
              )}
            </Space>
          )}

          {summary && (
            <Row gutter={16}>
              <Col xs={24} md={12}>
                <Card size="small" title={t('intervalWindow')}>
                  <Space direction="vertical" size={6} style={{ width: '100%' }}>
                    {shouldShowWindowProgress(summary.interval) && (
                      <Progress
                        percent={resolveWindowUsedPercent(summary.interval)}
                        status={isWindowExhausted(summary.interval) ? 'exception' : 'active'}
                      />
                    )}
                    <Space style={{ width: '100%', justifyContent: 'space-between' }}>
                      <Text>{renderWindowSummaryText(summary.interval, t)}</Text>
                      {renderWindowRemainingText(summary.interval, t) && (
                        <Text type="secondary">{renderWindowRemainingText(summary.interval, t)}</Text>
                      )}
                    </Space>
                    {summary.interval?.resetAt && (
                      <Text type="secondary">
                        {intervalReset ? t('resetIn', { time: intervalReset }) : t('resetSoon')}
                      </Text>
                    )}
                  </Space>
                </Card>
              </Col>
              <Col xs={24} md={12}>
                <Card
                  size="small"
                  title={t('weeklyWindow')}
                  extra={summary.weekly?.status ? (
                    <Tag color={WEEKLY_STATUS_COLORS[summary.weekly.status] ?? 'default'}>
                      {t(`weeklyStatus.${summary.weekly.status as 'COUNTING' | 'EXHAUSTED' | 'UNLIMITED' | 'UNKNOWN'}`, { defaultValue: summary.weekly.status })}
                    </Tag>
                  ) : null}
                >
                  <Space direction="vertical" size={6} style={{ width: '100%' }}>
                    {shouldShowWindowProgress(summary.weekly) && (
                      <Progress
                        percent={resolveWindowUsedPercent(summary.weekly)}
                        status={summary.weekly?.status === 'EXHAUSTED' || isWindowExhausted(summary.weekly) ? 'exception' : 'active'}
                      />
                    )}
                    <Space style={{ width: '100%', justifyContent: 'space-between' }}>
                      <Text>{renderWindowSummaryText(summary.weekly, t)}</Text>
                      {renderWindowRemainingText(summary.weekly, t) && (
                        <Text type="secondary">{renderWindowRemainingText(summary.weekly, t)}</Text>
                      )}
                    </Space>
                    {summary.weekly?.resetAt && (
                      <Text type="secondary">
                        {weeklyReset ? t('resetIn', { time: weeklyReset }) : t('resetSoon')}
                      </Text>
                    )}
                  </Space>
                </Card>
              </Col>
            </Row>
          )}

          {data?.models && data.models.length > 0 && (
            <Table
              rowKey="modelName"
              size="small"
              pagination={false}
              columns={modelColumns}
              dataSource={data.models}
            />
          )}

          {data && (
            <Space wrap size="middle">
              <Text type="secondary">
                {t('metaLine', {
                  source: t(`source.${data.source}`),
                  host: data.endpointHost || '—',
                  keySource: t(`keySource.${data.keySource as 'PLAN_SETTING' | 'AI_SETTING' | 'SERVER_PROPERTY' | 'ENV_MINIMAX_API_KEY' | 'ENV_ANTHROPIC_AUTH_TOKEN' | 'NONE'}`, { defaultValue: data.keySource }),
                  keyMasked: data.keyMasked || '—',
                })}
              </Text>
              {data.fetchedAt && (
                <Text type="secondary">
                  {t('fetchedAt', { time: formatDateTime(new Date(data.fetchedAt)) })}
                </Text>
              )}
            </Space>
          )}
        </Space>
      </Card>

      <Card size="small" title={t('configTitle')}>
        {!isAdmin && (
          <Alert type="info" showIcon message={t('adminOnlyTest')} style={{ marginBottom: 16 }} />
        )}
        <Form form={form} layout="vertical" disabled={!isAdmin || saveMut.isPending}>
          <Row gutter={16}>
            <Col xs={24} md={8}>
              <Form.Item label={t('fields.enabled')} name="minimax_plan_enabled" valuePropName="checked">
                <Switch />
              </Form.Item>
            </Col>
            <Col xs={24} md={8}>
              <Form.Item label={t('fields.region')} name="minimax_plan_region">
                <Select
                  options={[
                    { value: 'cn', label: t('fields.regionOptions.cn') },
                    { value: 'global', label: t('fields.regionOptions.global') },
                    { value: 'custom', label: t('fields.regionOptions.custom') },
                  ]}
                />
              </Form.Item>
            </Col>
            <Col xs={24} md={8}>
              <Form.Item label={t('fields.usageSemantics')} name="minimax_plan_usage_semantics">
                <Select
                  options={[
                    { value: 'remaining', label: t('fields.usageSemanticsOptions.remaining') },
                    { value: 'consumed', label: t('fields.usageSemanticsOptions.consumed') },
                  ]}
                />
              </Form.Item>
            </Col>
          </Row>

          {isCustomRegion && (
            <Form.Item
              label={t('fields.remainsUrl')}
              name="minimax_plan_remains_url"
              rules={[
                {
                  validator: (_, value: string | undefined) => {
                    const trimmed = value?.trim() ?? '';
                    if (!trimmed || !isValidHttpUrl(trimmed)) {
                      return Promise.reject(new Error(t('fields.remainsUrlRequired')));
                    }
                    return Promise.resolve();
                  },
                },
              ]}
            >
              <Input placeholder={t('fields.remainsUrlPlaceholder')} />
            </Form.Item>
          )}

          <Form.Item
            label={t('fields.apiKey')}
            name="minimax_plan_api_key"
            extra={t('fields.apiKeyHint')}
          >
            <Input.Password placeholder={t('fields.apiKeyPlaceholder')} />
          </Form.Item>

          <Row gutter={16}>
            <Col xs={24} md={8}>
              <Form.Item label={t('fields.tier')} name="minimax_plan_tier">
                <Input placeholder={t('fields.tierPlaceholder')} maxLength={64} />
              </Form.Item>
            </Col>
            <Col xs={24} md={8}>
              <Form.Item label={t('fields.billingCycle')} name="minimax_plan_billing_cycle">
                <Select
                  options={[
                    { value: 'MONTHLY', label: t('billingCycle.MONTHLY') },
                    { value: 'YEARLY', label: t('billingCycle.YEARLY') },
                  ]}
                />
              </Form.Item>
            </Col>
            <Col xs={24} md={8}>
              <Form.Item
                label={t('fields.expiresAt')}
                name="minimax_plan_expires_at"
                rules={[
                  {
                    validator: (_, value: string | undefined) => {
                      const trimmed = value?.trim() ?? '';
                      if (!trimmed || /^\d{4}-\d{2}-\d{2}$/.test(trimmed)) {
                        return Promise.resolve();
                      }
                      return Promise.reject(new Error(t('fields.expiresAtInvalid')));
                    },
                  },
                ]}
              >
                <Input placeholder={t('fields.expiresAtPlaceholder')} />
              </Form.Item>
            </Col>
          </Row>

          <Form.Item
            label={t('fields.cacheTtl')}
            name="minimax_plan_cache_ttl_seconds"
            extra={t('fields.cacheTtlHint')}
          >
            <InputNumber min={15} max={600} style={{ width: 200 }} />
          </Form.Item>

          {isAdmin && (
            <Button
              type="primary"
              icon={<AwStrokeIcon name="check" />}
              loading={saveMut.isPending}
              onClick={() => runAccessCommand('ADMIN', t('saveConfig'), () => saveMut.mutate())}
            >
              {t('saveConfig')}
            </Button>
          )}
        </Form>
      </Card>
    </Space>
  );
}
