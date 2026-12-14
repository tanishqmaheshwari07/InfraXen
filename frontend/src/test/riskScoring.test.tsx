import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, fireEvent, render, renderHook, screen, waitFor, within } from '@testing-library/react';
import type { ReactNode } from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { InfrastructureRiskOverview } from '@/components/insights/InfrastructureRiskOverview';
import { riskScoreKeys, useRiskScore } from '@/hooks/useRiskScore';
import { useUpdateFindingStatus } from '@/hooks/useFindings';
import { apiClient } from '@/lib/apiClient';
import { InfrastructureInsightsPage } from '@/pages/InfrastructureInsightsPage';
import { cloudConnectionService } from '@/services/cloudConnectionService';
import { dashboardService } from '@/services/dashboardService';
import { findingsService } from '@/services/findingsService';
import { healthService } from '@/services/healthService';
import { organizationService } from '@/services/organizationService';
import { riskService } from '@/services/riskService';
import { useAuthStore } from '@/stores/authStore';
import { renderWithProviders, seedAuthenticatedSession } from '@/test/testUtils';
import type { CloudFindingResponse, CloudFindingSummaryResponse, PagedResponse } from '@/types/findings';
import type { CloudRiskScoreResponse, RiskLevel } from '@/types/risk';

function createQueryWrapper(queryClient: QueryClient) {
  return function Wrapper({ children }: { children: ReactNode }) {
    return <QueryClientProvider client={queryClient}>{children}</QueryClientProvider>;
  };
}

function makeRiskResponse(overrides: Partial<CloudRiskScoreResponse> = {}): CloudRiskScoreResponse {
  return {
    organizationId: 'org-1',
    cloudConnectionId: null,
    score: 38,
    riskLevel: 'MODERATE',
    evaluatedAt: '2026-01-02T12:00:00Z',
    rawWeightedPoints: 40,
    totalWeightedPoints: 30.5,
    activeFindingCount: 3,
    openFindingCount: 2,
    acknowledgedFindingCount: 1,
    resolvedFindingCount: 1,
    breakdownBySeverity: {
      CRITICAL: { openCount: 0, acknowledgedCount: 0, rawPoints: 0, effectivePoints: 0 },
      HIGH: { openCount: 0, acknowledgedCount: 0, rawPoints: 0, effectivePoints: 0 },
      MEDIUM: { openCount: 2, acknowledgedCount: 0, rawPoints: 30, effectivePoints: 25.5 },
      LOW: { openCount: 0, acknowledgedCount: 1, rawPoints: 5, effectivePoints: 2.5 },
      INFO: { openCount: 0, acknowledgedCount: 0, rawPoints: 0, effectivePoints: 0 },
    },
    breakdownByFindingType: {
      COST_OBSERVATION: { count: 2, effectivePoints: 25.5 },
      UNUSED_NETWORK_RESOURCE: { count: 1, effectivePoints: 2.5 },
    },
    topRiskDrivers: [
      {
        findingId: 'finding-1',
        cloudConnectionId: 'conn-1',
        resourceId: 'res-1',
        ruleId: 'EBS_POTENTIALLY_UNATTACHED',
        findingType: 'COST_OBSERVATION',
        severity: 'MEDIUM',
        status: 'OPEN',
        title: 'Potentially unattached EBS volume: vol-0abc123',
        effectivePoints: 15.0,
      },
      {
        findingId: 'finding-2',
        cloudConnectionId: 'conn-2',
        resourceId: 'res-2',
        ruleId: 'ENI_POTENTIALLY_UNUSED',
        findingType: 'UNUSED_NETWORK_RESOURCE',
        severity: 'LOW',
        status: 'ACKNOWLEDGED',
        title: 'Potentially unused network interface: eni-09876',
        effectivePoints: 2.25,
      },
    ],
    connectionBreakdown: [
      {
        cloudConnectionId: 'conn-1',
        connectionName: 'AWS Mumbai Lab',
        score: 32,
        riskLevel: 'MODERATE',
        activeFindingCount: 2,
      },
      {
        cloudConnectionId: 'conn-2',
        connectionName: 'AWS Prod Backup',
        score: 8,
        riskLevel: 'LOW',
        activeFindingCount: 1,
      },
    ],
    ...overrides,
  };
}

