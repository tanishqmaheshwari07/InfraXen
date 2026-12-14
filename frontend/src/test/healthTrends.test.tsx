import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { InfrastructureHealthTrends } from '@/components/insights/InfrastructureHealthTrends';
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
import type { CloudHealthOverviewResponse, CloudHealthTrendsResponse } from '@/types/health';

function makeTrends(overrides: Partial<CloudHealthTrendsResponse> = {}): CloudHealthTrendsResponse {
  return {
    organizationId: 'org-1',
    cloudConnectionId: 'conn-1',
    range: '30d',
    from: '2026-01-01T00:00:00Z',
    to: '2026-01-31T00:00:00Z',
    checkpointCount: 2,
    dataSource: 'SUCCESSFUL_SYNC_SNAPSHOTS',
    riskScoreAvailable: true,
    scopeNote: null,
    points: [
      {
        recordedAt: '2026-01-10T10:00:00Z',
        syncRunId: 'run-1',
        cloudConnectionId: 'conn-1',
        riskScore: 62,
        riskLevel: 'HIGH',
        activeResourcesCount: 20,
        staleResourcesCount: 1,
        activeFindingsCount: 5,
        openFindingsCount: 4,
        acknowledgedFindingsCount: 1,
        resolvedFindingsCount: 0,
        criticalFindingsCount: 1,
        highFindingsCount: 2,
        mediumFindingsCount: 2,
        lowFindingsCount: 0,
        infoFindingsCount: 0,
      },
      {
        recordedAt: '2026-01-20T10:00:00Z',
        syncRunId: 'run-2',
        cloudConnectionId: 'conn-1',
        riskScore: 28,
        riskLevel: 'MODERATE',
        activeResourcesCount: 22,
        staleResourcesCount: 0,
        activeFindingsCount: 2,
        openFindingsCount: 1,
        acknowledgedFindingsCount: 1,
        resolvedFindingsCount: 3,
        criticalFindingsCount: 0,
        highFindingsCount: 1,
        mediumFindingsCount: 1,
        lowFindingsCount: 0,
        infoFindingsCount: 0,
      },
    ],
    ...overrides,
  };
}

const sampleHealth: CloudHealthOverviewResponse = {
  organizationId: 'org-1',
  cloudConnectionId: null,
  riskScore: 28,
  riskLevel: 'MODERATE',
  evaluatedAt: '2026-01-20T10:00:00Z',
  activeResourcesCount: 22,
  staleResourcesCount: 0,
  deletedResourcesCount: 0,
  activeFindingsCount: 2,
  openFindingsCount: 1,
  acknowledgedFindingsCount: 1,
  resolvedFindingsCount: 3,
  criticalFindingsCount: 0,
  highFindingsCount: 1,
  connectionCount: 1,
  staleConnectionCount: 0,
  syncStatus: 'SUCCESS',
  lastSuccessfulSyncAt: '2026-01-20T10:00:00Z',
  lastSyncAttemptAt: '2026-01-20T10:00:00Z',
  inventoryStale: false,
};

