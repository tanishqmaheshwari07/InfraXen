import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { buildNodeRiskMap } from '@/components/topology/topologyRisk';
import { TopologyPage } from '@/pages/TopologyPage';
import { cloudConnectionService } from '@/services/cloudConnectionService';
import { dashboardService, type GraphNodeSummary } from '@/services/dashboardService';
import { findingsService } from '@/services/findingsService';
import type { GraphWithEdgesResponse } from '@/services/inventoryService';
import { topologyService } from '@/services/topologyService';
import { useAuthStore } from '@/stores/authStore';
import { renderWithProviders, seedAuthenticatedSession } from '@/test/testUtils';
import type { CloudFindingResponse, PagedResponse } from '@/types/findings';

function makeFinding(overrides: Partial<CloudFindingResponse>): CloudFindingResponse {
  return {
    id: 'finding-1',
    organizationId: 'org-1',
    cloudConnectionId: 'conn-1',
    resourceId: 'res-ec2',
    ruleId: 'EC2_PUBLIC_EXPOSURE_PATH',
    findingType: 'NETWORK_EXPOSURE',
    severity: 'CRITICAL',
    title: 'EC2 exposed to internet',
    description: 'Running EC2 instance has public exposure path via IGW and SG.',
    status: 'OPEN',
    evidence: {},
    firstDetectedAt: '2026-01-01T00:00:00Z',
    lastDetectedAt: '2026-01-02T00:00:00Z',
    lastEvaluatedAt: '2026-01-02T00:00:00Z',
    resolvedAt: null,
    createdAt: '2026-01-01T00:00:00Z',
    updatedAt: '2026-01-02T00:00:00Z',
    ...overrides,
  };
}

function makeGraph(nodes: GraphNodeSummary[]): GraphWithEdgesResponse {
  return {
    organizationId: 'org-1',
    cloudConnectionId: null,
    lifecycleFilter: 'ACTIVE',
    nodeCount: nodes.length,
    edgeCount: 0,
    truncated: false,
    countsByResourceType: {},
    countsByLifecycleStatus: { ACTIVE: nodes.length },
    nodes,
    edges: [],
  };
}

const sampleNodes: GraphNodeSummary[] = [
  {
    id: 'res-ec2',
    cloudConnectionId: 'conn-1',
    provider: 'AWS',
    resourceType: 'EC2_INSTANCE',
    externalResourceId: 'i-web01',
    label: 'web-01',
    region: 'ap-south-1',
    status: 'running',
    lifecycleStatus: 'ACTIVE',
  },
  {
    id: 'res-vpc',
    cloudConnectionId: 'conn-1',
    provider: 'AWS',
    resourceType: 'VPC',
    externalResourceId: 'vpc-001',
    label: 'main-vpc',
    region: 'ap-south-1',
    status: 'available',
    lifecycleStatus: 'ACTIVE',
  },
];

describe('buildNodeRiskMap', () => {
  it('picks highest active severity per resource and excludes RESOLVED and null resourceId findings', () => {
    const map = buildNodeRiskMap([
      makeFinding({ id: 'f-low', resourceId: 'res-ec2', severity: 'LOW', status: 'OPEN' }),
      makeFinding({ id: 'f-crit', resourceId: 'res-ec2', severity: 'CRITICAL', status: 'ACKNOWLEDGED' }),
      makeFinding({ id: 'f-resolved', resourceId: 'res-vpc', severity: 'HIGH', status: 'RESOLVED' }),
      makeFinding({ id: 'f-conn', resourceId: null, severity: 'INFO', status: 'OPEN' }),
    ]);

    expect(map.size).toBe(1);
    const ec2Risk = map.get('res-ec2')!;
    expect(ec2Risk.highestSeverity).toBe('CRITICAL');
    expect(ec2Risk.activeFindingCount).toBe(2);
    expect(map.has('res-vpc')).toBe(false);
  });
});

