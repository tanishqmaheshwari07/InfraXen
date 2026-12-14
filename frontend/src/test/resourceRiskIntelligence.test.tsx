import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, fireEvent, render, renderHook, screen, waitFor, within } from '@testing-library/react';
import type { ReactNode } from 'react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ResourceInspectorPane } from '@/components/ide/ResourceInspectorPane';
import { EvidenceViewer } from '@/components/insights/EvidenceViewer';
import { useUpdateFindingStatus } from '@/hooks/useFindings';
import { resourceRiskKeys } from '@/hooks/useResourceRiskFindings';
import { cloudConnectionService } from '@/services/cloudConnectionService';
import { findingsService } from '@/services/findingsService';
import { inventoryService, type CloudResourceItem } from '@/services/inventoryService';
import { organizationService } from '@/services/organizationService';
import { useUiStore } from '@/stores/uiStore';
import { renderWithProviders, seedAuthenticatedSession } from '@/test/testUtils';
import type { CloudFindingResponse, PagedResponse } from '@/types/findings';

function makeResource(overrides: Partial<CloudResourceItem> = {}): CloudResourceItem {
  return {
    id: 'res-1',
    cloudConnectionId: 'conn-1',
    provider: 'AWS',
    resourceType: 'EC2_INSTANCE',
    externalResourceId: 'i-web01',
    resourceName: 'web-01',
    region: 'ap-south-1',
    status: 'running',
    lifecycleStatus: 'ACTIVE',
    discoveredAt: '2026-01-01T00:00:00Z',
    lastSeenAt: '2026-01-02T00:00:00Z',
    lastSuccessfulSyncAt: '2026-01-02T00:00:00Z',
    createdAt: '2026-01-01T00:00:00Z',
    updatedAt: '2026-01-02T00:00:00Z',
    details: { instanceType: 't3.micro' },
    ...overrides,
  };
}

function makeFinding(overrides: Partial<CloudFindingResponse> = {}): CloudFindingResponse {
  return {
    id: 'finding-1',
    organizationId: 'org-1',
    cloudConnectionId: 'conn-1',
    resourceId: 'res-1',
    ruleId: 'EC2_PUBLIC_EXPOSURE_PATH',
    findingType: 'NETWORK_EXPOSURE',
    severity: 'CRITICAL',
    title: 'EC2 exposed to internet: web-01',
    description: 'Running EC2 instance has public exposure path via IGW and SG.',
    status: 'OPEN',
    evidence: { publicIp: '203.0.113.10', internetGatewayId: 'igw-1' },
    firstDetectedAt: '2026-01-01T00:00:00Z',
    lastDetectedAt: '2026-01-02T00:00:00Z',
    lastEvaluatedAt: '2026-01-02T00:00:00Z',
    resolvedAt: null,
    createdAt: '2026-01-01T00:00:00Z',
    updatedAt: '2026-01-02T00:00:00Z',
    ...overrides,
  };
}

function makePage(content: CloudFindingResponse[]): PagedResponse<CloudFindingResponse> {
  return {
    content,
    page: 0,
    size: 100,
    totalElements: content.length,
    totalPages: content.length > 0 ? 1 : 0,
    first: true,
    last: true,
    hasNext: false,
    hasPrevious: false,
  };
}

