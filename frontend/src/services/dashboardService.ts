import { apiClient } from '@/lib/apiClient';

export interface OrganizationSummary {
  id: string;
  name: string;
  slug: string;
  createdAt: string;
  updatedAt: string;
}

export interface CloudConnectionSummary {
  id: string;
  provider: string;
  connectionName: string;
  roleArn: string;
  region: string;
  accountId: string | null;
  status: string;
  lastVerifiedAt: string | null;
  createdAt: string;
}

export interface SyncStatusSummary {
  cloudConnectionId: string;
  syncStatus: string;
  lastSyncAttemptAt: string | null;
  lastSuccessfulSyncAt: string | null;
  syncError: string | null;
}

export interface SyncHistoryItem {
  syncRunId: string;
  cloudConnectionId: string;
  organizationId: string;
  initiatedByUserId: string | null;
  startedAt: string;
  completedAt: string | null;
  syncStatus: string;
  discoveredCount: number;
  createdCount: number;
  updatedCount: number;
  staleCount: number;
  errorSummary: string | null;
}

export interface PagedResult<T> {
  content: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
  first: boolean;
  last: boolean;
  hasNext: boolean;
  hasPrevious: boolean;
}

export interface GraphNodeSummary {
  id: string;
  cloudConnectionId: string;
  provider: string;
  resourceType: string;
  externalResourceId: string;
  label: string;
  region: string;
  status: string;
  lifecycleStatus: string;
}

export interface GraphSummaryResponse {
  organizationId: string;
  cloudConnectionId: string | null;
  lifecycleFilter: string;
  nodeCount: number;
  edgeCount: number;
  truncated: boolean;
  countsByResourceType: Record<string, number>;
  countsByLifecycleStatus: Record<string, number>;
  nodes: GraphNodeSummary[];
}

export const dashboardService = {
  async getOrganizations(): Promise<OrganizationSummary[]> {
    const { data } = await apiClient.get<OrganizationSummary[]>('/organizations');
    return data;
  },

  async getCloudConnections(organizationId: string): Promise<CloudConnectionSummary[]> {
    const { data } = await apiClient.get<CloudConnectionSummary[]>(
      `/organizations/${organizationId}/cloud-connections`,
    );
    return data;
  },

  async getInventoryCount(
    organizationId: string,
    lifecycleStatus?: 'ACTIVE' | 'STALE' | 'DELETED',
  ): Promise<number> {
    const { data } = await apiClient.get<PagedResult<unknown>>(
      `/organizations/${organizationId}/resources`,
      {
        params: {
          page: 0,
          size: 1,
          ...(lifecycleStatus ? { lifecycleStatus } : {}),
        },
      },
    );
    return data.totalElements;
  },

  async getResourceGraph(organizationId: string, limit = 100): Promise<GraphSummaryResponse> {
    const { data } = await apiClient.get<GraphSummaryResponse>(
      `/organizations/${organizationId}/resources/graph`,
      { params: { limit } },
    );
    return data;
  },

  async getSyncStatus(organizationId: string, connectionId: string): Promise<SyncStatusSummary> {
    const { data } = await apiClient.get<SyncStatusSummary>(
      `/organizations/${organizationId}/cloud-connections/${connectionId}/sync-status`,
    );
    return data;
  },

  async getSyncHistory(
    organizationId: string,
    connectionId: string,
    size = 5,
  ): Promise<PagedResult<SyncHistoryItem>> {
    const { data } = await apiClient.get<PagedResult<SyncHistoryItem>>(
      `/organizations/${organizationId}/cloud-connections/${connectionId}/sync-history`,
      { params: { page: 0, size, sortBy: 'startedAt', direction: 'desc' } },
    );
    return data;
  },
};