describe('TopologyPage risk-aware integration', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
    seedAuthenticatedSession('org-1', 'user-1');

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
      orgId === 'org-1'
        ? [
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
          ]
        : [],
    );

    vi.spyOn(topologyService, 'getResourceGraph').mockResolvedValue(makeGraph(sampleNodes));
  });

  it('renders risk markers on risky nodes, filters by severity, and shows risk details on selection', async () => {
    const openPage: PagedResponse<CloudFindingResponse> = {
      content: [
        makeFinding({ id: 'f-1', resourceId: 'res-ec2', severity: 'CRITICAL', status: 'OPEN' }),
      ],
      page: 0,
      size: 100,
      totalElements: 1,
      totalPages: 1,
      first: true,
      last: true,
      hasNext: false,
      hasPrevious: false,
    };
    const ackPage: PagedResponse<CloudFindingResponse> = {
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

    vi.spyOn(findingsService, 'getFindings').mockImplementation(async (_orgId, params) =>
      params?.status === 'ACKNOWLEDGED' ? ackPage : openPage,
    );

    renderWithProviders(<TopologyPage />, { initialEntries: ['/app/topology'] });

    // Risk badge appears on res-ec2; res-vpc stays neutral (no risk badge)
    expect(await screen.findByTestId('node-risk-badge-res-ec2')).toHaveTextContent('CRITICAL');
    expect(screen.queryByTestId('node-risk-badge-res-vpc')).not.toBeInTheDocument();

    // Legend shows count and filters by severity
    const legend = screen.getByLabelText('Topology risk legend and filter');
    const critBtn = within(legend).getByRole('button', { name: /CRITICAL\s*\(1\)/i });
    fireEvent.click(critBtn);
    expect(critBtn).toHaveAttribute('aria-pressed', 'true');
    expect(within(legend).getByRole('button', { name: 'Show All' })).toBeInTheDocument();

    // Clicking Show All restores unfiltered topology
    fireEvent.click(within(legend).getByRole('button', { name: 'Show All' }));
    expect(critBtn).toHaveAttribute('aria-pressed', 'false');

    // Selecting risk-marked node reveals Resource Risk Details panel
    fireEvent.click(screen.getByText('web-01'));
    const details = await screen.findByLabelText('Selected resource risk details');
    expect(within(details).getByText('EC2 exposed to internet')).toBeInTheDocument();
    expect(within(details).getByText('OPEN')).toBeInTheDocument();
    expect(within(details).getByRole('link', { name: /Inspect in Insights/i })).toHaveAttribute(
      'href',
      '/app/insights?resourceId=res-ec2',
    );
  });

  it('keeps topology usable when risk API fails and clears risk markers on org switch', async () => {
    const findingsSpy = vi
      .spyOn(findingsService, 'getFindings')
      .mockRejectedValue(new Error('Findings unavailable'));

    renderWithProviders(<TopologyPage />, { initialEntries: ['/app/topology'] });

    // Graph nodes still render even when risk API fails
    expect(await screen.findByText('web-01')).toBeInTheDocument();
    expect(screen.getByText('main-vpc')).toBeInTheDocument();
    expect(await screen.findByText('Risk data unavailable')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Retry Risk' })).toBeInTheDocument();

    // Switching organization triggers fresh org-2 queries without showing org-1 markers
    act(() => {
      useAuthStore.getState().setActiveOrganizationId('org-2');
    });

    await waitFor(() => {
      expect(findingsSpy).toHaveBeenCalledWith(
        'org-2',
        expect.objectContaining({ status: 'OPEN' }),
      );
    });
    expect(screen.queryByTestId('node-risk-badge-res-ec2')).not.toBeInTheDocument();
  });

  it('clearly flags partial topology risk findings when backend has more pages', async () => {
    vi.spyOn(findingsService, 'getFindings').mockImplementation(async (_orgId, params) => {
      if (params?.status === 'OPEN') {
        return {
          content: [makeFinding({ id: 'f-open-1', resourceId: 'res-ec2', severity: 'CRITICAL' })],
          page: 0,
          size: 100,
          totalElements: 120,
          totalPages: 2,
          first: true,
          last: false,
          hasNext: true,
          hasPrevious: false,
        };
      }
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
    });

    renderWithProviders(<TopologyPage />, { initialEntries: ['/app/topology'] });

    expect(
      await screen.findByText('Partial risk data (1 of 120 active findings)'),
    ).toBeInTheDocument();
    expect(screen.queryByText('Neutral nodes have 0 active findings')).not.toBeInTheDocument();
  });
});