describe('ResourceRiskIntelligence in ResourceInspectorPane', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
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

    vi.spyOn(organizationService, 'listMembers').mockResolvedValue([
      {
        userId: 'user-1',
        name: 'Admin User',
        email: 'admin@infraxen.io',
        role: 'ADMIN',
        joinedAt: '2026-01-01T00:00:00Z',
      },
    ]);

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
  });

  it('shows no-active-findings state when resource has zero active findings (even if RESOLVED exists)', async () => {
    vi.spyOn(inventoryService, 'getResourceDetails').mockResolvedValue(makeResource());
    vi.spyOn(findingsService, 'getFindings').mockResolvedValue(
      makePage([makeFinding({ id: 'f-res', status: 'RESOLVED' })]),
    );

    renderWithProviders(<ResourceInspectorPane organizationId="org-1" />);

    const riskSection = await screen.findByLabelText('Resource Risk Intelligence');
    expect(await within(riskSection).findByText('No active findings detected')).toBeInTheDocument();
    expect(within(riskSection).getByText(/Resolved findings are excluded/i)).toBeInTheDocument();
  });

  it('displays highest severity, OPEN/ACKNOWLEDGED counts, evidence, drawer inspection, and status invalidation', async () => {
    vi.spyOn(inventoryService, 'getResourceDetails').mockResolvedValue(makeResource());
    const openCrit = makeFinding({ id: 'f-crit', severity: 'CRITICAL', status: 'OPEN' });
    const ackMed = makeFinding({
      id: 'f-med',
      ruleId: 'EC2_UNENCRYPTED_ATTACHED_EBS',
      findingType: 'DATA_PROTECTION',
      severity: 'MEDIUM',
      status: 'ACKNOWLEDGED',
      title: 'Unencrypted EBS volume attached',
      evidence: { attachedVolumeIds: ['vol-1'] },
    });

    const findingsSpy = vi
      .spyOn(findingsService, 'getFindings')
      .mockImplementation(async (_orgId, params) =>
        params?.status === 'ACKNOWLEDGED' ? makePage([ackMed]) : makePage([openCrit]),
      );
    vi.spyOn(findingsService, 'getFindingDetails').mockResolvedValue(openCrit);
    vi.spyOn(findingsService, 'updateFindingStatus').mockResolvedValue({
      ...openCrit,
      status: 'ACKNOWLEDGED',
    });

    renderWithProviders(<ResourceInspectorPane organizationId="org-1" />);

    const riskSection = await screen.findByLabelText('Resource Risk Intelligence');
    expect(await within(riskSection).findByTestId('inspector-risk-severity')).toHaveTextContent(
      'CRITICAL',
    );
    expect(within(riskSection).getByTestId('inspector-open-count')).toHaveTextContent('1 Open');
    expect(within(riskSection).getByTestId('inspector-ack-count')).toHaveTextContent('1 Ack');
    expect(
      within(riskSection).getByText(/not confirmed exploitation or compromise/i),
    ).toBeInTheDocument();

    // Expand inline EvidenceViewer
    const showEvidenceButtons = within(riskSection).getAllByRole('button', {
      name: /Show Evidence/i,
    });
    fireEvent.click(showEvidenceButtons[0]);
    expect(within(riskSection).getByText('203.0.113.10')).toBeInTheDocument();

    // Click Inspect -> opens InsightFindingDrawer and Acknowledge invalidates resource risk query
    const callsBeforeAck = findingsSpy.mock.calls.length;
    const inspectButtons = within(riskSection).getAllByRole('button', { name: 'Inspect' });
    fireEvent.click(inspectButtons[0]);

    const dialog = await screen.findByRole('dialog', { name: 'Infrastructure finding details' });
    fireEvent.click(within(dialog).getByRole('button', { name: 'Acknowledge' }));
    await waitFor(() => {
      expect(findingsSpy.mock.calls.length).toBeGreaterThan(callsBeforeAck);
    });
  });

  it('keeps resource details usable when risk API fails and isolates resource and org switches', async () => {
    vi.spyOn(inventoryService, 'getResourceDetails').mockImplementation(async (orgId, resId) =>
      makeResource({
        id: resId,
        resourceName: `${orgId}-${resId}`,
      }),
    );
    const findingsSpy = vi
      .spyOn(findingsService, 'getFindings')
      .mockRejectedValueOnce(new Error('Risk service error'))
      .mockRejectedValueOnce(new Error('Risk service error'))
      .mockResolvedValue(makePage([]));

    renderWithProviders(<ResourceInspectorPane organizationId="org-1" />);

    // Resource details remain visible even when risk API fails
    expect(await screen.findByText('t3.micro')).toBeInTheDocument();
    const riskSection = screen.getByLabelText('Resource Risk Intelligence');
    expect(await within(riskSection).findByText('Risk service error')).toBeInTheDocument();

    // Retry Risk succeeds
    fireEvent.click(within(riskSection).getByRole('button', { name: 'Retry Risk' }));
    await waitFor(() => {
      expect(within(riskSection).getByText('No active findings detected')).toBeInTheDocument();
    });

    // Switching resource fetches risk for new resource
    act(() => {
      useUiStore.getState().setSelectedInspectorResourceId('res-2');
    });
    await waitFor(() => {
      expect(findingsSpy).toHaveBeenCalledWith(
        'org-1',
        expect.objectContaining({ resourceId: 'res-2' }),
      );
    });

    // Switching organization fetches risk for new organization via fresh mount inside Router
    renderWithProviders(<ResourceInspectorPane organizationId="org-2" />);
    await waitFor(() => {
      expect(findingsSpy).toHaveBeenCalledWith(
        'org-2',
        expect.objectContaining({ resourceId: 'res-2' }),
      );
    });
  });

  it('displays true backend totals and partial-result warning when findings exceed 100', async () => {
    vi.spyOn(inventoryService, 'getResourceDetails').mockResolvedValue(makeResource());
    const openCrit = makeFinding({ id: 'f-crit', severity: 'CRITICAL', status: 'OPEN' });
    const ackLow = makeFinding({ id: 'f-ack', severity: 'LOW', status: 'ACKNOWLEDGED' });

    vi.spyOn(findingsService, 'getFindings').mockImplementation(async (_orgId, params) => {
      if (params?.status === 'ACKNOWLEDGED') {
        return {
          ...makePage([ackLow]),
          totalElements: 5,
          hasNext: true,
        };
      }
      return {
        ...makePage([openCrit]),
        totalElements: 120,
        hasNext: true,
      };
    });

    renderWithProviders(<ResourceInspectorPane organizationId="org-1" />);

    const riskSection = await screen.findByLabelText('Resource Risk Intelligence');
    expect(await within(riskSection).findByTestId('inspector-open-count')).toHaveTextContent(
      '120 Open',
    );
    expect(within(riskSection).getByTestId('inspector-ack-count')).toHaveTextContent('5 Ack');
    expect(within(riskSection).getByTestId('inspector-partial-notice')).toHaveTextContent(
      /Showing 2 of 125 active findings/i,
    );
  });

  it('invalidates only the active organization resource-risk cache on status mutation', async () => {
    const queryClient = new QueryClient({
      defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
    });
    const invalidateSpy = vi.spyOn(queryClient, 'invalidateQueries');
    vi.spyOn(findingsService, 'updateFindingStatus').mockResolvedValue(
      makeFinding({ status: 'ACKNOWLEDGED' }),
    );

    const wrapper = ({ children }: { children: ReactNode }) => (
      <QueryClientProvider client={queryClient}>{children}</QueryClientProvider>
    );

    const { result } = renderHook(() => useUpdateFindingStatus('org-1'), { wrapper });
    await act(async () => {
      await result.current.mutateAsync({ findingId: 'finding-1', status: 'ACKNOWLEDGED' });
    });

    expect(invalidateSpy).toHaveBeenCalledWith({
      queryKey: resourceRiskKeys.all('org-1'),
    });
    expect(invalidateSpy).not.toHaveBeenCalledWith({
      queryKey: resourceRiskKeys.all('org-2'),
    });
  });

  it('closes drawer and ignores stale in-flight finding details when switching resources or organizations', async () => {
    vi.spyOn(inventoryService, 'getResourceDetails').mockImplementation(async (_orgId, resId) =>
      makeResource({ id: resId, resourceName: `node-${resId}` }),
    );
    const findingRes1 = makeFinding({
      id: 'finding-res1',
      resourceId: 'res-1',
      title: 'Res1 Secret Finding',
      evidence: { marker: 'RES1_EVIDENCE_ONLY' },
    });
    vi.spyOn(findingsService, 'getFindings').mockImplementation(async (_orgId, params) => {
      if (params?.resourceId === 'res-1' && params?.status === 'OPEN') {
        return makePage([findingRes1]);
      }
      return makePage([]);
    });

    let resolveInFlight!: (value: CloudFindingResponse) => void;
    vi.spyOn(findingsService, 'getFindingDetails').mockImplementation(
      () =>
        new Promise<CloudFindingResponse>((resolve) => {
          resolveInFlight = resolve;
        }),
    );

    const queryClient = new QueryClient({
      defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
    });
    const { rerender } = render(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter>
          <ResourceInspectorPane organizationId="org-1" />
        </MemoryRouter>
      </QueryClientProvider>,
    );

    const riskSection = await screen.findByLabelText('Resource Risk Intelligence');
    const inspectBtn = await within(riskSection).findByRole('button', { name: 'Inspect' });
    fireEvent.click(inspectBtn);

    expect(
      await screen.findByRole('dialog', { name: 'Infrastructure finding details' }),
    ).toBeInTheDocument();

    // Switch resource while detail request is in-flight -> drawer closes
    act(() => {
      useUiStore.getState().setSelectedInspectorResourceId('res-2');
    });
    await waitFor(() => {
      expect(
        screen.queryByRole('dialog', { name: 'Infrastructure finding details' }),
      ).not.toBeInTheDocument();
    });

    // Resolve stale in-flight response -> old evidence never appears
    act(() => {
      resolveInFlight(findingRes1);
    });
    expect(screen.queryByText('RES1_EVIDENCE_ONLY')).not.toBeInTheDocument();

    // Open drawer again on res-1, then switch organization -> drawer closes
    act(() => {
      useUiStore.getState().setSelectedInspectorResourceId('res-1');
    });
    const riskSectionAgain = await screen.findByLabelText('Resource Risk Intelligence');
    fireEvent.click(await within(riskSectionAgain).findByRole('button', { name: 'Inspect' }));
    expect(
      await screen.findByRole('dialog', { name: 'Infrastructure finding details' }),
    ).toBeInTheDocument();

    rerender(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter>
          <ResourceInspectorPane organizationId="org-2" />
        </MemoryRouter>
      </QueryClientProvider>,
    );
    await waitFor(() => {
      expect(
        screen.queryByRole('dialog', { name: 'Infrastructure finding details' }),
      ).not.toBeInTheDocument();
    });
  });

  it('hardens EvidenceViewer against XSS strings, circular depth>=6 objects, and large arrays', () => {
    const deepCircular: Record<string, unknown> = {};
    deepCircular.self = deepCircular;

    const largeItems = Array.from({ length: 65 }, (_, i) => `item-${i}`);
    const payload: Record<string, unknown> = {
      xssAttempt: '<script>window.__xss=true</script>',
      items: largeItems,
      l1: { l2: { l3: { l4: { l5: { l6: deepCircular } } } } },
    };

    const { container } = render(<EvidenceViewer evidence={payload} />);
    expect(container.querySelector('script')).toBeNull();
    expect(screen.getByText('<script>window.__xss=true</script>')).toBeInTheDocument();
    expect(screen.getByText(/15 more items omitted/i)).toBeInTheDocument();
    expect(screen.getByText('[Unserializable evidence payload]')).toBeInTheDocument();
  });

  it('does not fetch findings when organizationId or selected resource is missing', () => {
    const findingsSpy = vi.spyOn(findingsService, 'getFindings');
    useUiStore.setState({ selectedInspectorResourceId: null, inspectorOpen: true });

    renderWithProviders(<ResourceInspectorPane organizationId="org-1" />);
    expect(screen.getByText('No resource selected')).toBeInTheDocument();
    expect(findingsSpy).not.toHaveBeenCalled();
  });
});