const sampleSummary: CloudFindingSummaryResponse = {
  organizationId: 'org-1',
  cloudConnectionId: null,
  totalFindings: 5,
  countsByStatus: { OPEN: 1, ACKNOWLEDGED: 1, RESOLVED: 3 },
  countsBySeverity: { CRITICAL: 0, HIGH: 1, MEDIUM: 1, LOW: 0, INFO: 0 },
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

describe('healthService.getHealthTrends and InfrastructureHealthTrends', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
  });

  it('calls trends endpoint with range and optional cloudConnectionId', async () => {
    const getSpy = vi
      .spyOn(apiClient, 'get')
      .mockResolvedValueOnce({ data: makeTrends({ cloudConnectionId: null }) })
      .mockResolvedValueOnce({ data: makeTrends({ range: '7d' }) });

    await healthService.getHealthTrends('org-1', null, '30d');
    await healthService.getHealthTrends('org-1', ' conn-1 ', '7d');

    expect(getSpy).toHaveBeenNthCalledWith(1, '/organizations/org-1/health/trends', {
      params: { range: '30d' },
    });
    expect(getSpy).toHaveBeenNthCalledWith(2, '/organizations/org-1/health/trends', {
      params: { range: '7d', cloudConnectionId: 'conn-1' },
    });
  });

  it('renders multi-point charts, single-checkpoint insufficient notice, empty state, and error retry', () => {
    const onRetry = vi.fn();
    const onRangeChange = vi.fn();

    const { rerender } = render(
      <InfrastructureHealthTrends
        data={makeTrends()}
        isLoading={false}
        isError={false}
        error={null}
        range="30d"
        onRangeChange={onRangeChange}
        onRetry={onRetry}
        isConnectionScoped
        selectedConnectionName="AWS Prod"
      />,
    );

    expect(screen.getByText('Infrastructure Health Trends')).toBeInTheDocument();
    expect(screen.getByText('2 checkpoints')).toBeInTheDocument();
    expect(screen.getByRole('img', { name: /Active findings trend/i })).toBeInTheDocument();
    expect(screen.getByRole('img', { name: /Risk score trend/i })).toBeInTheDocument();

    // Insufficient data (1 checkpoint) omits trend chart
    rerender(
      <InfrastructureHealthTrends
        data={makeTrends({
          checkpointCount: 1,
          points: [makeTrends().points[0]],
        })}
        isLoading={false}
        isError={false}
        error={null}
        range="30d"
        onRangeChange={onRangeChange}
        onRetry={onRetry}
        isConnectionScoped
        selectedConnectionName="AWS Prod"
      />,
    );
    expect(screen.getByText(/Only 1 successful sync checkpoint is recorded/i)).toBeInTheDocument();
    expect(screen.queryByRole('img', { name: /Active findings trend/i })).not.toBeInTheDocument();

    // Empty history
    rerender(
      <InfrastructureHealthTrends
        data={makeTrends({ checkpointCount: 0, points: [] })}
        isLoading={false}
        isError={false}
        error={null}
        range="30d"
        onRangeChange={onRangeChange}
        onRetry={onRetry}
        isConnectionScoped={false}
      />,
    );
    expect(screen.getByText(/No historical sync checkpoints in this range/i)).toBeInTheDocument();

    // Error state + retry
    rerender(
      <InfrastructureHealthTrends
        data={undefined}
        isLoading={false}
        isError
        error={{ message: 'Trends unavailable' }}
        range="30d"
        onRangeChange={onRangeChange}
        onRetry={onRetry}
        isConnectionScoped={false}
      />,
    );
    expect(screen.getByText('Trends unavailable')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: /Retry Trends/i }));
    expect(onRetry).toHaveBeenCalledTimes(1);
  });

  it('switches trend range and resets range on organization switch in InfrastructureInsightsPage', async () => {
    seedAuthenticatedSession('org-1');

    vi.spyOn(organizationService, 'listMembers').mockResolvedValue([
      {
        userId: 'user-1',
        name: 'Admin User',
        email: 'admin@infraxen.io',
        role: 'ADMIN',
        joinedAt: '2026-01-01T00:00:00Z',
      },
    ]);
    vi.spyOn(cloudConnectionService, 'getConnections').mockResolvedValue([]);
    vi.spyOn(dashboardService, 'getOrganizations').mockResolvedValue([
      {
        id: 'org-1',
        name: 'Org One',
        slug: 'org-1',
        createdAt: '2026-01-01T00:00:00Z',
        updatedAt: '2026-01-01T00:00:00Z',
      },
      {
        id: 'org-2',
        name: 'Org Two',
        slug: 'org-2',
        createdAt: '2026-01-01T00:00:00Z',
        updatedAt: '2026-01-01T00:00:00Z',
      },
    ]);
    vi.spyOn(healthService, 'getHealthOverview').mockResolvedValue(sampleHealth);
    const trendsSpy = vi
      .spyOn(healthService, 'getHealthTrends')
      .mockImplementation(async (orgId, _connId, range = '30d') =>
        makeTrends({ organizationId: orgId, cloudConnectionId: null, range }),
      );
    vi.spyOn(riskService, 'getRiskScore').mockResolvedValue({
      organizationId: 'org-1',
      cloudConnectionId: null,
      score: 28,
      riskLevel: 'MODERATE',
      evaluatedAt: '2026-01-20T10:00:00Z',
      rawWeightedPoints: 20,
      totalWeightedPoints: 20,
      activeFindingCount: 2,
      openFindingCount: 1,
      acknowledgedFindingCount: 1,
      resolvedFindingCount: 3,
      breakdownBySeverity: {},
      breakdownByFindingType: {},
      topRiskDrivers: [],
      connectionBreakdown: [],
    });
    vi.spyOn(findingsService, 'getFindingsSummary').mockResolvedValue(sampleSummary);
    vi.spyOn(findingsService, 'getFindings').mockResolvedValue(samplePage);

    renderWithProviders(<InfrastructureInsightsPage />, { initialEntries: ['/app/insights'] });

    await waitFor(() => {
      expect(trendsSpy).toHaveBeenCalledWith('org-1', null, '30d');
    });

    fireEvent.click(screen.getByRole('button', { name: '7D' }));
    await waitFor(() => {
      expect(trendsSpy).toHaveBeenCalledWith('org-1', null, '7d');
    });

    await act(async () => {
      useAuthStore.getState().setActiveOrganizationId('org-2');
    });

    await waitFor(() => {
      expect(trendsSpy).toHaveBeenCalledWith('org-2', null, '30d');
    });
  });
});
