export type MiniMaxPlanState =
  | 'OK'
  | 'UNCONFIGURED'
  | 'DISABLED'
  | 'AUTH_FAILED'
  | 'UPSTREAM_ERROR'
  | 'NETWORK_ERROR';

export type MiniMaxPlanSource = 'LIVE' | 'CACHE' | 'MOCK' | 'NONE';

export type MiniMaxPlanErrorKind =
  | 'COOKIE_REQUIRED'
  | 'UNAUTHORIZED'
  | 'RATE_LIMITED'
  | 'HTTP_ERROR'
  | 'TIMEOUT'
  | 'NETWORK'
  | 'PARSE'
  | 'UPSTREAM_STATUS'
  | 'INVALID_CONFIG'
  | null;

export type MiniMaxWeeklyStatus = 'COUNTING' | 'EXHAUSTED' | 'UNLIMITED' | 'UNKNOWN';

export type MiniMaxPlanRegion = 'cn' | 'global' | 'custom';
export type MiniMaxUsageSemantics = 'remaining' | 'consumed';

export interface MiniMaxPlanInfoVO {
  tierName: string | null;
  billingCycle: 'MONTHLY' | 'YEARLY' | string | null;
  expiresAt: string | null;
  daysUntilExpiry: number | null;
}

export interface MiniMaxQuotaWindowVO {
  total: number | null;
  used: number | null;
  remaining: number | null;
  usedPercent: number | null;
  remainingPercent: number | null;
  startTime: number | null;
  endTime: number | null;
  remainsMs: number | null;
  resetAt: number | null;
  limited: boolean;
  status: MiniMaxWeeklyStatus | string | null;
}

export interface MiniMaxModelQuotaVO {
  modelName: string;
  interval: MiniMaxQuotaWindowVO | null;
  weekly: MiniMaxQuotaWindowVO | null;
}

export interface MiniMaxPlanUsageVO {
  state: MiniMaxPlanState;
  source: MiniMaxPlanSource;
  errorKind: MiniMaxPlanErrorKind;
  upstreamStatusCode: number | null;
  upstreamStatusMessage: string | null;
  httpStatus: number | null;
  region: MiniMaxPlanRegion | string | null;
  endpointHost: string | null;
  keyConfigured: boolean;
  keySource: string;
  keyMasked: string | null;
  usageSemantics: string;
  plan: MiniMaxPlanInfoVO | null;
  fetchedAt: number | null;
  cacheTtlSeconds: number | null;
  nextRefreshAllowedAt: number | null;
  stale: boolean;
  throttled: boolean;
  summary: MiniMaxModelQuotaVO | null;
  models: MiniMaxModelQuotaVO[];
}

export interface MiniMaxPlanTestRequest {
  region?: string;
  remainsUrl?: string;
  apiKey?: string;
  usageSemantics?: string;
}
