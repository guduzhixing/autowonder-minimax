import { apiClient } from '@/shared/api/client';
import type { MiniMaxPlanTestRequest, MiniMaxPlanUsageVO } from './types';

export async function getMiniMaxPlanUsage(refresh = false): Promise<MiniMaxPlanUsageVO> {
  const resp = await apiClient.get<MiniMaxPlanUsageVO>('/api/ai-usage/minimax-plan', {
    params: { refresh },
  });
  return resp.data;
}

export async function testMiniMaxPlanConnection(body: MiniMaxPlanTestRequest): Promise<MiniMaxPlanUsageVO> {
  const resp = await apiClient.post<MiniMaxPlanUsageVO>('/api/ai-usage/minimax-plan/test', body);
  return resp.data;
}
