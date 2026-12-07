import { apiClient } from '@/shared/api/client';
import type { ModelProviderPresetVO } from './types';

export async function listModelProviders(): Promise<ModelProviderPresetVO[]> {
  const resp = await apiClient.get<ModelProviderPresetVO[]>('/api/model-providers');
  return resp.data;
}
