import { fireEvent, screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ResourceInspectorPane } from '@/components/ide/ResourceInspectorPane';
import { cloudConnectionService } from '@/services/cloudConnectionService';
import { findingsService } from '@/services/findingsService';
import { inventoryService } from '@/services/inventoryService';
import { organizationService } from '@/services/organizationService';
import { useUiStore } from '@/stores/uiStore';
import { renderWithProviders, seedAuthenticatedSession } from '@/test/testUtils';

describe('ResourceInspectorPane Raw Metadata (JSON)', () => {
  beforeEach(() => {
    seedAuthenticatedSession('org-1', 'user-1');
    useUiStore.setState({ selectedInspectorResourceId: 'res-1', inspectorOpen: true });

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

    vi.spyOn(inventoryService, 'getResourceDetails').mockResolvedValue({
      id: 'res-1',
      cloudConnectionId: 'conn-1',
      provider: 'AWS',
      resourceType: 'VPC',
      externalResourceId: 'vpc-0493a5719ef41f3f0',
      resourceName: 'lab-vpc',
      region: 'ap-south-1',
      status: 'available',
      lifecycleStatus: 'ACTIVE',
      discoveredAt: '2026-01-01T00:00:00Z',
      lastSeenAt: '2026-01-01T00:00:00Z',
      lastSuccessfulSyncAt: '2026-01-01T00:00:00Z',
      createdAt: '2026-01-01T00:00:00Z',
      updatedAt: '2026-01-01T00:00:00Z',
      details: {
        cidrBlock: '10.0.0.0/16',
        isDefault: false,
      },
    });

    vi.spyOn(inventoryService, 'getConnectionGraph').mockResolvedValue({
      organizationId: 'org-1',
      cloudConnectionId: 'conn-1',
      lifecycleFilter: 'ACTIVE',
      nodeCount: 0,
      edgeCount: 0,
      truncated: false,
      countsByResourceType: {},
      countsByLifecycleStatus: {},
      nodes: [],
      edges: [],
    });

    vi.spyOn(organizationService, 'listMembers').mockResolvedValue([]);
    vi.spyOn(findingsService, 'getFindings').mockResolvedValue({
      content: [],
      page: 0,
      size: 100,
      totalElements: 0,
      totalPages: 0,
      first: true,
      last: true,
      hasNext: false,
      hasPrevious: false,
    });
  });

  it('renders accessible raw JSON metadata and toggles collapse/expand cleanly', async () => {
    renderWithProviders(<ResourceInspectorPane organizationId="org-1" />);

    const toggle = await screen.findByRole('button', { name: /Raw Metadata \(JSON\)/i });
    expect(toggle).toHaveAttribute('aria-expanded', 'true');

    const jsonRegion = screen.getByRole('region', { name: 'Raw metadata JSON' });
    expect(jsonRegion).toBeVisible();
    expect(jsonRegion).toHaveTextContent('cidrBlock');
    expect(jsonRegion).toHaveTextContent('10.0.0.0/16');

    fireEvent.click(toggle);
    expect(toggle).toHaveAttribute('aria-expanded', 'false');
    await waitFor(() => {
      expect(screen.queryByRole('region', { name: 'Raw metadata JSON' })).not.toBeInTheDocument();
    });

    fireEvent.click(toggle);
    expect(toggle).toHaveAttribute('aria-expanded', 'true');
    expect(screen.getByRole('region', { name: 'Raw metadata JSON' })).toBeVisible();
  });
});
