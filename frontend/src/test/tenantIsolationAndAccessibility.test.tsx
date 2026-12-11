import { useState } from 'react';
import { fireEvent, screen, waitFor } from '@testing-library/react';
import { Route, Routes } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { buildTopologyLayout } from '@/components/topology/topologyLayout';
import { Modal } from '@/components/ui';
import { AppShell } from '@/layouts/AppShell';
import { CloudInventoryPage } from '@/pages/CloudInventoryPage';
import { cloudConnectionService } from '@/services/cloudConnectionService';
import { dashboardService, type GraphNodeSummary } from '@/services/dashboardService';
import { inventoryService, type GraphEdgeItem } from '@/services/inventoryService';
import { organizationService } from '@/services/organizationService';
import { useAuthStore } from '@/stores/authStore';
import { useUiStore } from '@/stores/uiStore';
import { renderWithProviders, seedAuthenticatedSession } from '@/test/testUtils';

function ModalHarness() {
  const [open, setOpen] = useState(false);
  return (
    <div>
      <button type="button" onClick={() => setOpen(true)}>
        Open Modal Trigger
      </button>
      <Modal open={open} onClose={() => setOpen(false)} title="Test Dialog">
        <button type="button" onClick={() => setOpen(false)}>
          Inner Action
        </button>
      </Modal>
    </div>
  );
}

