import { screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ConsoleOverviewPage } from '@/pages/ConsoleOverviewPage';
import { cloudConnectionService } from '@/services/cloudConnectionService';
import {
  dashboardService,
  type CloudConnectionSummary,
} from '@/services/dashboardService';
import { organizationService } from '@/services/organizationService';
import { renderWithProviders, seedAuthenticatedSession } from '@/test/testUtils';

function buildConnections(count: number): CloudConnectionSummary[] {
  return Array.from({ length: count }, (_, idx) => ({
    id: `conn-${idx + 1}`,
    provider: 'AWS',
    connectionName: `Account ${idx + 1}`,
    roleArn: `arn:aws:iam::10000000000${idx}:role/InfraXen`,
    region: idx % 2 === 0 ? 'ap-south-1' : 'us-east-1',
    accountId: `10000000000${idx}`,
    status: 'ACTIVE',
    lastVerifiedAt: '2026-01-02T00:00:00Z',
    createdAt: '2026-01-01T00:00:00Z',
  }));
}

describe('Multi-connection Overview aggregation', () => {
  beforeEach(() => {
    seedAuthenticatedSession('org-1', 'user-1');

    vi.spyOn(dashboardService, 'getOrganizations').mockResolvedValue([
      {
        id: 'org-1',
        name: 'Primary Org',
        slug: 'primary-org',
        createdAt: '2026-01-01T00:00:00Z',
        updatedAt: '2026-01-01T00:00:00Z',
      },
    ]);

    vi.spyOn(organizationService, 'listMembers').mockResolvedValue([
      {
        userId: 'user-1',
        name: 'Tanishq',
        email: 'tanishq@example.com',
        role: 'OWNER',
        joinedAt: '2026-01-01T00:00:00Z',
      },
    ]);

    vi.spyOn(dashboardService, 'getInventoryCount').mockResolvedValue(12);
    vi.spyOn(dashboardService, 'getResourceGraph').mockResolvedValue({
      organizationId: 'org-1',
      cloudConnectionId: null,
      lifecycleFilter: 'ACTIVE',
      nodeCount: 2,
      edgeCount: 1,
      truncated: false,
      countsByResourceType: { VPC: 1, EC2_INSTANCE: 1 },
      countsByLifecycleStatus: { ACTIVE: 2 },
      nodes: [],
    });
  });

  it('aggregates sync statuses across >8 connections without capping status counters and shows 8-connection history notice', async () => {
    const conns = buildConnections(10);
    vi.spyOn(dashboardService, 'getCloudConnections').mockResolvedValue(conns);

    vi.spyOn(cloudConnectionService, 'getSyncStatus').mockImplementation(async (_orgId, connId) => {
      if (connId === 'conn-9') {
        return {
          cloudConnectionId: connId,
          syncStatus: 'IN_PROGRESS',
          lastSyncAttemptAt: '2026-01-10T10:00:00Z',
          lastSuccessfulSyncAt: '2026-01-09T10:00:00Z',
          syncError: null,
        };
      }
      if (connId === 'conn-10') {
        return {
          cloudConnectionId: connId,
          syncStatus: 'FAILED',
          lastSyncAttemptAt: '2026-01-11T12:00:00Z',
          lastSuccessfulSyncAt: '2026-01-08T10:00:00Z',
          syncError: 'STS AssumeRole denied on Account 10',
        };
      }
      return {
        cloudConnectionId: connId,
        syncStatus: 'SUCCESS',
        lastSyncAttemptAt: '2026-01-10T08:00:00Z',
        lastSuccessfulSyncAt:
          connId === 'conn-3' ? '2026-01-12T15:30:00Z' : '2026-01-10T08:05:00Z',
        syncError: null,
      };
    });

    vi.spyOn(dashboardService, 'getSyncHistory').mockResolvedValue({
      content: [],
      page: 0,
      size: 3,
      totalElements: 0,
      totalPages: 0,
      first: true,
      last: true,
      hasNext: false,
      hasPrevious: false,
    });

    renderWithProviders(<ConsoleOverviewPage />, { initialEntries: ['/app'] });

    // Status aggregation covers connection #9 (IN_PROGRESS) and #10 (FAILED) beyond index 8
    expect(await screen.findByText('STS AssumeRole denied on Account 10')).toBeInTheDocument();
    expect(screen.getByText(/Run feed aggregates latest 8 of 10 connections/i)).toBeInTheDocument();
    expect(screen.getAllByText('Account 3').length).toBeGreaterThan(0);
    expect(screen.getByText(/Latest Sync/i).parentElement?.textContent).toContain('Account 3');
    expect(
      screen.getByText(/No discovery runs recorded yet across connected accounts/i),
    ).toBeInTheDocument();
    expect(screen.getByText(/Active Syncs/i).parentElement?.textContent).toContain('1');
    expect(screen.getByText(/Failed Connections/i).parentElement?.textContent).toContain('1');
  });

  it('handles partial sync telemetry failure gracefully without crashing Overview', async () => {
    const conns = buildConnections(2);
    vi.spyOn(dashboardService, 'getCloudConnections').mockResolvedValue(conns);

    vi.spyOn(cloudConnectionService, 'getSyncStatus').mockImplementation(async (_orgId, connId) => {
      if (connId === 'conn-2') {
        throw new Error('Transient backend error');
      }
      return {
        cloudConnectionId: connId,
        syncStatus: 'SUCCESS',
        lastSyncAttemptAt: '2026-01-10T08:00:00Z',
        lastSuccessfulSyncAt: '2026-01-10T08:05:00Z',
        syncError: null,
      };
    });

    vi.spyOn(dashboardService, 'getSyncHistory').mockResolvedValue({
      content: [],
      page: 0,
      size: 3,
      totalElements: 0,
      totalPages: 0,
      first: true,
      last: true,
      hasNext: false,
      hasPrevious: false,
    });

    renderWithProviders(<ConsoleOverviewPage />, { initialEntries: ['/app'] });

    await waitFor(() => {
      expect(screen.getByText(/Partial sync telemetry unavailable/i)).toBeInTheDocument();
    });
    expect(screen.getAllByText('Account 1').length).toBeGreaterThan(0);
    expect(screen.getByRole('button', { name: 'Retry' })).toBeInTheDocument();
  });
});
