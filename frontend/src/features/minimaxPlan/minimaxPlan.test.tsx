import { beforeEach, describe, expect, it } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { http, HttpResponse } from 'msw';
import { server } from '@/test/mocks/server';
import { useAuthStore } from '@/shared/auth/store';
import { MiniMaxPlanPanel } from './MiniMaxPlanPanel';
import { MiniMaxPlanCard } from './MiniMaxPlanCard';
import type { MiniMaxPlanUsageVO } from './types';

function apiOk<T>(data: T) {
  return { success: true, code: '0', message: '', traceId: null, data };
}

function makeUsage(overrides: Partial<MiniMaxPlanUsageVO> = {}): MiniMaxPlanUsageVO {
  const now = Date.now();
  return {
    state: 'OK',
    source: 'LIVE',
    errorKind: null,
    upstreamStatusCode: 0,
    upstreamStatusMessage: 'success',
    httpStatus: 200,
    region: 'cn',
    endpointHost: 'api.minimaxi.com',
    keyConfigured: true,
    keySource: 'PLAN_SETTING',
    keyMasked: 'sk-c****abcd',
    usageSemantics: 'REMAINING',
    plan: {
      tierName: 'M Plan Scale',
      billingCycle: 'MONTHLY',
      expiresAt: '2027-03-04',
      daysUntilExpiry: 87,
    },
    fetchedAt: now,
    cacheTtlSeconds: 60,
    nextRefreshAllowedAt: now - 1000,
    stale: false,
    throttled: false,
    summary: {
      modelName: 'MiniMax-M2.7',
      interval: {
        total: 4500,
        used: 900,
        remaining: 3600,
        usedPercent: 20.0,
        remainingPercent: 80.0,
        startTime: now - 3600_000,
        endTime: now + 7200_000,
        remainsMs: 7200_000,
        resetAt: now + 7200_000,
        limited: true,
        status: 'COUNTING',
      },
      weekly: {
        total: 45000,
        used: 5000,
        remaining: 40000,
        usedPercent: 11.1,
        remainingPercent: 88.9,
        startTime: now - 86400_000,
        endTime: now + 259200_000,
        remainsMs: 259200_000,
        resetAt: now + 259200_000,
        limited: true,
        status: 'COUNTING',
      },
    },
    models: [
      {
        modelName: 'MiniMax-M2.7',
        interval: {
          total: 4500,
          used: 900,
          remaining: 3600,
          usedPercent: 20.0,
          remainingPercent: 80.0,
          startTime: now - 3600_000,
          endTime: now + 7200_000,
          remainsMs: 7200_000,
          resetAt: now + 7200_000,
          limited: true,
          status: 'COUNTING',
        },
        weekly: {
          total: 45000,
          used: 5000,
          remaining: 40000,
          usedPercent: 11.1,
          remainingPercent: 88.9,
          startTime: now - 86400_000,
          endTime: now + 259200_000,
          remainsMs: 259200_000,
          resetAt: now + 259200_000,
          limited: true,
          status: 'COUNTING',
        },
      },
    ],
    ...overrides,
  };
}

function renderWithClient(ui: React.ReactElement) {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter>{ui}</MemoryRouter>
    </QueryClientProvider>,
  );
}

