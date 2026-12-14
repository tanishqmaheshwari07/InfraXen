import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, fireEvent, render, renderHook, screen, waitFor, within } from '@testing-library/react';
import type { ReactNode } from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { InfrastructureHealthOverview } from '@/components/insights/InfrastructureHealthOverview';
import { useUpdateFindingStatus } from '@/hooks/useFindings';
import { healthKeys, useHealthOverview } from '@/hooks/useHealthOverview';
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
import type { CloudHealthOverviewResponse } from '@/types/health';

function createQueryWrapper(queryClient: QueryClient) {
  return function Wrapper({ children }: { children: ReactNode }) {
    return <QueryClientProvider client={queryClient}>{children}</QueryClientProvider>;
  };
}

function makeHealth(overrides: Partial<CloudHealthOverviewResponse> = {}): CloudHealthOverviewResponse {
  return {
    organizationId: 'org-1',
    cloudConnectionId: null,
    riskScore: 48,
    riskLevel: 'HIGH',
    evaluatedAt: '2026-01-02T12:00:00Z',
    activeResourcesCount: 34,
    staleResourcesCount: 2,
    deletedResourcesCount: 1,
    activeFindingsCount: 6,
    openFindingsCount: 4,
    acknowledgedFindingsCount: 2,
    resolvedFindingsCount: 3,
    criticalFindingsCount: 1,
    highFindingsCount: 2,
    connectionCount: 2,
    staleConnectionCount: 1,
    syncStatus: 'PARTIAL_FAILURE',
    lastSuccessfulSyncAt: '2026-01-02T11:30:00Z',
    lastSyncAttemptAt: '2026-01-02T11:55:00Z',
    inventoryStale: true,
    ...overrides,
  };
}

const sampleSummary: CloudFindingSummaryResponse = {
  organizationId: 'org-1',
  cloudConnectionId: null,
  totalFindings: 9,
  countsByStatus: { OPEN: 4, ACKNOWLEDGED: 2, RESOLVED: 3 },
  countsBySeverity: { CRITICAL: 1, HIGH: 2, MEDIUM: 3, LOW: 0, INFO: 0 },
};

const samplePage: PagedResponse<CloudFindingResponse> = {
  content: [],
  page: 0,
  size: 20,
  totalElements: 0,
  totalPages: 0,
  first: true,
  last: true,
  hasNext: false,
  hasPrevious: false,
};

describe('healthService and useHealthOverview', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
  });

  it('calls org-wide and connection-scoped health endpoints cleanly', async () => {
    const orgHealth = makeHealth();
    const connHealth = makeHealth({ cloudConnectionId: 'conn-1', riskScore: 15, riskLevel: 'LOW' });

    const getSpy = vi
      .spyOn(apiClient, 'get')
      .mockResolvedValueOnce({ data: orgHealth })
      .mockResolvedValueOnce({ data: connHealth });

    const r1 = await healthService.getHealthOverview('org-1');
    const r2 = await healthService.getHealthOverview('org-1', ' conn-1 ');

    expect(r1.activeResourcesCount).toBe(34);
    expect(r2.cloudConnectionId).toBe('conn-1');
    expect(getSpy).toHaveBeenNthCalledWith(1, '/organizations/org-1/health', undefined);
    expect(getSpy).toHaveBeenNthCalledWith(2, '/organizations/org-1/health', {
      params: { cloudConnectionId: 'conn-1' },
    });
  });

  it('invalidates health cache when finding status updates', async () => {
    const queryClient = new QueryClient({
      defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
    });
    const invalidateSpy = vi.spyOn(queryClient, 'invalidateQueries');
    vi.spyOn(healthService, 'getHealthOverview').mockResolvedValue(makeHealth());
    vi.spyOn(findingsService, 'updateFindingStatus').mockResolvedValue({
      id: 'finding-1',
      organizationId: 'org-1',
      cloudConnectionId: 'conn-1',
      resourceId: null,
      ruleId: 'INVENTORY_POTENTIALLY_STALE',
      findingType: 'STALE_INVENTORY',
      severity: 'INFO',
      title: 'Stale',
      description: 'Stale',
      status: 'ACKNOWLEDGED',
      evidence: {},
      firstDetectedAt: '2026-01-01T00:00:00Z',
      lastDetectedAt: '2026-01-02T00:00:00Z',
      lastEvaluatedAt: '2026-01-02T00:00:00Z',
      resolvedAt: null,
      createdAt: '2026-01-01T00:00:00Z',
      updatedAt: '2026-01-02T00:00:00Z',
    });

    const { result } = renderHook(
      () => ({
        health: useHealthOverview('org-1', null),
        mutateStatus: useUpdateFindingStatus('org-1'),
      }),
      { wrapper: createQueryWrapper(queryClient) },
    );

    await waitFor(() => expect(result.current.health.isSuccess).toBe(true));

    await act(async () => {
      await result.current.mutateStatus.mutateAsync({
        findingId: 'finding-1',
        status: 'ACKNOWLEDGED',
      });
    });

    expect(invalidateSpy).toHaveBeenCalledWith({
      queryKey: healthKeys.all('org-1'),
    });
  });
});

