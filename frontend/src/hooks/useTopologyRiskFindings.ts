import { useQuery } from '@tanstack/react-query';
import { findingsService } from '@/services/findingsService';
import type { CloudFindingResponse } from '@/types/findings';

export interface TopologyRiskFindingsResult {
  findings: CloudFindingResponse[];
  loadedCount: number;
  totalCount: number;
  isPartial: boolean;
}

export const topologyRiskKeys = {
  all: (organizationId: string | null) => ['topology-risk-findings', organizationId] as const,
  scoped: (organizationId: string | null, cloudConnectionId: string | null = null) =>
    ['topology-risk-findings', organizationId, cloudConnectionId ?? 'ALL'] as const,
};

export function useTopologyRiskFindings(
  organizationId: string | null,
  cloudConnectionId: string | null = null,
  enabled = true,
) {
  return useQuery<TopologyRiskFindingsResult>({
    queryKey: topologyRiskKeys.scoped(organizationId, cloudConnectionId),
    queryFn: async () => {
      const [openPage, ackPage] = await Promise.all([
        findingsService.getFindings(organizationId!, {
          cloudConnectionId: cloudConnectionId || undefined,
          status: 'OPEN',
          page: 0,
          size: 100,
          sortBy: 'severity',
          direction: 'desc',
        }),
        findingsService.getFindings(organizationId!, {
          cloudConnectionId: cloudConnectionId || undefined,
          status: 'ACKNOWLEDGED',
          page: 0,
          size: 100,
          sortBy: 'severity',
          direction: 'desc',
        }),
      ]);
      const findings = [...openPage.content, ...ackPage.content];
      const openTotal = openPage.totalElements ?? openPage.content.length;
      const ackTotal = ackPage.totalElements ?? ackPage.content.length;
      const totalCount = openTotal + ackTotal;
      const isPartial =
        Boolean(openPage.hasNext) ||
        Boolean(ackPage.hasNext) ||
        openTotal > openPage.content.length ||
        ackTotal > ackPage.content.length;

      return {
        findings,
        loadedCount: findings.length,
        totalCount,
        isPartial,
      };
    },
    enabled: Boolean(organizationId && enabled),
  });
}
