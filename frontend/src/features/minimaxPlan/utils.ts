import { formatNumber } from '@/shared/i18n/format';
import type { MiniMaxPlanUsageVO, MiniMaxQuotaWindowVO } from './types';

export function formatCountdownDuration(resetAt: number | null | undefined, nowMs: number): string | null {
  if (!resetAt || resetAt <= nowMs) return null;
  const totalSeconds = Math.floor((resetAt - nowMs) / 1000);
  if (totalSeconds <= 0) return null;
  const days = Math.floor(totalSeconds / 86400);
  const hours = Math.floor((totalSeconds % 86400) / 3600);
  const minutes = Math.floor((totalSeconds % 3600) / 60);
  const seconds = totalSeconds % 60;
  if (days > 0) return `${days}d ${hours}h`;
  if (hours > 0) return `${hours}h ${minutes}m`;
  if (minutes > 0) return `${minutes}m ${seconds}s`;
  return `${seconds}s`;
}

function clampPercent(value: number): number {
  return Math.min(100, Math.max(0, value));
}

function isFiniteNumber(value: unknown): value is number {
  return typeof value === 'number' && Number.isFinite(value);
}

/**
 * M Plan Scale (月度会员) 只暴露百分比配额：total 为 null/0，但 usedPercent /
 * remainingPercent 有值。此时不能按「不限额」展示，而要展示百分比。
 */
export function isPercentOnlyWindow(window?: MiniMaxQuotaWindowVO | null): boolean {
  if (!window) return false;
  if (isFiniteNumber(window.total) && window.total > 0) return false;
  return isFiniteNumber(window.usedPercent) || isFiniteNumber(window.remainingPercent);
}

export function resolveWindowUsedPercent(window?: MiniMaxQuotaWindowVO | null): number {
  if (!window) return 0;
  if (isFiniteNumber(window.usedPercent)) {
    return clampPercent(window.usedPercent);
  }
  if (isFiniteNumber(window.remainingPercent)) {
    return clampPercent(100 - window.remainingPercent);
  }
  if (window.total && window.total > 0 && window.used != null) {
    return clampPercent(Math.round((window.used * 1000) / window.total) / 10);
  }
  return 0;
}

export function resolveWindowRemainingPercent(window?: MiniMaxQuotaWindowVO | null): number {
  if (!window) return 0;
  if (isFiniteNumber(window.remainingPercent)) {
    return clampPercent(window.remainingPercent);
  }
  if (isFiniteNumber(window.usedPercent)) {
    return clampPercent(100 - window.usedPercent);
  }
  if (window.total && window.total > 0 && window.remaining != null) {
    return clampPercent(Math.round((window.remaining * 1000) / window.total) / 10);
  }
  return 0;
}

/** 百分比配额展示用，最多保留一位小数，整数不带小数位。 */
export function formatPercentValue(value: number): string {
  return formatNumber(Math.round(value * 10) / 10, { maximumFractionDigits: 1 });
}

export type MiniMaxWindowDisplay =
  | { kind: 'percent'; usedPercent: number; remainingPercent: number }
  | { kind: 'count'; used: number; total: number; remaining: number | null }
  | { kind: 'unlimited' };

export function resolveWindowDisplay(window?: MiniMaxQuotaWindowVO | null): MiniMaxWindowDisplay {
  if (!window) return { kind: 'unlimited' };
  if (isPercentOnlyWindow(window)) {
    return {
      kind: 'percent',
      usedPercent: resolveWindowUsedPercent(window),
      remainingPercent: resolveWindowRemainingPercent(window),
    };
  }
  if (window.limited && isFiniteNumber(window.total) && window.total > 0) {
    return {
      kind: 'count',
      used: window.used ?? 0,
      total: window.total,
      remaining: isFiniteNumber(window.remaining) ? window.remaining : null,
    };
  }
  return { kind: 'unlimited' };
}

/** 进度条只在有可度量的配额（次数或百分比）时渲染。 */
export function shouldShowWindowProgress(window?: MiniMaxQuotaWindowVO | null): boolean {
  return resolveWindowDisplay(window).kind !== 'unlimited';
}

export function isWindowExhausted(window?: MiniMaxQuotaWindowVO | null): boolean {
  if (!window) return false;
  if (isPercentOnlyWindow(window)) {
    return resolveWindowRemainingPercent(window) <= 0;
  }
  return window.limited && window.remaining === 0;
}

export function resolvePlanErrorBanner(data: MiniMaxPlanUsageVO): {
  type: 'info' | 'warning' | 'error';
  stateKey: 'UNCONFIGURED' | 'DISABLED' | 'COOKIE_REQUIRED' | 'UNAUTHORIZED' | 'RATE_LIMITED' | 'UPSTREAM_ERROR' | 'NETWORK_ERROR';
  detail?: string;
} | null {
  if (data.state === 'OK') return null;
  if (data.state === 'UNCONFIGURED') {
    return { type: 'info', stateKey: 'UNCONFIGURED' };
  }
  if (data.state === 'DISABLED') {
    return { type: 'info', stateKey: 'DISABLED' };
  }
  if (data.state === 'AUTH_FAILED') {
    if (data.errorKind === 'COOKIE_REQUIRED') {
      return { type: 'error', stateKey: 'COOKIE_REQUIRED' };
    }
    return { type: 'error', stateKey: 'UNAUTHORIZED' };
  }
  if (data.state === 'UPSTREAM_ERROR') {
    if (data.errorKind === 'RATE_LIMITED') {
      return { type: 'warning', stateKey: 'RATE_LIMITED' };
    }
    const detail = data.upstreamStatusMessage || data.errorKind || (data.httpStatus ? `HTTP ${data.httpStatus}` : 'unknown');
    return { type: 'error', stateKey: 'UPSTREAM_ERROR', detail };
  }
  return {
    type: 'error',
    stateKey: 'NETWORK_ERROR',
    detail: data.errorKind ?? undefined,
  };
}
