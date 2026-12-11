import { fireEvent, screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { CloudConnectionsPage } from '@/pages/CloudConnectionsPage';
import { cloudConnectionService } from '@/services/cloudConnectionService';
import { dashboardService } from '@/services/dashboardService';
import { organizationService } from '@/services/organizationService';
import { renderWithProviders, seedAuthenticatedSession } from '@/test/testUtils';

describe('CloudConnectionsPage optimistic sync status transition', () => {
  beforeEach(() => {
    seedAuthenticatedSession('org-1', 'user-1');

    vi.spyOn(dashboardService, 'getOrganizations').mockResolvedValue([
      {
        id: 'org-1',
        name: 'InfraXen AWS Lab',
        slug: 'infraxen-aws-lab',
        createdAt: '2026-01-01T00:00:00Z',
        updatedAt: '2026-01-01T00:00:00Z',
      },
    ]);

    vi.spyOn(organizationService, 'listMembers').mockResolvedValue([
      {
        userId: 'user-1',
        name: 'Admin User',
        email: 'admin@example.com',
        role: 'ADMIN',
        joinedAt: '2026-01-01T00:00:00Z',
      },
    ]);

    vi.spyOn(cloudConnectionService, 'getConnections').mockResolvedValue([
      {
        id: 'conn-1',
        provider: 'AWS',
        connectionName: 'AWS Mumbai Lab',
        roleArn: 'arn:aws:iam::111122223333:role/ReadOnly',
        region: 'ap-south-1',
        accountId: '111122223333',
        status: 'ACTIVE',
        lastVerifiedAt: '2026-01-01T00:00:00Z',
        createdAt: '2026-01-01T00:00:00Z',
      },
    ]);

    vi.spyOn(cloudConnectionService, 'getSyncStatus').mockResolvedValue({
      cloudConnectionId: 'conn-1',
      syncStatus: 'FAILED',
      lastSyncAttemptAt: '2026-01-01T00:00:00Z',
      lastSuccessfulSyncAt: null,
      syncError: 'Previous transient error',
    });

    vi.spyOn(cloudConnectionService, 'getSyncHistory').mockResolvedValue({
      content: [],
      page: 0,
      size: 5,
      totalElements: 0,
      totalPages: 0,
      first: true,
      last: true,
      hasNext: false,
      hasPrevious: false,
    });
  });

  it('immediately updates sync badge from FAILED to QUEUED when discovery is accepted', async () => {
    // Keep subsequent sync-status refetch pending so only optimistic setQueryData can update the badge
    let resolveNextStatus: ((value: Awaited<ReturnType<typeof cloudConnectionService.getSyncStatus>>) => void) | null = null;
    vi.spyOn(cloudConnectionService, 'getSyncStatus')
      .mockResolvedValueOnce({
        cloudConnectionId: 'conn-1',
        syncStatus: 'FAILED',
        lastSyncAttemptAt: '2026-01-01T00:00:00Z',
        lastSuccessfulSyncAt: null,
        syncError: 'Previous transient error',
      })
      .mockImplementationOnce(
        () =>
          new Promise((resolve) => {
            resolveNextStatus = resolve;
          }),
      );

    vi.spyOn(cloudConnectionService, 'discoverResources').mockResolvedValue({
      jobId: 'job-new-123',
      organizationId: 'org-1',
      cloudConnectionId: 'conn-1',
      status: 'QUEUED',
      message: 'Discovery job queued',
      submittedAt: '2026-01-02T00:00:00Z',
    });

    renderWithProviders(<CloudConnectionsPage />);

    expect(await screen.findByText(/Sync:\s*FAILED/i)).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: /Retry Discovery/i }));
    fireEvent.click(await screen.findByRole('button', { name: 'Start Discovery' }));

    await waitFor(() => {
      expect(screen.getByText(/Sync:\s*QUEUED/i)).toBeInTheDocument();
    });
    expect(screen.queryByText(/Sync:\s*FAILED/i)).not.toBeInTheDocument();

    if (resolveNextStatus) {
      (resolveNextStatus as (v: Awaited<ReturnType<typeof cloudConnectionService.getSyncStatus>>) => void)({
        cloudConnectionId: 'conn-1',
        syncStatus: 'QUEUED',
        lastSyncAttemptAt: '2026-01-02T00:00:00Z',
        lastSuccessfulSyncAt: null,
        syncError: null,
      });
    }
  });
});