describe('InfrastructureHealthOverview component', () => {
  it('renders loading, error retry, disconnected-cloud, and populated states', () => {
    const onRetry = vi.fn();
    const onFilter = vi.fn();

    const { rerender } = render(
      <InfrastructureHealthOverview
        isLoading
        isError={false}
        error={null}
        isConnectionScoped={false}
        onRetry={onRetry}
        onFilterFindings={onFilter}
      />,
    );
    expect(screen.getByLabelText('Loading infrastructure health overview')).toBeInTheDocument();

    rerender(
      <InfrastructureHealthOverview
        isLoading={false}
        isError
        error={{ message: 'Health endpoint failed' }}
        isConnectionScoped={false}
        onRetry={onRetry}
        onFilterFindings={onFilter}
      />,
    );
    expect(screen.getByText('Unable to load infrastructure health overview')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Retry Health' }));
    expect(onRetry).toHaveBeenCalledTimes(1);

    rerender(
      <InfrastructureHealthOverview
        data={makeHealth({ connectionCount: 0, syncStatus: 'NO_CONNECTIONS', inventoryStale: false })}
        isLoading={false}
        isError={false}
        error={null}
        isConnectionScoped={false}
        onRetry={onRetry}
        onFilterFindings={onFilter}
      />,
    );
    expect(screen.getByText('No cloud connections configured')).toBeInTheDocument();

    rerender(
      <InfrastructureHealthOverview
        data={makeHealth()}
        isLoading={false}
        isError={false}
        error={null}
        isConnectionScoped={false}
        onRetry={onRetry}
        onFilterFindings={onFilter}
      />,
    );
    expect(screen.getByTestId('health-risk-score')).toHaveTextContent('48/100');
    expect(screen.getByTestId('health-risk-level')).toHaveTextContent('HIGH');
    expect(screen.getByTestId('health-active-resources')).toHaveTextContent('34');
    expect(screen.getByTestId('health-open-findings')).toHaveTextContent('4');
    expect(screen.getByTestId('health-critical-findings')).toHaveTextContent('1');
    expect(screen.getByTestId('health-high-findings')).toHaveTextContent('2');
    expect(screen.getByTestId('health-acknowledged-findings')).toHaveTextContent('2');
    expect(screen.getByText(/Stale Inventory/i)).toBeInTheDocument();
    expect(screen.getByText(/Sync: Partial Failure/i)).toBeInTheDocument();
  });
});

describe('InfrastructureInsightsPage health overview integration', () => {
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
    vi.spyOn(riskService, 'getRiskScore').mockResolvedValue({
      organizationId: 'org-1',
      cloudConnectionId: null,
      score: 48,
      riskLevel: 'HIGH',
      evaluatedAt: '2026-01-02T12:00:00Z',
      rawWeightedPoints: 50,
      totalWeightedPoints: 46,
      activeFindingCount: 6,
      openFindingCount: 4,
      acknowledgedFindingCount: 2,
      resolvedFindingCount: 3,
      breakdownBySeverity: {},
      breakdownByFindingType: {},
      topRiskDrivers: [],
      connectionBreakdown: [],
    });
  });

  it('filters findings on health metric clicks and updates cleanly on connection and org switches', async () => {
    const findingsSpy = vi.spyOn(findingsService, 'getFindings').mockResolvedValue(samplePage);
    const healthSpy = vi
      .spyOn(healthService, 'getHealthOverview')
      .mockImplementation(async (orgId, connId) => {
        if (orgId === 'org-2') {
          return makeHealth({
            organizationId: 'org-2',
            riskScore: 10,
            riskLevel: 'LOW',
            connectionCount: 0,
            syncStatus: 'NO_CONNECTIONS',
            inventoryStale: false,
          });
        }
        if (connId === 'conn-1') {
          return makeHealth({
            cloudConnectionId: 'conn-1',
            riskScore: 22,
            riskLevel: 'MODERATE',
            activeResourcesCount: 15,
          });
        }
        return makeHealth();
      });

    renderWithProviders(<InfrastructureInsightsPage />, { initialEntries: ['/app/insights'] });

    const healthSection = await screen.findByLabelText('Infrastructure Health Overview');
    expect(within(healthSection).getByTestId('health-risk-score')).toHaveTextContent('48/100');

    // Click Open Findings metric -> filters findings by OPEN
    fireEvent.click(within(healthSection).getByRole('button', { name: 'Filter findings by Open status' }));
    await waitFor(() => {
      expect(findingsSpy).toHaveBeenLastCalledWith(
        'org-1',
        expect.objectContaining({ status: 'OPEN' }),
      );
    });

    // Click Critical metric -> filters findings by CRITICAL
    fireEvent.click(within(healthSection).getByRole('button', { name: 'Filter findings by Critical severity' }));
    await waitFor(() => {
      expect(findingsSpy).toHaveBeenLastCalledWith(
        'org-1',
        expect.objectContaining({ severity: 'CRITICAL' }),
      );
    });

    // Switch cloud connection -> health overview refetches connection-scoped
    fireEvent.change(screen.getByLabelText('Filter by cloud connection'), {
      target: { value: 'conn-1' },
    });
    await waitFor(() => {
      expect(healthSpy).toHaveBeenCalledWith('org-1', 'conn-1');
      expect(screen.getByTestId('health-active-resources')).toHaveTextContent('15');
    });

    // Switch organization -> fetches org-2 health without stale data
    act(() => {
      useAuthStore.getState().setActiveOrganizationId('org-2');
    });
    await waitFor(() => {
      expect(healthSpy).toHaveBeenLastCalledWith('org-2', null);
      expect(screen.getByText('No cloud connections configured')).toBeInTheDocument();
    });
  });
});
