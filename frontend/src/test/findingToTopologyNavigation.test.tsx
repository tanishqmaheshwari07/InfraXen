import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ResourceInspectorPane } from '@/components/ide/ResourceInspectorPane';
import { InsightFindingDrawer } from '@/components/insights/InsightFindingDrawer';
import { CloudInventoryPage } from '@/pages/CloudInventoryPage';
import { TopologyPage } from '@/pages/TopologyPage';
import { cloudConnectionService } from '@/services/cloudConnectionService';
import { dashboardService, type CloudConnectionSummary, type GraphNodeSummary } from '@/services/dashboardService';
import { findingsService } from '@/services/findingsService';
import { inventoryService, type CloudResourceItem, type GraphWithEdgesResponse } from '@/services/inventoryService';
import { organizationService } from '@/services/organizationService';
import { topologyService } from '@/services/topologyService';
import { useAuthStore } from '@/stores/authStore';
import { useUiStore } from '@/stores/uiStore';
import { renderWithProviders, seedAuthenticatedSession } from '@/test/testUtils';
import type { CloudFindingResponse, PagedResponse } from '@/types/findings';

const RES_1_ID = '11111111-1111-4111-8111-111111111111';
const RES_2_ID = '22222222-2222-4222-8222-222222222222';
const MISSING_RES_ID = '99999999-9999-4999-8999-999999999999';
const CONN_1_ID = '33333333-3333-4333-8333-333333333333';

function makeFinding(overrides: Partial<CloudFindingResponse> = {}): CloudFindingResponse {
  return {
    id: 'finding-1',
    organizationId: 'org-1',
    cloudConnectionId: CONN_1_ID,
    resourceId: RES_1_ID,
    ruleId: 'EC2_PUBLIC_EXPOSURE_PATH',
    findingType: 'NETWORK_EXPOSURE',
    severity: 'CRITICAL',
    title: 'EC2 exposed to internet',
    description: 'Confirmed public exposure path.',
    status: 'OPEN',
    evidence: { publicIp: '203.0.113.10' },
    firstDetectedAt: '2026-01-01T00:00:00Z',
    lastDetectedAt: '2026-01-02T00:00:00Z',
    lastEvaluatedAt: '2026-01-02T00:00:00Z',
    resolvedAt: null,
    createdAt: '2026-01-01T00:00:00Z',
    updatedAt: '2026-01-02T00:00:00Z',
    ...overrides,
  };
}

function makeResource(id: string, name: string): CloudResourceItem {
  return {
    id,
    cloudConnectionId: CONN_1_ID,
    provider: 'AWS',
    resourceType: 'EC2_INSTANCE',
    externalResourceId: `i-${id.slice(0, 6)}`,
    resourceName: name,
    region: 'ap-south-1',
    status: 'running',
    lifecycleStatus: 'ACTIVE',
    discoveredAt: '2026-01-01T00:00:00Z',
    lastSeenAt: '2026-01-02T00:00:00Z',
    lastSuccessfulSyncAt: '2026-01-02T00:00:00Z',
    createdAt: '2026-01-01T00:00:00Z',
    updatedAt: '2026-01-02T00:00:00Z',
    details: { instanceType: 't3.micro' },
  };
}

const sampleConnections: CloudConnectionSummary[] = [
  {
    id: CONN_1_ID,
    provider: 'AWS',
    connectionName: 'AWS Mumbai Lab',
    roleArn: 'arn:aws:iam::111122223333:role/ReadOnly',
    region: 'ap-south-1',
    accountId: '111122223333',
    status: 'ACTIVE',
    lastVerifiedAt: '2026-01-01T00:00:00Z',
    createdAt: '2026-01-01T00:00:00Z',
  },
];

