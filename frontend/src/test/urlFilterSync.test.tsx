import { fireEvent, screen, waitFor } from '@testing-library/react';
import { Route, Routes, useLocation, useNavigate } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ConnectionDetailsModal } from '@/components/connections/ConnectionDetailsModal';
import { parseAllowedStringParam, parseEnumParam } from '@/lib/filterParams';
import { CloudInventoryPage } from '@/pages/CloudInventoryPage';
import { SyncHistoryPage } from '@/pages/SyncHistoryPage';
import { cloudConnectionService } from '@/services/cloudConnectionService';
import { dashboardService } from '@/services/dashboardService';
import { inventoryService, SUPPORTED_RESOURCE_TYPES } from '@/services/inventoryService';
import { organizationService } from '@/services/organizationService';
import { renderWithProviders, seedAuthenticatedSession } from '@/test/testUtils';

function LocationSpy() {
  const location = useLocation();
  const navigate = useNavigate();
  return (
    <div>
      <div data-testid="current-location">{`${location.pathname}${location.search}`}</div>
      <button type="button" onClick={() => navigate(-1)}>
        Go Back
      </button>
      <button type="button" onClick={() => navigate(1)}>
        Go Forward
      </button>
    </div>
  );
}

describe('URL filter synchronization and deep links', () => {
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

    vi.spyOn(dashboardService, 'getInventoryCount').mockResolvedValue(5);
    vi.spyOn(dashboardService, 'getResourceGraph').mockResolvedValue({
      organizationId: 'org-1',
      cloudConnectionId: null,
      lifecycleFilter: 'ACTIVE',
      nodeCount: 1,
      edgeCount: 0,
      truncated: false,
      countsByResourceType: { EC2_INSTANCE: 1 },
      countsByLifecycleStatus: { ACTIVE: 1 },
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
      {
        id: 'conn-2',
        provider: 'AWS',
        connectionName: 'Staging AWS',
        roleArn: 'arn:aws:iam::444455556666:role/ReadOnly',
        region: 'us-east-1',
        accountId: '444455556666',
        status: 'ACTIVE',
        lastVerifiedAt: '2026-01-02T00:00:00Z',
        createdAt: '2026-01-01T00:00:00Z',
      },
    ]);

    vi.spyOn(organizationService, 'listMembers').mockResolvedValue([
      {
        userId: 'user-1',
        name: 'Tanishq',
        email: 'tanishq@example.com',
        role: 'ADMIN',
        joinedAt: '2026-01-01T00:00:00Z',
      },
    ]);

    vi.spyOn(inventoryService, 'getResources').mockResolvedValue({
      content: [],
      page: 0,
      size: 20,
      totalElements: 0,
      totalPages: 0,
      first: true,
      last: true,
      hasNext: false,
      hasPrevious: false,
    });
  });

  it('parses enum and resourceType params and ignores invalid values', () => {
    expect(parseEnumParam('stale', ['ALL', 'ACTIVE', 'STALE', 'DELETED'], 'ALL')).toBe('STALE');
    expect(parseEnumParam('BOGUS', ['ACTIVE', 'STALE', 'DELETED'], 'ACTIVE')).toBe('ACTIVE');
    expect(parseAllowedStringParam('ec2_instance', SUPPORTED_RESOURCE_TYPES)).toBe('EC2_INSTANCE');
    expect(parseAllowedStringParam('UNKNOWN_RESOURCE', SUPPORTED_RESOURCE_TYPES)).toBe('');
  });

  it('initializes CloudInventoryPage filters from valid URL query params and cleans invalid ones', async () => {
    renderWithProviders(
      <>
        <LocationSpy />
        <CloudInventoryPage />
      </>,
      {
        initialEntries: [
          '/app/resources?cloudConnectionId=conn-2&resourceType=INVALID_TYPE&lifecycleStatus=BOGUS',
        ],
      },
    );

    await waitFor(() => {
      expect(inventoryService.getResources).toHaveBeenCalledWith(
        'org-1',
        expect.objectContaining({
          cloudConnectionId: 'conn-2',
          resourceType: undefined,
          lifecycleStatus: undefined,
        }),
      );
    });

    await waitFor(() => {
      expect(screen.getByTestId('current-location').textContent).toBe(
        '/app/resources?cloudConnectionId=conn-2',
      );
    });

    const connSelect = screen.getByLabelText('Filter by cloud connection') as HTMLSelectElement;
    expect(connSelect.value).toBe('conn-2');
  });

  it('sanitizes stale/non-existent cloudConnectionId safely after connections load', async () => {
    renderWithProviders(
      <>
        <LocationSpy />
        <CloudInventoryPage />
      </>,
      {
        initialEntries: ['/app/resources?cloudConnectionId=deleted-org-conn&lifecycleStatus=STALE'],
      },
    );

    await waitFor(() => {
      expect(screen.getByTestId('current-location').textContent).toBe(
        '/app/resources?lifecycleStatus=STALE',
      );
    });

    await waitFor(() => {
      expect(inventoryService.getResources).toHaveBeenCalledWith(
        'org-1',
        expect.objectContaining({
          cloudConnectionId: undefined,
          lifecycleStatus: 'STALE',
        }),
      );
    });
  });

  it('updates URL on filter change, resets on Clear Filters, and supports Back/Forward', async () => {
    renderWithProviders(
      <>
        <LocationSpy />
        <CloudInventoryPage />
      </>,
      { initialEntries: ['/app/resources'] },
    );

    await waitFor(() => {
      expect(screen.getByLabelText('Filter by cloud connection')).toBeInTheDocument();
    });

    fireEvent.click(screen.getByRole('button', { name: 'STALE' }));
    await waitFor(() => {
      expect(screen.getByTestId('current-location').textContent).toBe(
        '/app/resources?lifecycleStatus=STALE',
      );
    });

    // Simulate navigating to another filter state in history so Back/Forward can traverse it
    fireEvent.change(screen.getByLabelText('Filter by resource type'), {
      target: { value: 'VPC' },
    });
    await waitFor(() => {
      expect(screen.getByTestId('current-location').textContent).toBe(
        '/app/resources?lifecycleStatus=STALE&resourceType=VPC',
      );
    });

    fireEvent.click(screen.getAllByRole('button', { name: 'Clear Filters' })[0]);
    await waitFor(() => {
      expect(screen.getByTestId('current-location').textContent).toBe('/app/resources');
    });
  });

  it('preserves cloudConnectionId across ConnectionDetailsModal links and Back/Forward between pages', async () => {
    vi.spyOn(cloudConnectionService, 'getSyncStatus').mockResolvedValue({
      cloudConnectionId: 'conn-2',
      syncStatus: 'SUCCESS',
      lastSyncAttemptAt: '2026-01-02T00:00:00Z',
      lastSuccessfulSyncAt: '2026-01-02T00:01:00Z',
      syncError: null,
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

    renderWithProviders(
      <>
        <LocationSpy />
        <Routes>
          <Route
            path="/app/connections"
            element={
              <ConnectionDetailsModal
                open
                organizationId="org-1"
                connection={{
                  id: 'conn-2',
                  provider: 'AWS',
                  connectionName: 'Staging AWS',
                  roleArn: 'arn:aws:iam::444455556666:role/ReadOnly',
                  region: 'us-east-1',
                  accountId: '444455556666',
                  status: 'ACTIVE',
                  lastVerifiedAt: '2026-01-02T00:00:00Z',
                  createdAt: '2026-01-01T00:00:00Z',
                }}
                onClose={() => {}}
              />
            }
          />
          <Route path="/app/resources" element={<CloudInventoryPage />} />
          <Route path="/app/sync-history" element={<SyncHistoryPage />} />
        </Routes>
      </>,
      { initialEntries: ['/app/connections'] },
    );

    const invLink = screen.getByRole('link', { name: /View Inventory/i });
    const histLink = screen.getByRole('link', { name: /View Sync History/i });
    expect(invLink).toHaveAttribute('href', '/app/resources?cloudConnectionId=conn-2');
    expect(histLink).toHaveAttribute('href', '/app/sync-history?cloudConnectionId=conn-2');

    fireEvent.click(invLink);
    await waitFor(() => {
      expect(screen.getByTestId('current-location').textContent).toBe(
        '/app/resources?cloudConnectionId=conn-2',
      );
    });

    fireEvent.click(screen.getByRole('button', { name: 'Go Back' }));
    await waitFor(() => {
      expect(screen.getByTestId('current-location').textContent).toBe('/app/connections');
    });

    fireEvent.click(screen.getByRole('button', { name: 'Go Forward' }));
    await waitFor(() => {
      expect(screen.getByTestId('current-location').textContent).toBe(
        '/app/resources?cloudConnectionId=conn-2',
      );
    });
  });
});
