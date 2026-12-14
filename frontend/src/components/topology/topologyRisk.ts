import type { CloudFindingResponse, CloudFindingSeverity } from '@/types/findings';

export const TOPOLOGY_RISK_SEVERITIES: CloudFindingSeverity[] = [
  'CRITICAL',
  'HIGH',
  'MEDIUM',
  'LOW',
  'INFO',
];

const SEVERITY_RANK: Record<CloudFindingSeverity, number> = {
  CRITICAL: 5,
  HIGH: 4,
  MEDIUM: 3,
  LOW: 2,
  INFO: 1,
};

export interface NodeRiskSummary {
  resourceId: string;
  highestSeverity: CloudFindingSeverity;
  activeFindingCount: number;
  findings: CloudFindingResponse[];
}

export type TopologyRiskOverlayState = 'loading' | 'unavailable' | 'ready';

export function buildNodeRiskMap(
  findings: CloudFindingResponse[],
): Map<string, NodeRiskSummary> {
  const grouped = new Map<string, CloudFindingResponse[]>();

  for (const finding of findings) {
    if (!finding || !finding.resourceId || finding.status === 'RESOLVED') {
      continue;
    }
    const existing = grouped.get(finding.resourceId) ?? [];
    existing.push(finding);
    grouped.set(finding.resourceId, existing);
  }

  const result = new Map<string, NodeRiskSummary>();
  for (const [resourceId, items] of grouped.entries()) {
    const sorted = [...items].sort((a, b) => {
      const rankDiff = (SEVERITY_RANK[b.severity] ?? 0) - (SEVERITY_RANK[a.severity] ?? 0);
      if (rankDiff !== 0) return rankDiff;
      if (a.status !== b.status) {
        return a.status === 'OPEN' ? -1 : 1;
      }
      return b.lastDetectedAt.localeCompare(a.lastDetectedAt);
    });

    result.set(resourceId, {
      resourceId,
      highestSeverity: sorted[0].severity,
      activeFindingCount: sorted.length,
      findings: sorted,
    });
  }

  return result;
}
