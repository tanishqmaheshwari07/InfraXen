import { apiClient } from '@/lib/apiClient';
import type { LifecycleStatus } from '@/services/inventoryService';

export interface GraphValidationFinding {
  findingType: string;
  severity: string;
  sourceResourceId: string | null;
  targetResourceId: string | null;
  relationshipType: string | null;
  message: string;
}

export interface GraphValidationResponse {
  organizationId: string;
  cloudConnectionId: string | null;
  lifecycleStatus: string;
  totalNodesEvaluated: number;
  totalRelationshipsEvaluated: number;
  totalFindings: number;
  countsByFindingType: Record<string, number>;
  countsBySeverity: Record<string, number>;
  findings: GraphValidationFinding[];
}

export interface ValidateGraphParams {
  cloudConnectionId?: string;
  lifecycleStatus?: LifecycleStatus;
}

export const validationService = {
  async validateGraph(
    organizationId: string,
    params: ValidateGraphParams = {},
  ): Promise<GraphValidationResponse> {
    const cleanParams: Record<string, string> = {};
    if (params.cloudConnectionId) cleanParams.cloudConnectionId = params.cloudConnectionId;
    if (params.lifecycleStatus) cleanParams.lifecycleStatus = params.lifecycleStatus;

    const { data } = await apiClient.get<GraphValidationResponse>(
      `/organizations/${organizationId}/resources/graph/validate`,
      { params: cleanParams },
    );
    return data;
  },
};