const sampleSummary: CloudFindingSummaryResponse = {
  organizationId: 'org-1',
  cloudConnectionId: null,
  totalFindings: 4,
  countsByStatus: { OPEN: 2, ACKNOWLEDGED: 1, RESOLVED: 1 },
  countsBySeverity: { CRITICAL: 0, HIGH: 0, MEDIUM: 2, LOW: 1, INFO: 0 },
};

const sampleFinding: CloudFindingResponse = {
  id: 'finding-1',
  organizationId: 'org-1',
  cloudConnectionId: 'conn-1',
  resourceId: 'res-1',
  ruleId: 'EBS_POTENTIALLY_UNATTACHED',
  findingType: 'COST_OBSERVATION',
  severity: 'MEDIUM',
  title: 'Potentially unattached EBS volume: vol-0abc123',
  description: 'Volume is available with no attached EC2 instances.',
  status: 'OPEN',
  evidence: { volumeId: 'vol-0abc123' },
  firstDetectedAt: '2026-01-01T10:00:00Z',
  lastDetectedAt: '2026-01-02T12:00:00Z',
  lastEvaluatedAt: '2026-01-02T12:00:00Z',
  resolvedAt: null,
  createdAt: '2026-01-01T10:00:00Z',
  updatedAt: '2026-01-02T12:00:00Z',
};

const samplePage: PagedResponse<CloudFindingResponse> = {
  content: [sampleFinding],
  page: 0,
  size: 20,
  totalElements: 1,
  totalPages: 1,
  first: true,
  last: true,
  hasNext: false,
  hasPrevious: false,
};

describe('riskService and useRiskScore', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
  });

  it('calls organization-wide and connection-scoped risk-score endpoints cleanly', async () => {
    const orgWide = makeRiskResponse();
    const connScoped = makeRiskResponse({ cloudConnectionId: 'conn-1', score: 23, riskLevel: 'MODERATE' });

    const getSpy = vi
      .spyOn(apiClient, 'get')
      .mockResolvedValueOnce({ data: orgWide })
      .mockResolvedValueOnce({ data: connScoped });

    const res1 = await riskService.getRiskScore('org-1');
    const res2 = await riskService.getRiskScore('org-1', ' conn-1 ');

    expect(res1.score).toBe(38);
    expect(res2.cloudConnectionId).toBe('conn-1');
    expect(getSpy).toHaveBeenNthCalledWith(1, '/organizations/org-1/risk-score', undefined);
    expect(getSpy).toHaveBeenNthCalledWith(2, '/organizations/org-1/risk-score', {
      params: { cloudConnectionId: 'conn-1' },
    });
  });

  it('uses scoped query keys and invalidates risk-score cache when finding status updates', async () => {
    const queryClient = new QueryClient({
      defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
    });
    const invalidateSpy = vi.spyOn(queryClient, 'invalidateQueries');
    vi.spyOn(riskService, 'getRiskScore').mockResolvedValue(makeRiskResponse());
    vi.spyOn(findingsService, 'updateFindingStatus').mockResolvedValue({
      ...sampleFinding,
      status: 'ACKNOWLEDGED',
    });

    const { result } = renderHook(
      () => ({
        risk: useRiskScore('org-1', 'conn-1'),
        mutateStatus: useUpdateFindingStatus('org-1'),
      }),
      { wrapper: createQueryWrapper(queryClient) },
    );

    await waitFor(() => expect(result.current.risk.isSuccess).toBe(true));
    expect(result.current.risk.data?.score).toBe(38);

    await act(async () => {
      await result.current.mutateStatus.mutateAsync({
        findingId: 'finding-1',
        status: 'ACKNOWLEDGED',
      });
    });

    expect(invalidateSpy).toHaveBeenCalledWith({
      queryKey: riskScoreKeys.all('org-1'),
    });
  });
});

