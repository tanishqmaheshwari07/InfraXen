import { useQuery } from '@tanstack/react-query';
import { remediationService } from '@/services/remediationService';

export const remediationKeys = {
  all: (organizationId: string | null) => ['remediation', organizationId] as const,
  recommendation: (organizationId: string | null, findingId: string | null) =>
    ['remediation', organizationId, findingId, 'recommendation'] as const,
  plan: (organizationId: string | null, findingId: string | null) =>
    ['remediation', organizationId, findingId, 'plan'] as const,
  impact: (organizationId: string | null, findingId: string | null, maxDepth = 2) =>
    ['remediation', organizationId, findingId, 'impact', maxDepth] as const,
};

export function useFindingRemediation(
  organizationId: string | null,
  findingId: string | null,
  enabled = true,
) {
  return useQuery({
    queryKey: remediationKeys.recommendation(organizationId, findingId),
    queryFn: () => remediationService.getRecommendation(organizationId!, findingId!),
    enabled: Boolean(organizationId && findingId && enabled),
  });
}

export function useFindingRemediationPlan(
  organizationId: string | null,
  findingId: string | null,
  enabled = true,
) {
  return useQuery({
    queryKey: remediationKeys.plan(organizationId, findingId),
    queryFn: () => remediationService.getPlan(organizationId!, findingId!),
    enabled: Boolean(organizationId && findingId && enabled),
  });
}

export function useFindingRemediationImpact(
  organizationId: string | null,
  findingId: string | null,
  maxDepth = 2,
  enabled = true,
) {
  return useQuery({
    queryKey: remediationKeys.impact(organizationId, findingId, maxDepth),
    queryFn: () => remediationService.getImpact(organizationId!, findingId!, maxDepth),
    enabled: Boolean(organizationId && findingId && enabled),
  });
}
