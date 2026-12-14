import { apiClient } from '@/lib/apiClient';
import type {
  CloudHealthOverviewResponse,
  CloudHealthTrendsResponse,
  HealthTrendRange,
} from '@/types/health';

export type {
  CloudHealthOverviewResponse,
  CloudHealthTrendPoint,
  CloudHealthTrendsResponse,
  HealthTrendRange,
} from '@/types/health';

export const healthService = {
  async getHealthOverview(
    organizationId: string,
    cloudConnectionId?: string | null,
  ): Promise<CloudHealthOverviewResponse> {
    const trimmedConnId = cloudConnectionId?.trim();
    const { data } = await apiClient.get<CloudHealthOverviewResponse>(
      `/organizations/${organizationId}/health`,
      trimmedConnId ? { params: { cloudConnectionId: trimmedConnId } } : undefined,
    );
    return data;
  },

  async getHealthTrends(
    organizationId: string,
    cloudConnectionId?: string | null,
    range: HealthTrendRange = '30d',
  ): Promise<CloudHealthTrendsResponse> {
    const trimmedConnId = cloudConnectionId?.trim();
    const params: Record<string, string> = { range };
    if (trimmedConnId) {
      params.cloudConnectionId = trimmedConnId;
    }
    const { data } = await apiClient.get<CloudHealthTrendsResponse>(
      `/organizations/${organizationId}/health/trends`,
      { params },
    );
    return data;
  },
};
