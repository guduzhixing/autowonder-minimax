import { Button, Card, Progress, Space, Tag, Typography } from 'antd';
import { Link } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { formatNumber } from '@/shared/i18n/format';
import { useMiniMaxPlanUsage } from './hooks';
import type { MiniMaxQuotaWindowVO } from './types';
import {
  formatCountdownDuration,
  formatPercentValue,
  resolveWindowDisplay,
  resolveWindowUsedPercent,
  shouldShowWindowProgress,
} from './utils';

const { Text } = Typography;

export interface MiniMaxPlanCardProps {
  hideWhenDisabled?: boolean;
  showSetupWhenUnconfigured?: boolean;
}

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

export function MiniMaxPlanCard({
  hideWhenDisabled = true,
  showSetupWhenUnconfigured = true,
}: MiniMaxPlanCardProps) {
  const { t } = useTranslation('minimaxPlan');
  const { data, isLoading, isError } = useMiniMaxPlanUsage(true);

  if (isLoading || isError || !data) {
    return null;
  }

  if (data.state === 'DISABLED' && hideWhenDisabled) {
    return null;
  }

  if (data.state === 'UNCONFIGURED') {
    if (!showSetupWhenUnconfigured) return null;
    return (
      <Card
        size="small"
        data-testid="minimax-plan-card"
        title={t('cardTitle')}
        extra={<Link to="/settings/ai?tab=minimax">{t('configureNow')}</Link>}
      >
        <Text type="secondary">{t('states.UNCONFIGURED.title')}</Text>
      </Card>
    );
  }

  const summary = data.summary;
  const resetText = formatCountdownDuration(summary?.interval?.resetAt, Date.now());
  const hasErrorState = data.state !== 'OK' && !data.stale;

  return (
    <Card
      size="small"
      data-testid="minimax-plan-card"
      title={(
        <Space size="small" wrap>
          <span>{t('cardTitle')}</span>
          <Tag color="blue">{data.plan?.tierName || t('defaultTierName')}</Tag>
          {data.stale && <Tag color="warning">{t('staleBadge')}</Tag>}
          {hasErrorState && <Tag color="error">{data.errorKind || data.state}</Tag>}
        </Space>
      )}
      extra={(
        <Link to="/settings/ai?tab=minimax">
          <Button type="link" size="small" style={{ padding: 0 }}>
            {t('manageLink')}
          </Button>
        </Link>
      )}
    >
      {summary ? (
        <Space direction="vertical" size={6} style={{ width: '100%' }}>
          <div>
            <Space style={{ width: '100%', justifyContent: 'space-between' }}>
              <Text>{t('intervalWindow')}</Text>
              <Space size={6}>
                <Text type="secondary">{renderWindowSummaryText(summary.interval, t)}</Text>
                {resetText && <Text type="secondary">{t('resetIn', { time: resetText })}</Text>}
              </Space>
            </Space>
            {shouldShowWindowProgress(summary.interval) && (
              <Progress percent={resolveWindowUsedPercent(summary.interval)} size="small" />
            )}
          </div>

          {summary.weekly && (
            <div>
              <Space style={{ width: '100%', justifyContent: 'space-between' }}>
                <Text>{t('weeklyWindow')}</Text>
                <Text type="secondary">{renderWindowSummaryText(summary.weekly, t)}</Text>
              </Space>
              {shouldShowWindowProgress(summary.weekly) && (
                <Progress percent={resolveWindowUsedPercent(summary.weekly)} size="small" />
              )}
            </div>
          )}
        </Space>
      ) : (
        <Text type="secondary">{t(`states.${data.state === 'AUTH_FAILED' ? 'UNAUTHORIZED' : 'UPSTREAM_ERROR'}.title`)}</Text>
      )}
    </Card>
  );
}
