import { apiClient } from '@/lib/apiClient';
import type { GraphWithEdgesResponse, LifecycleStatus } from '@/services/inventoryService';

export interface TopologyQueryParams {
  cloudConnectionId?: string;
  lifecycleStatus?: LifecycleStatus;
  limit?: number;
}

export const topologyService = {
  async getResourceGraph(
    organizationId: string,
    params: TopologyQueryParams = {},
  ): Promise<GraphWithEdgesResponse> {
    const cleanParams: Record<string, string | number> = {
      limit: params.limit ?? 500,
    };
    if (params.cloudConnectionId) cleanParams.cloudConnectionId = params.cloudConnectionId;
    if (params.lifecycleStatus) cleanParams.lifecycleStatus = params.lifecycleStatus;

    const { data } = await apiClient.get<GraphWithEdgesResponse>(
      `/organizations/${organizationId}/resources/graph`,
      { params: cleanParams },
    );
    return data;
  },
};