const sampleGraph: GraphWithEdgesResponse = {
  organizationId: 'org-1',
  cloudConnectionId: CONN_1_ID,
  lifecycleFilter: 'ACTIVE',
  nodeCount: 2,
  edgeCount: 1,
  truncated: false,
  countsByResourceType: { EC2_INSTANCE: 1, VPC: 1 },
  countsByLifecycleStatus: { ACTIVE: 2 },
  nodes: [
    {
      id: RES_1_ID,
      cloudConnectionId: CONN_1_ID,
      provider: 'AWS',
      resourceType: 'EC2_INSTANCE',
      externalResourceId: 'i-web01',
      label: 'web-01',
      region: 'ap-south-1',
      status: 'running',
      lifecycleStatus: 'ACTIVE',
    } satisfies GraphNodeSummary,
    {
      id: RES_2_ID,
      cloudConnectionId: CONN_1_ID,
      provider: 'AWS',
      resourceType: 'VPC',
      externalResourceId: 'vpc-01',
      label: 'main-vpc',
      region: 'ap-south-1',
      status: 'available',
      lifecycleStatus: 'ACTIVE',
    } satisfies GraphNodeSummary,
  ],
  edges: [
    {
      id: 'edge-1',
      cloudConnectionId: CONN_1_ID,
      sourceResourceId: RES_1_ID,
      targetResourceId: RES_2_ID,
      relationshipType: 'RUNS_IN_VPC',
      metadata: {},
    },
  ],
};

function makeEmptyFindingsPage(): PagedResponse<CloudFindingResponse> {
  return {
    content: [],
    page: 0,
    size: 100,
    totalElements: 0,
    totalPages: 0,
    first: true,
    last: true,
    hasNext: false,
    hasPrevious: false,
  };
}

