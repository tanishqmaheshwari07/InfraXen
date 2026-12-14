import { apiClient } from '@/lib/apiClient';
import type { CloudRiskScoreResponse } from '@/types/risk';

export type {
  CloudRiskScoreResponse,
  ConnectionRiskSummary,
  RiskCategoryBreakdown,
  RiskDriverItem,
  RiskLevel,
  RiskSeverityBreakdown,
} from '@/types/risk';

export const riskService = {
  async getRiskScore(
    organizationId: string,
    cloudConnectionId?: string | null,
  ): Promise<CloudRiskScoreResponse> {
    const trimmedConnId = cloudConnectionId?.trim();
    const { data } = await apiClient.get<CloudRiskScoreResponse>(
      `/organizations/${organizationId}/risk-score`,
      trimmedConnId ? { params: { cloudConnectionId: trimmedConnId } } : undefined,
    );
    return data;
  },
};
