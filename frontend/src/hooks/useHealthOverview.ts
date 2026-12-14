import { useQuery } from '@tanstack/react-query';
import { healthService } from '@/services/healthService';
import type { HealthTrendRange } from '@/types/health';

export const healthKeys = {
  all: (organizationId: string | null) => ['health-overview', organizationId] as const,
  detail: (organizationId: string | null, cloudConnectionId: string | null = null) =>
    ['health-overview', organizationId, cloudConnectionId] as const,
  trends: (
    organizationId: string | null,
    cloudConnectionId: string | null = null,
    range: HealthTrendRange = '30d',
  ) => ['health-overview', organizationId, 'trends', cloudConnectionId, range] as const,
};

export function useHealthOverview(
  organizationId: string | null,
  cloudConnectionId: string | null = null,
  enabled = true,
) {
  return useQuery({
    queryKey: healthKeys.detail(organizationId, cloudConnectionId),
    queryFn: () => healthService.getHealthOverview(organizationId!, cloudConnectionId),
    enabled: Boolean(organizationId && enabled),
  });
}

export function useHealthTrends(
  organizationId: string | null,
  cloudConnectionId: string | null = null,
  range: HealthTrendRange = '30d',
  enabled = true,
) {
  return useQuery({
    queryKey: healthKeys.trends(organizationId, cloudConnectionId, range),
    queryFn: () => healthService.getHealthTrends(organizationId!, cloudConnectionId, range),
    enabled: Boolean(organizationId && enabled),
  });
}
