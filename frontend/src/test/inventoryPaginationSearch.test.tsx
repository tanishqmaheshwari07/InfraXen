import { fireEvent, screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { CloudInventoryPage } from '@/pages/CloudInventoryPage';
import { cloudConnectionService } from '@/services/cloudConnectionService';
import { dashboardService } from '@/services/dashboardService';
import { inventoryService, type CloudResourceItem } from '@/services/inventoryService';
import { renderWithProviders, seedAuthenticatedSession } from '@/test/testUtils';

function makeResource(id: string, name: string): CloudResourceItem {
  return {
    id,
    cloudConnectionId: 'conn-1',
    provider: 'AWS',
    resourceType: 'EC2_INSTANCE',
    externalResourceId: `i-${id}`,
    resourceName: name,
    region: 'ap-south-1',
    status: 'running',
    lifecycleStatus: 'ACTIVE',
    details: {},
    discoveredAt: '2026-01-02T00:00:00Z',
    lastSeenAt: '2026-01-02T00:00:00Z',
    lastSuccessfulSyncAt: '2026-01-02T00:00:00Z',
    createdAt: '2026-01-01T00:00:00Z',
    updatedAt: '2026-01-02T00:00:00Z',
  };
}

describe('CloudInventoryPage search and pagination UX', () => {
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

    vi.spyOn(dashboardService, 'getInventoryCount').mockResolvedValue(45);
    vi.spyOn(dashboardService, 'getResourceGraph').mockResolvedValue({
      organizationId: 'org-1',
      cloudConnectionId: null,
      lifecycleFilter: 'ACTIVE',
      nodeCount: 45,
      edgeCount: 0,
      truncated: false,
      countsByResourceType: { EC2_INSTANCE: 45 },
      countsByLifecycleStatus: { ACTIVE: 45 },
      nodes: [],
    });

    vi.spyOn(cloudConnectionService, 'getConnections').mockResolvedValue([
      {
        id: 'conn-1',
        provider: 'AWS',
        connectionName: 'Prod AWS',
        roleArn: 'arn:aws:iam::111122223333:role/ReadOnly',
        region: 'ap-south-1',
        accountId: '111122223333',
        status: 'ACTIVE',
        lastVerifiedAt: '2026-01-02T00:00:00Z',
        createdAt: '2026-01-01T00:00:00Z',
      },
    ]);

    vi.spyOn(inventoryService, 'getResources').mockImplementation(async (_orgId, params) => {
      const page = params.page ?? 0;
      if (page === 0) {
        return {
          content: [makeResource('1', 'web-server-01'), makeResource('2', 'api-gateway-01')],
          page: 0,
          size: 20,
          totalElements: 45,
          totalPages: 3,
          first: true,
          last: false,
          hasNext: true,
          hasPrevious: false,
        };
      }
      return {
        content: [makeResource('3', 'target-worker-node')],
        page: 1,
        size: 20,
        totalElements: 45,
        totalPages: 3,
        first: false,
        last: false,
        hasNext: true,
        hasPrevious: true,
      };
    });
  });

  it('keeps pagination visible during empty page-local search, preserves server totals, and communicates scope', async () => {
    renderWithProviders(<CloudInventoryPage />, { initialEntries: ['/app/resources'] });

    expect(await screen.findAllByText('web-server-01')).not.toHaveLength(0);
    expect(screen.getByText(/Text search filters the current server page only/i)).toBeInTheDocument();
    expect(screen.getByText(/Page 1 of 3 · 45 total/i)).toBeInTheDocument();

    const searchInput = screen.getByPlaceholderText(/Search current page by name or ID/i);
    fireEvent.change(searchInput, { target: { value: 'target-worker' } });

    expect(await screen.findByText(/No matches on page 1 for/i)).toBeInTheDocument();
    expect(screen.getByText(/Current page match: 0 of 2 loaded \(page 1 of 3\)/i)).toBeInTheDocument();
    // Pagination controls and server totals remain visible
    expect(screen.getByText(/Page 1 of 3 · 45 total/i)).toBeInTheDocument();

    const nextButton = screen.getByRole('button', { name: 'Next' });
    expect(nextButton).toBeEnabled();
    fireEvent.click(nextButton);

    await waitFor(() => {
      expect(screen.getAllByText('target-worker-node').length).toBeGreaterThan(0);
    });
    expect(screen.getByText(/Page 2 of 3 · 45 total/i)).toBeInTheDocument();

    // Go back to page 1 with non-matching search, then Clear Search to restore page rows
    fireEvent.click(screen.getByRole('button', { name: 'Previous' }));
    expect(await screen.findByText(/No matches on page 1 for/i)).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: 'Clear Search' }));
    expect(await screen.findAllByText('web-server-01')).not.toHaveLength(0);
  });
});