describe('InfrastructureRiskOverview component', () => {
  it('renders loading skeleton and error retry state', () => {
    const onRetry = vi.fn();
    const { rerender } = render(
      <InfrastructureRiskOverview
        isLoading
        isError={false}
        error={null}
        isConnectionScoped={false}
        onRetry={onRetry}
        onSelectFinding={vi.fn()}
        onSelectConnection={vi.fn()}
      />,
    );

    expect(screen.getByLabelText('Loading risk overview')).toBeInTheDocument();

    rerender(
      <InfrastructureRiskOverview
        isLoading={false}
        isError
        error={{ message: 'Risk scoring unavailable' }}
        isConnectionScoped={false}
        onRetry={onRetry}
        onSelectFinding={vi.fn()}
        onSelectConnection={vi.fn()}
      />,
    );

    expect(screen.getByText('Unable to load infrastructure risk score')).toBeInTheDocument();
    expect(screen.getByText('Risk scoring unavailable')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Retry Risk Score' }));
    expect(onRetry).toHaveBeenCalledTimes(1);
  });

  it.each<[RiskLevel, number]>([
    ['LOW', 12],
    ['MODERATE', 34],
    ['HIGH', 58],
    ['CRITICAL', 82],
  ])('renders %s risk level cleanly without alarm animations', (riskLevel, score) => {
    render(
      <InfrastructureRiskOverview
        data={makeRiskResponse({ riskLevel, score })}
        isLoading={false}
        isError={false}
        error={null}
        isConnectionScoped={false}
        onRetry={vi.fn()}
        onSelectFinding={vi.fn()}
        onSelectConnection={vi.fn()}
      />,
    );

    expect(screen.getByTestId('risk-score-value')).toHaveTextContent(String(score));
    expect(screen.getByTestId('risk-level-badge')).toHaveTextContent(`${riskLevel} RISK`);
    expect(
      screen.getByText(/not a guarantee of infrastructure security/i),
    ).toBeInTheDocument();
  });

  it('renders empty findings and resolved-only states accurately', () => {
    const { rerender } = render(
      <InfrastructureRiskOverview
        data={makeRiskResponse({
          score: 0,
          riskLevel: 'LOW',
          activeFindingCount: 0,
          openFindingCount: 0,
          acknowledgedFindingCount: 0,
          resolvedFindingCount: 0,
          topRiskDrivers: [],
          connectionBreakdown: [],
        })}
        isLoading={false}
        isError={false}
        error={null}
        isConnectionScoped={false}
        onRetry={vi.fn()}
        onSelectFinding={vi.fn()}
        onSelectConnection={vi.fn()}
      />,
    );

    expect(screen.getByText('No active risk drivers detected for this scope.')).toBeInTheDocument();

    rerender(
      <InfrastructureRiskOverview
        data={makeRiskResponse({
          score: 0,
          riskLevel: 'LOW',
          activeFindingCount: 0,
          openFindingCount: 0,
          acknowledgedFindingCount: 0,
          resolvedFindingCount: 4,
          topRiskDrivers: [],
          connectionBreakdown: [],
        })}
        isLoading={false}
        isError={false}
        error={null}
        isConnectionScoped={false}
        onRetry={vi.fn()}
        onSelectFinding={vi.fn()}
        onSelectConnection={vi.fn()}
      />,
    );

    expect(
      screen.getByText('All 4 detected findings are resolved. Current active risk score is 0.'),
    ).toBeInTheDocument();
  });
});

describe('InfrastructureInsightsPage risk score integration', () => {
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
            {
              id: 'conn-2',
              provider: 'AWS',
              connectionName: 'AWS Prod Backup',
              roleArn: 'arn:aws:iam::111122223333:role/ReadOnlyBackup',
              region: 'us-east-1',
              accountId: '111122223333',
              status: 'ACTIVE',
              lastVerifiedAt: '2026-01-01T00:00:00Z',
              createdAt: '2026-01-01T00:00:00Z',
            },
          ]
        : [],
    );

    vi.spyOn(organizationService, 'listMembers').mockResolvedValue([
      {
        userId: 'user-1',
        name: 'Admin User',
        email: 'admin@infraxen.io',
        role: 'ADMIN',
        joinedAt: '2026-01-01T00:00:00Z',
      },
    ]);

    vi.spyOn(findingsService, 'getFindingsSummary').mockResolvedValue(sampleSummary);
    vi.spyOn(findingsService, 'getFindings').mockResolvedValue(samplePage);
    vi.spyOn(findingsService, 'getFindingDetails').mockResolvedValue(sampleFinding);
    vi.spyOn(healthService, 'getHealthOverview').mockResolvedValue({
      organizationId: 'org-1',
      cloudConnectionId: null,
      riskScore: 38,
      riskLevel: 'MODERATE',
      evaluatedAt: '2026-01-02T12:00:00Z',
      activeResourcesCount: 10,
      staleResourcesCount: 0,
      deletedResourcesCount: 0,
      activeFindingsCount: 3,
      openFindingsCount: 2,
      acknowledgedFindingsCount: 1,
      resolvedFindingsCount: 1,
      criticalFindingsCount: 0,
      highFindingsCount: 0,
      connectionCount: 2,
      staleConnectionCount: 0,
      syncStatus: 'SUCCESS',
      lastSuccessfulSyncAt: '2026-01-02T11:30:00Z',
      lastSyncAttemptAt: '2026-01-02T11:30:00Z',
      inventoryStale: false,
    });
  });

  it('displays org-wide risk, filters by connection on summary click, and opens finding drawer from top risk driver', async () => {
    const riskSpy = vi
      .spyOn(riskService, 'getRiskScore')
      .mockImplementation(async (_orgId, connId) =>
        connId === 'conn-1'
          ? makeRiskResponse({
              cloudConnectionId: 'conn-1',
              score: 32,
              riskLevel: 'MODERATE',
              activeFindingCount: 2,
            })
          : makeRiskResponse(),
      );

    renderWithProviders(<InfrastructureInsightsPage />, { initialEntries: ['/app/insights'] });

    const overview = await screen.findByLabelText('Infrastructure Risk Overview');
    expect(within(overview).getByTestId('risk-score-value')).toHaveTextContent('38');
    expect(within(overview).getByTestId('risk-level-badge')).toHaveTextContent('MODERATE RISK');
    expect(within(overview).getByText('Risk by Cloud Connection')).toBeInTheDocument();
    expect(within(overview).getByText('AWS Mumbai Lab')).toBeInTheDocument();
    expect(within(overview).getByText('AWS Prod Backup')).toBeInTheDocument();

    // Click risk driver -> opens existing InsightFindingDrawer
    fireEvent.click(
      within(overview).getByRole('button', {
        name: 'Inspect risk driver Potentially unattached EBS volume: vol-0abc123',
      }),
    );

    expect(
      await screen.findByRole('dialog', { name: 'Infrastructure finding details' }),
    ).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Close finding details drawer' }));

    // Click per-connection summary -> filters to connection-scoped risk
    fireEvent.click(
      within(overview).getByRole('button', {
        name: 'Filter risk and findings by connection AWS Mumbai Lab',
      }),
    );

    await waitFor(() => {
      expect(riskSpy).toHaveBeenCalledWith('org-1', 'conn-1');
    });
    await waitFor(() => {
      expect(screen.getByTestId('risk-score-value')).toHaveTextContent('32');
    });
    expect(screen.queryByText('Risk by Cloud Connection')).not.toBeInTheDocument();
    expect(
      within(screen.getByLabelText('Infrastructure Risk Overview')).getByText(
        'Connection: AWS Mumbai Lab',
      ),
    ).toBeInTheDocument();
  });

  it('prevents stale risk data when switching organizations and preserves MEMBER read-only behavior', async () => {
    vi.spyOn(organizationService, 'listMembers').mockResolvedValue([
      {
        userId: 'user-1',
        name: 'Member User',
        email: 'member@infraxen.io',
        role: 'MEMBER',
        joinedAt: '2026-01-01T00:00:00Z',
      },
    ]);

    vi.spyOn(riskService, 'getRiskScore').mockImplementation(async (orgId) =>
      orgId === 'org-2'
        ? makeRiskResponse({
            organizationId: 'org-2',
            score: 74,
            riskLevel: 'CRITICAL',
            activeFindingCount: 5,
            connectionBreakdown: [],
          })
        : makeRiskResponse({ organizationId: 'org-1', score: 15, riskLevel: 'LOW' }),
    );

    renderWithProviders(<InfrastructureInsightsPage />, { initialEntries: ['/app/insights'] });

    const overview = await screen.findByLabelText('Infrastructure Risk Overview');
    expect(within(overview).getByTestId('risk-score-value')).toHaveTextContent('15');
    expect(within(overview).getByTestId('risk-level-badge')).toHaveTextContent('LOW RISK');
    expect(screen.getByText(/read-only access/i)).toBeInTheDocument();

    // Switch organization
    act(() => {
      useAuthStore.getState().setActiveOrganizationId('org-2');
    });

    await waitFor(() => {
      expect(screen.getByTestId('risk-score-value')).toHaveTextContent('74');
      expect(screen.getByTestId('risk-level-badge')).toHaveTextContent('CRITICAL RISK');
    });
  });
});