describe('Phase 3.3 Chunk 4 — Finding-to-Topology Navigation', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
    seedAuthenticatedSession('org-1', 'user-1');
    useUiStore.setState({ selectedInspectorResourceId: null, inspectorOpen: false });

    vi.spyOn(dashboardService, 'getOrganizations').mockResolvedValue([
      {
        id: 'org-1',
        name: 'Alpha Org',
        slug: 'alpha-org',
        createdAt: '2026-01-01T00:00:00Z',
        updatedAt: '2026-01-01T00:00:00Z',
      },
      {
        id: 'org-2',
        name: 'Beta Org',
        slug: 'beta-org',
        createdAt: '2026-01-01T00:00:00Z',
        updatedAt: '2026-01-01T00:00:00Z',
      },
    ]);

    vi.spyOn(cloudConnectionService, 'getConnections').mockImplementation(async (orgId) =>
      orgId === 'org-1' ? sampleConnections : [],
    );
    vi.spyOn(organizationService, 'listMembers').mockResolvedValue([]);
    vi.spyOn(topologyService, 'getResourceGraph').mockResolvedValue(sampleGraph);
    vi.spyOn(inventoryService, 'getConnectionGraph').mockResolvedValue(sampleGraph);
    vi.spyOn(inventoryService, 'getResources').mockResolvedValue({
      content: [makeResource(RES_1_ID, 'web-01')],
      page: 0,
      size: 20,
      totalElements: 1,
      totalPages: 1,
      first: true,
      last: true,
      hasNext: false,
      hasPrevious: false,
    });
  });

  it('provides View Resource and View in Topology links for resource findings and omits them for connection findings', async () => {
    const connMap = new Map([[CONN_1_ID, sampleConnections[0]]]);
    vi.spyOn(findingsService, 'getFindingDetails')
      .mockResolvedValueOnce(makeFinding())
      .mockResolvedValueOnce(makeFinding({ id: 'f-conn', resourceId: null }));

    const queryClient = new QueryClient({
      defaultOptions: { queries: { retry: false } },
    });
    const { rerender } = render(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter>
          <InsightFindingDrawer
            open
            organizationId="org-1"
            organizationName="Alpha Org"
            findingId="finding-1"
            connectionsById={connMap}
            onClose={vi.fn()}
            onViewResource={vi.fn()}
          />
        </MemoryRouter>
      </QueryClientProvider>,
    );

    const topologyLink = await screen.findByRole('link', { name: /View in Topology/i });
    expect(topologyLink).toHaveAttribute(
      'href',
      `/app/topology?resourceId=${RES_1_ID}&cloudConnectionId=${CONN_1_ID}`,
    );
    expect(screen.getByRole('button', { name: /View Resource/i })).toBeInTheDocument();

    rerender(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter>
          <InsightFindingDrawer
            open
            organizationId="org-1"
            organizationName="Alpha Org"
            findingId="f-conn"
            connectionsById={connMap}
            onClose={vi.fn()}
            onViewResource={vi.fn()}
          />
        </MemoryRouter>
      </QueryClientProvider>,
    );

    expect(
      await screen.findByText(/no individual cloud resource is associated/i),
    ).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: /View in Topology/i })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /View Resource/i })).not.toBeInTheDocument();
  });

  it('links ResourceInspectorPane to scoped topology and navigates between connected resources', async () => {
    useUiStore.setState({ selectedInspectorResourceId: RES_1_ID, inspectorOpen: true });
    vi.spyOn(inventoryService, 'getResourceDetails').mockResolvedValue(
      makeResource(RES_1_ID, 'web-01'),
    );
    vi.spyOn(findingsService, 'getFindings').mockResolvedValue(makeEmptyFindingsPage());

    renderWithProviders(<ResourceInspectorPane organizationId="org-1" />);

    const topologyLink = await screen.findByRole('link', { name: /View in Topology/i });
    expect(topologyLink).toHaveAttribute(
      'href',
      `/app/topology?resourceId=${RES_1_ID}&cloudConnectionId=${CONN_1_ID}`,
    );

    // Click connected peer resource in Graph Relationships -> selects peer in inspector
    fireEvent.click(await screen.findByRole('button', { name: /RUNS_IN_VPC/i }));
    expect(useUiStore.getState().selectedInspectorResourceId).toBe(RES_2_ID);
  });

  it('auto-selects resource from topology URL param, syncs inspector, and stays usable when risk API fails', async () => {
    vi.spyOn(findingsService, 'getFindings').mockRejectedValue(new Error('Risk API down'));

    renderWithProviders(<TopologyPage />, {
      initialEntries: [`/app/topology?resourceId=${RES_1_ID}&cloudConnectionId=${CONN_1_ID}`],
    });

    await waitFor(() => {
      expect(useUiStore.getState().selectedInspectorResourceId).toBe(RES_1_ID);
    });
    expect(await screen.findByText('Risk data unavailable')).toBeInTheDocument();

    // Organization switch clears selected resource and prevents stale org data
    act(() => {
      useAuthStore.getState().setActiveOrganizationId('org-2');
    });
    await waitFor(() => {
      expect(useUiStore.getState().selectedInspectorResourceId).toBeNull();
    });
  });

  it('shows clear notice when requested topology resource is missing and ignores invalid UUIDs', async () => {
    vi.spyOn(findingsService, 'getFindings').mockResolvedValue(makeEmptyFindingsPage());

    renderWithProviders(<TopologyPage />, {
      initialEntries: [`/app/topology?resourceId=${MISSING_RES_ID}`],
    });

    expect(
      await screen.findByText(/is not present in the current topology scope/i),
    ).toBeInTheDocument();
    expect(useUiStore.getState().selectedInspectorResourceId).toBeNull();

    // Invalid UUID on /app/resources does not crash or select bogus ID
    renderWithProviders(<CloudInventoryPage />, {
      initialEntries: ['/app/resources?resourceId=not-a-valid-uuid'],
    });
    expect(await screen.findByRole('heading', { name: 'Cloud Resource Inventory' })).toBeInTheDocument();
    expect(useUiStore.getState().selectedInspectorResourceId).toBeNull();

    // Valid UUID on /app/resources syncs inspector selection
    renderWithProviders(<CloudInventoryPage />, {
      initialEntries: [`/app/resources?resourceId=${RES_1_ID}`],
    });
    await waitFor(() => {
      expect(useUiStore.getState().selectedInspectorResourceId).toBe(RES_1_ID);
    });
  });
});