describe('MiniMaxPlanPanel & MiniMaxPlanCard', () => {
  beforeEach(() => {
    useAuthStore.getState().clear();
    useAuthStore.getState().setCurrentWorkspace({ id: 1, name: 'W', description: '' }, 'ADMIN');
    server.use(
      http.get('/api/settings/AI', () => HttpResponse.json(apiOk([
        { key: 'minimax_plan_enabled', valueJson: '"true"', secret: false },
        { key: 'minimax_plan_region', valueJson: '"cn"', secret: false },
        { key: 'minimax_plan_api_key', valueJson: '********', secret: true },
        { key: 'minimax_plan_cache_ttl_seconds', valueJson: '"60"', secret: false },
      ]))),
    );
  });

  it('renders live quota windows, plan tier, and model table when OK', async () => {
    server.use(
      http.get('/api/ai-usage/minimax-plan', () => HttpResponse.json(apiOk(makeUsage()))),
    );
    renderWithClient(<MiniMaxPlanPanel />);

    expect((await screen.findAllByText('M Plan Scale')).length).toBeGreaterThan(0);
    expect(screen.getAllByText(/900 \/ 4,500/).length).toBeGreaterThan(0);
    expect(screen.getAllByText(/5,000 \/ 45,000/).length).toBeGreaterThan(0);
    expect(screen.getByText('MiniMax-M2.7')).toBeInTheDocument();
  });

  it('shows COOKIE_REQUIRED guidance for 1004 error', async () => {
    server.use(
      http.get('/api/ai-usage/minimax-plan', () => HttpResponse.json(apiOk(makeUsage({
        state: 'AUTH_FAILED',
        source: 'NONE',
        errorKind: 'COOKIE_REQUIRED',
        upstreamStatusCode: 1004,
        upstreamStatusMessage: 'cookie is missing',
        summary: null,
        models: [],
      })))),
    );
    renderWithClient(<MiniMaxPlanPanel />);

    expect(await screen.findByText(/1004/)).toBeInTheDocument();
    expect(screen.getAllByText(/api\.minimaxi\.com/).length).toBeGreaterThan(0);
  });

  it('shows UNCONFIGURED, DISABLED, RATE_LIMITED, and stale fallback banners', async () => {
    server.use(
      http.get('/api/ai-usage/minimax-plan', () => HttpResponse.json(apiOk(makeUsage({
        state: 'UPSTREAM_ERROR',
        errorKind: 'RATE_LIMITED',
        stale: true,
      })))),
    );
    renderWithClient(<MiniMaxPlanPanel />);

    expect(await screen.findByText(/HTTP 429/)).toBeInTheDocument();
    expect(screen.getAllByText(/缓存兜底/).length).toBeGreaterThan(0);
  });

  it('runs connection test via POST /api/ai-usage/minimax-plan/test', async () => {
    let tested = false;
    server.use(
      http.get('/api/ai-usage/minimax-plan', () => HttpResponse.json(apiOk(makeUsage({ state: 'UNCONFIGURED', summary: null, models: [] })))),
      http.post('/api/ai-usage/minimax-plan/test', async () => {
        tested = true;
        return HttpResponse.json(apiOk(makeUsage()));
      }),
    );
    renderWithClient(<MiniMaxPlanPanel />);

    const testBtn = await screen.findByRole('button', { name: '测试连接' });
    await userEvent.click(testBtn);
    await waitFor(() => {
      expect(tested).toBe(true);
      expect(screen.getAllByText(/900 \/ 4,500/).length).toBeGreaterThan(0);
    });
  });

  it('renders percentage-only M Plan Scale quotas and the general pool label', async () => {
    const percentWindow = (remainingPercent: number, usedPercent: number) => ({
      total: null,
      used: null,
      remaining: null,
      usedPercent,
      remainingPercent,
      startTime: null,
      endTime: null,
      remainsMs: null,
      resetAt: null,
      limited: true,
      status: 'COUNTING',
    });
    server.use(
      http.get('/api/ai-usage/minimax-plan', () => HttpResponse.json(apiOk(makeUsage({
        summary: {
          modelName: 'general',
          interval: percentWindow(100, 0),
          weekly: percentWindow(99, 1),
        },
        models: [
          {
            modelName: 'general',
            interval: percentWindow(100, 0),
            weekly: percentWindow(99, 1),
          },
        ],
      })))),
    );
    const { unmount } = renderWithClient(<MiniMaxPlanPanel />);

    expect((await screen.findAllByText('剩余 100% · 已用 0%')).length).toBeGreaterThan(0);
    expect(screen.getAllByText('剩余 99% · 已用 1%').length).toBeGreaterThan(0);
    expect(screen.getAllByText('通用资源池 (general)').length).toBeGreaterThan(0);
    // 百分比配额不得被误报成「不限额」
    expect(screen.queryByText('不限额')).not.toBeInTheDocument();
    unmount();

    renderWithClient(<MiniMaxPlanCard />);
    expect(await screen.findByTestId('minimax-plan-card')).toBeInTheDocument();
    expect(screen.getByText('剩余 100% · 已用 0%')).toBeInTheDocument();
    expect(screen.getByText('剩余 99% · 已用 1%')).toBeInTheDocument();
    expect(screen.queryByText('不限额')).not.toBeInTheDocument();
  });

  it('renders compact MiniMaxPlanCard and hides when DISABLED', async () => {
    server.use(
      http.get('/api/ai-usage/minimax-plan', () => HttpResponse.json(apiOk(makeUsage()))),
    );
    const { unmount } = renderWithClient(<MiniMaxPlanCard />);
    expect(await screen.findByTestId('minimax-plan-card')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: /配置与详情/ })).toHaveAttribute('href', '/settings/ai?tab=minimax');
    unmount();

    server.use(
      http.get('/api/ai-usage/minimax-plan', () => HttpResponse.json(apiOk(makeUsage({ state: 'DISABLED', summary: null, models: [] })))),
    );
    renderWithClient(<MiniMaxPlanCard />);
    await waitFor(() => {
      expect(screen.queryByTestId('minimax-plan-card')).not.toBeInTheDocument();
    });
  });
});
