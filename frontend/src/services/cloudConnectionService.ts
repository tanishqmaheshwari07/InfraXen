import { apiClient } from '@/lib/apiClient';
import type {
  CloudConnectionSummary,
  PagedResult,
  SyncHistoryItem,
  SyncStatusSummary,
} from '@/services/dashboardService';

export interface CreateCloudConnectionPayload {
  connectionName: string;
  roleArn: string;
  region: string;
}

export interface CloudConnectionSetupResult {
  id: string;
  provider: string;
  connectionName: string;
  roleArn: string;
  region: string;
  accountId: string | null;
  status: string;
  lastVerifiedAt: string | null;
  createdAt: string;
  externalId: string;
}

export interface AsyncCloudDiscoveryResult {
  jobId: string;
  organizationId: string;
  cloudConnectionId: string;
  status: string;
  message: string;
  submittedAt: string;
}

export const cloudConnectionService = {
  async getConnections(organizationId: string): Promise<CloudConnectionSummary[]> {
    const { data } = await apiClient.get<CloudConnectionSummary[]>(
      `/organizations/${organizationId}/cloud-connections`,
    );
    return data;
  },

  async createConnection(
    organizationId: string,
    payload: CreateCloudConnectionPayload,
  ): Promise<CloudConnectionSetupResult> {
    const { data } = await apiClient.post<CloudConnectionSetupResult>(
      `/organizations/${organizationId}/cloud-connections`,
      payload,
    );
    return data;
  },

  async verifyConnection(
    organizationId: string,
    connectionId: string,
  ): Promise<CloudConnectionSummary> {
    const { data } = await apiClient.post<CloudConnectionSummary>(
      `/organizations/${organizationId}/cloud-connections/${connectionId}/verify`,
    );
    return data;
  },

  async discoverResources(
    organizationId: string,
    connectionId: string,
  ): Promise<AsyncCloudDiscoveryResult> {
    const { data } = await apiClient.post<AsyncCloudDiscoveryResult>(
      `/organizations/${organizationId}/cloud-connections/${connectionId}/discover`,
    );
    return data;
  },

  async getSyncStatus(
    organizationId: string,
    connectionId: string,
  ): Promise<SyncStatusSummary> {
    const { data } = await apiClient.get<SyncStatusSummary>(
      `/organizations/${organizationId}/cloud-connections/${connectionId}/sync-status`,
    );
    return data;
  },

  async getSyncHistory(
    organizationId: string,
    connectionId: string,
    page = 0,
    size = 10,
    sortBy: 'startedAt' | 'completedAt' | 'syncStatus' | 'discoveredCount' = 'startedAt',
    direction: 'asc' | 'desc' = 'desc',
  ): Promise<PagedResult<SyncHistoryItem>> {
    const { data } = await apiClient.get<PagedResult<SyncHistoryItem>>(
      `/organizations/${organizationId}/cloud-connections/${connectionId}/sync-history`,
      { params: { page, size, sortBy, direction } },
    );
    return data;
  },

  async getSyncRunDetails(
    organizationId: string,
    connectionId: string,
    syncRunId: string,
  ): Promise<SyncHistoryItem> {
    const { data } = await apiClient.get<SyncHistoryItem>(
      `/organizations/${organizationId}/cloud-connections/${connectionId}/sync-history/${syncRunId}`,
    );
    return data;
  },
};
