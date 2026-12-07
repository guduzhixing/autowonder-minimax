import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { getMiniMaxPlanUsage, testMiniMaxPlanConnection } from './api';
import type { MiniMaxPlanTestRequest } from './types';

export const MINIMAX_PLAN_QUERY_KEY = ['minimax-plan-usage'] as const;

export function useMiniMaxPlanUsage(enabled = true) {
  return useQuery({
    queryKey: MINIMAX_PLAN_QUERY_KEY,
    queryFn: () => getMiniMaxPlanUsage(false),
    enabled,
    retry: false,
  });
}

export function useRefreshMiniMaxPlanUsage() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: () => getMiniMaxPlanUsage(true),
    onSuccess: (data) => {
      queryClient.setQueryData(MINIMAX_PLAN_QUERY_KEY, data);
    },
  });
}

export function useTestMiniMaxPlanConnection() {
  return useMutation({
    mutationFn: (body: MiniMaxPlanTestRequest) => testMiniMaxPlanConnection(body),
  });
}
