import { useQuery } from '@tanstack/react-query';
import { riskService } from '@/services/riskService';

export const riskScoreKeys = {
  all: (organizationId: string | null) => ['risk-score', organizationId] as const,
  detail: (organizationId: string | null, cloudConnectionId: string | null = null) =>
    ['risk-score', organizationId, cloudConnectionId] as const,
};

export function useRiskScore(
  organizationId: string | null,
  cloudConnectionId: string | null = null,
  enabled = true,
) {
  return useQuery({
    queryKey: riskScoreKeys.detail(organizationId, cloudConnectionId),
    queryFn: () => riskService.getRiskScore(organizationId!, cloudConnectionId),
    enabled: Boolean(organizationId && enabled),
  });
}
