import { screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { CloudConnectionsPage } from '@/pages/CloudConnectionsPage';
import { cloudConnectionService } from '@/services/cloudConnectionService';
import { dashboardService } from '@/services/dashboardService';
import { organizationService } from '@/services/organizationService';
import { renderWithProviders, seedAuthenticatedSession } from '@/test/testUtils';

describe('Role-based cloud connection UI controls', () => {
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

    vi.spyOn(cloudConnectionService, 'getConnections').mockResolvedValue([
      {
        id: 'conn-1',
        provider: 'AWS',
        connectionName: 'Prod AWS',
        roleArn: 'arn:aws:iam::111122223333:role/ReadOnly',
        region: 'ap-south-1',
        accountId: '111122223333',
        status: 'PENDING',
        lastVerifiedAt: null,
        createdAt: '2026-01-01T00:00:00Z',
      },
    ]);

    vi.spyOn(cloudConnectionService, 'getSyncStatus').mockResolvedValue({
      cloudConnectionId: 'conn-1',
      syncStatus: 'NEVER_SYNCED',
      lastSyncAttemptAt: null,
      lastSuccessfulSyncAt: null,
      syncError: null,
    });
  });

  it('shows read-only notice and disables admin actions for MEMBER while preserving read access', async () => {
    vi.spyOn(organizationService, 'listMembers').mockResolvedValue([
      {
        userId: 'user-1',
        name: 'Tanishq',
        email: 'tanishq@example.com',
        role: 'MEMBER',
        joinedAt: '2026-01-01T00:00:00Z',
      },
    ]);

    renderWithProviders(<CloudConnectionsPage />, { initialEntries: ['/app/connections'] });

    expect(await screen.findByText('Prod AWS')).toBeInTheDocument();
    expect(await screen.findByText(/read-only access/i)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Connect Cloud' })).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Discover Resources' })).toBeDisabled();
    expect(screen.queryByRole('button', { name: 'Verify' })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Details' })).toBeEnabled();
  });

  it('enables management controls for ADMIN and OWNER', async () => {
    vi.spyOn(organizationService, 'listMembers').mockResolvedValue([
      {
        userId: 'user-1',
        name: 'Tanishq',
        email: 'tanishq@example.com',
        role: 'ADMIN',
        joinedAt: '2026-01-01T00:00:00Z',
      },
    ]);

    renderWithProviders(<CloudConnectionsPage />, { initialEntries: ['/app/connections'] });

    expect(await screen.findByText('Prod AWS')).toBeInTheDocument();
    await waitFor(() => {
      expect(screen.getByRole('button', { name: 'Connect Cloud' })).toBeEnabled();
    });
    expect(screen.getByRole('button', { name: 'Verify' })).toBeEnabled();
    expect(screen.queryByText(/read-only access/i)).not.toBeInTheDocument();
  });

  it('does not expose unauthorized actions when role lookup fails', async () => {
    vi.spyOn(organizationService, 'listMembers').mockRejectedValue(
      new Error('Failed to load members'),
    );

    renderWithProviders(<CloudConnectionsPage />, { initialEntries: ['/app/connections'] });

    expect(await screen.findByText('Prod AWS')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Connect Cloud' })).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Discover Resources' })).toBeDisabled();
    expect(screen.queryByRole('button', { name: 'Verify' })).not.toBeInTheDocument();
  });
});
