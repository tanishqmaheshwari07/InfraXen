import { apiClient } from '@/lib/apiClient';
import type {
  RemediationImpactResponse,
  RemediationPlanResponse,
  RemediationRecommendationResponse,
} from '@/types/remediation';

export const remediationService = {
  async getRecommendation(
    organizationId: string,
    findingId: string,
  ): Promise<RemediationRecommendationResponse> {
    const { data } = await apiClient.get<RemediationRecommendationResponse>(
      `/organizations/${organizationId}/findings/${findingId}/remediation`,
    );
    return data;
  },

  async getPlan(
    organizationId: string,
    findingId: string,
  ): Promise<RemediationPlanResponse> {
    const { data } = await apiClient.get<RemediationPlanResponse>(
      `/organizations/${organizationId}/findings/${findingId}/remediation-plan`,
    );
    return data;
  },

  async getImpact(
    organizationId: string,
    findingId: string,
    maxDepth = 2,
  ): Promise<RemediationImpactResponse> {
    const { data } = await apiClient.get<RemediationImpactResponse>(
      `/organizations/${organizationId}/findings/${findingId}/remediation-impact`,
      { params: { maxDepth } },
    );
    return data;
  },
};
