import { useQuery } from '@tanstack/react-query';
import { findingsService } from '@/services/findingsService';
import type { CloudFindingResponse } from '@/types/findings';

export interface ResourceRiskFindingsResult {
  findings: CloudFindingResponse[];
  openTotalCount: number;
  acknowledgedTotalCount: number;
  isPartial: boolean;
}

export const resourceRiskKeys = {
  all: (organizationId: string | null) => ['resource-risk-findings', organizationId] as const,
  detail: (
    organizationId: string | null,
    resourceId: string | null,
    cloudConnectionId: string | null = null,
  ) => ['resource-risk-findings', organizationId, resourceId, cloudConnectionId ?? 'ALL'] as const,
};

export function useResourceRiskFindings(
  organizationId: string | null,
  resourceId: string | null,
  cloudConnectionId: string | null = null,
  enabled = true,
) {
  return useQuery<ResourceRiskFindingsResult>({
    queryKey: resourceRiskKeys.detail(organizationId, resourceId, cloudConnectionId),
    queryFn: async () => {
      const [openPage, ackPage] = await Promise.all([
        findingsService.getFindings(organizationId!, {
          resourceId: resourceId!,
          cloudConnectionId: cloudConnectionId || undefined,
          status: 'OPEN',
          page: 0,
          size: 100,
          sortBy: 'severity',
          direction: 'desc',
        }),
        findingsService.getFindings(organizationId!, {
          resourceId: resourceId!,
          cloudConnectionId: cloudConnectionId || undefined,
          status: 'ACKNOWLEDGED',
          page: 0,
          size: 100,
          sortBy: 'severity',
          direction: 'desc',
        }),
      ]);

      const findings = [...openPage.content, ...ackPage.content];
      const openTotalCount = openPage.totalElements ?? openPage.content.length;
      const acknowledgedTotalCount = ackPage.totalElements ?? ackPage.content.length;
      const isPartial =
        Boolean(openPage.hasNext) ||
        Boolean(ackPage.hasNext) ||
        openTotalCount > openPage.content.length ||
        acknowledgedTotalCount > ackPage.content.length;

      return {
        findings,
        openTotalCount,
        acknowledgedTotalCount,
        isPartial,
      };
    },
    enabled: Boolean(organizationId && resourceId && enabled),
  });
}
