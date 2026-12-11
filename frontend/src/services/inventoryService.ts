import { apiClient } from '@/lib/apiClient';
import type { GraphNodeSummary, PagedResult } from '@/services/dashboardService';

export type LifecycleStatus = 'ACTIVE' | 'STALE' | 'DELETED';

export type InventorySortField =
  | 'discoveredAt'
  | 'lastSeenAt'
  | 'resourceName'
  | 'region'
  | 'resourceType'
  | 'status'
  | 'lifecycleStatus';

export interface CloudResourceItem {
  id: string;
  cloudConnectionId: string;
  provider: string;
  resourceType: string;
  externalResourceId: string;
  resourceName: string | null;
  region: string;
  status: string | null;
  lifecycleStatus: LifecycleStatus | string;
  details: Record<string, unknown> | null;
  discoveredAt: string;
  lastSeenAt: string | null;
  lastSuccessfulSyncAt: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface InventoryQueryParams {
  resourceType?: string;
  region?: string;
  cloudConnectionId?: string;
  provider?: string;
  lifecycleStatus?: LifecycleStatus;
  page?: number;
  size?: number;
  sortBy?: InventorySortField;
  direction?: 'asc' | 'desc';
}

export interface GraphEdgeItem {
  id: string;
  cloudConnectionId: string;
  sourceResourceId: string;
  targetResourceId: string;
  relationshipType: string;
  metadata: Record<string, unknown>;
}

export interface GraphWithEdgesResponse {
  organizationId: string;
  cloudConnectionId: string | null;
  lifecycleFilter: string;
  nodeCount: number;
  edgeCount: number;
  truncated: boolean;
  countsByResourceType: Record<string, number>;
  countsByLifecycleStatus: Record<string, number>;
  nodes: GraphNodeSummary[];
  edges: GraphEdgeItem[];
}

export const SUPPORTED_RESOURCE_TYPES = [
  'VPC',
  'EC2_INSTANCE',
  'EBS_VOLUME',
  'SECURITY_GROUP',
  'SUBNET',
  'NETWORK_INTERFACE',
  'ROUTE_TABLE',
  'INTERNET_GATEWAY',
  'NAT_GATEWAY',
  'S3_BUCKET',
] as const;

export const inventoryService = {
  async getResources(
    organizationId: string,
    params: InventoryQueryParams,
  ): Promise<PagedResult<CloudResourceItem>> {
    const cleanParams: Record<string, string | number> = {
      page: params.page ?? 0,
      size: params.size ?? 20,
      sortBy: params.sortBy ?? 'discoveredAt',
      direction: params.direction ?? 'desc',
    };

    if (params.resourceType) cleanParams.resourceType = params.resourceType;
    if (params.region) cleanParams.region = params.region;
    if (params.cloudConnectionId) cleanParams.cloudConnectionId = params.cloudConnectionId;
    if (params.provider) cleanParams.provider = params.provider;
    if (params.lifecycleStatus) cleanParams.lifecycleStatus = params.lifecycleStatus;

    const { data } = await apiClient.get<PagedResult<CloudResourceItem>>(
      `/organizations/${organizationId}/resources`,
      { params: cleanParams },
    );
    return data;
  },

  async getResourceDetails(
    organizationId: string,
    resourceId: string,
  ): Promise<CloudResourceItem> {
    const { data } = await apiClient.get<CloudResourceItem>(
      `/organizations/${organizationId}/resources/${resourceId}`,
    );
    return data;
  },

  async getConnectionGraph(
    organizationId: string,
    cloudConnectionId: string,
  ): Promise<GraphWithEdgesResponse> {
    const { data } = await apiClient.get<GraphWithEdgesResponse>(
      `/organizations/${organizationId}/resources/graph`,
      { params: { cloudConnectionId, limit: 500 } },
    );
    return data;
  },
};