describe('Tenant isolation, accessibility, and topology layout', () => {
  beforeEach(() => {
    seedAuthenticatedSession('org-1', 'user-1');

    vi.spyOn(dashboardService, 'getOrganizations').mockResolvedValue([
      {
        id: 'org-1',
        name: 'Org One',
        slug: 'org-one',
        createdAt: '2026-01-01T00:00:00Z',
        updatedAt: '2026-01-01T00:00:00Z',
      },
      {
        id: 'org-2',
        name: 'Org Two',
        slug: 'org-two',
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

    vi.spyOn(cloudConnectionService, 'getConnections').mockResolvedValue([]);
    vi.spyOn(inventoryService, 'getResources').mockResolvedValue({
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

  it('resets selectedInspectorResourceId and remounts workspace on organization switch', async () => {
    useUiStore.setState({ selectedInspectorResourceId: 'res-from-org-1', mobileInspectorOpen: true });

    vi.spyOn(organizationService, 'switchOrganization').mockResolvedValue({
      organizationId: 'org-2',
      name: 'Org Two',
      slug: 'org-two',
      role: 'OWNER',
    });

    function TenantProbe() {
      const activeOrgId = useAuthStore((s) => s.activeOrganizationId);
      return <div data-testid="active-org-probe">{activeOrgId}</div>;
    }

    renderWithProviders(
      <Routes>
        <Route path="/app" element={<AppShell />}>
          <Route index element={<TenantProbe />} />
        </Route>
      </Routes>,
      { initialEntries: ['/app'] },
    );

    const orgSelect = await screen.findByLabelText('Select organization');
    fireEvent.change(orgSelect, { target: { value: 'org-2' } });

    await waitFor(() => {
      expect(screen.getByTestId('active-org-probe').textContent).toBe('org-2');
    });
    expect(useUiStore.getState().selectedInspectorResourceId).toBeNull();
    expect(useUiStore.getState().mobileInspectorOpen).toBe(false);
  });

  it('closes Modal on Escape and restores focus to triggering element', async () => {
    renderWithProviders(<ModalHarness />);

    const trigger = screen.getByRole('button', { name: 'Open Modal Trigger' });
    trigger.focus();
    expect(document.activeElement).toBe(trigger);

    fireEvent.click(trigger);
    expect(await screen.findByRole('dialog', { name: 'Test Dialog' })).toBeInTheDocument();

    fireEvent.keyDown(window, { key: 'Escape' });
    await waitFor(() => {
      expect(screen.queryByRole('dialog', { name: 'Test Dialog' })).not.toBeInTheDocument();
    });
    expect(document.activeElement).toBe(trigger);
  });

  it('supports keyboard activation on mobile inventory resource cards', async () => {
    vi.spyOn(dashboardService, 'getInventoryCount').mockResolvedValue(1);
    vi.spyOn(dashboardService, 'getResourceGraph').mockResolvedValue({
      organizationId: 'org-1',
      cloudConnectionId: null,
      lifecycleFilter: 'ACTIVE',
      nodeCount: 1,
      edgeCount: 0,
      truncated: false,
      countsByResourceType: { VPC: 1 },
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
    ]);
    vi.spyOn(inventoryService, 'getResources').mockResolvedValue({
      content: [
        {
          id: 'res-vpc-1',
          cloudConnectionId: 'conn-1',
          provider: 'AWS',
          resourceType: 'VPC',
          externalResourceId: 'vpc-001',
          resourceName: 'core-vpc',
          region: 'ap-south-1',
          status: 'available',
          lifecycleStatus: 'ACTIVE',
          details: {},
          discoveredAt: '2026-01-02T00:00:00Z',
          lastSeenAt: '2026-01-02T00:00:00Z',
          lastSuccessfulSyncAt: '2026-01-02T00:00:00Z',
          createdAt: '2026-01-01T00:00:00Z',
          updatedAt: '2026-01-02T00:00:00Z',
        },
      ],
      page: 0,
      size: 20,
      totalElements: 1,
      totalPages: 1,
      first: true,
      last: true,
      hasNext: false,
      hasPrevious: false,
    });

    renderWithProviders(<CloudInventoryPage />, { initialEntries: ['/app/resources'] });

    const mobileCard = await screen.findByRole('button', { name: /Inspect core-vpc \(VPC\)/i });
    expect(mobileCard).toHaveAttribute('tabIndex', '0');

    fireEvent.keyDown(mobileCard, { key: 'Enter' });
    expect(useUiStore.getState().selectedInspectorResourceId).toBe('res-vpc-1');
  });

  it('builds deterministic non-overlapping topology layout separating connected clusters and standalone nodes', () => {
    const makeNode = (id: string, resourceType: string, label: string): GraphNodeSummary => ({
      id,
      cloudConnectionId: 'conn-1',
      provider: 'AWS',
      resourceType,
      externalResourceId: id,
      label,
      region: 'ap-south-1',
      status: 'active',
      lifecycleStatus: 'ACTIVE',
    });

    const nodes: GraphNodeSummary[] = [
      makeNode('vpc-a', 'VPC', 'vpc-alpha'),
      makeNode('ec2-a', 'EC2_INSTANCE', 'app-alpha'),
      makeNode('vpc-b', 'VPC', 'vpc-beta'),
      makeNode('ec2-b', 'EC2_INSTANCE', 'app-beta'),
      makeNode('s3-solo', 'S3_BUCKET', 'archive-bucket'),
    ];

    const edges: GraphEdgeItem[] = [
      {
        id: 'e1',
        cloudConnectionId: 'conn-1',
        sourceResourceId: 'ec2-a',
        targetResourceId: 'vpc-a',
        relationshipType: 'RUNS_IN_VPC',
        metadata: {},
      },
      {
        id: 'e2',
        cloudConnectionId: 'conn-1',
        sourceResourceId: 'ec2-b',
        targetResourceId: 'vpc-b',
        relationshipType: 'RUNS_IN_VPC',
        metadata: {},
      },
    ];

    const layout1 = buildTopologyLayout(nodes, edges);
    const layout2 = buildTopologyLayout([...nodes].reverse(), [...edges].reverse());

    expect(layout1.flowNodes.map((n) => ({ id: n.id, position: n.position }))).toEqual(
      layout2.flowNodes.map((n) => ({ id: n.id, position: n.position })),
    );

    const posById = new Map(layout1.flowNodes.map((n) => [n.id, n.position]));
    // Connected components sit in separate horizontal columns; standalone shelf sits below
    expect(posById.get('vpc-a')!.x).not.toBe(posById.get('vpc-b')!.x);
    expect(posById.get('s3-solo')!.y).toBeGreaterThan(posById.get('ec2-a')!.y);
    expect(posById.get('ec2-a')!.y).toBeGreaterThan(posById.get('vpc-a')!.y);
  });
});
