import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { InfrastructureInsightsPage } from '@/pages/InfrastructureInsightsPage';
import { cloudConnectionService } from '@/services/cloudConnectionService';
import { dashboardService } from '@/services/dashboardService';
import { findingsService } from '@/services/findingsService';
import { healthService } from '@/services/healthService';
import { organizationService } from '@/services/organizationService';
import { riskService } from '@/services/riskService';
import { useAuthStore } from '@/stores/authStore';
import { renderWithProviders, seedAuthenticatedSession } from '@/test/testUtils';
import type { CloudFindingSummaryResponse, CloudFindingResponse, PagedResponse } from '@/types/findings';

const sampleSummary: CloudFindingSummaryResponse = {
  organizationId: 'org-1',
  cloudConnectionId: null,
  totalFindings: 5,
  countsByStatus: {
    OPEN: 3,
    ACKNOWLEDGED: 1,
    RESOLVED: 1,
  },
  countsBySeverity: {
    CRITICAL: 0,
    HIGH: 1,
    MEDIUM: 2,
    LOW: 1,
    INFO: 1,
  },
};

const sampleFindings: CloudFindingResponse[] = [
  {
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
  },
  {
    id: 'finding-2',
    organizationId: 'org-1',
    cloudConnectionId: 'conn-1',
    resourceId: null,
    ruleId: 'INVENTORY_POTENTIALLY_STALE',
    findingType: 'STALE_INVENTORY',
    severity: 'INFO',
    title: 'Cloud inventory may be stale for AWS Mumbai Lab',
    description: 'No successful sync completed within the last 24 hours.',
    status: 'ACKNOWLEDGED',
    evidence: { hoursSinceLastSuccess: 30 },
    firstDetectedAt: '2026-01-01T08:00:00Z',
    lastDetectedAt: '2026-01-02T08:00:00Z',
    lastEvaluatedAt: '2026-01-02T08:00:00Z',
    resolvedAt: null,
    createdAt: '2026-01-01T08:00:00Z',
    updatedAt: '2026-01-02T08:00:00Z',
  },
];

const samplePage: PagedResponse<CloudFindingResponse> = {
  content: sampleFindings,
  page: 0,
  size: 20,
  totalElements: 2,
  totalPages: 1,
  first: true,
  last: true,
  hasNext: false,
  hasPrevious: false,
};

describe('InfrastructureInsightsPage', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
    seedAuthenticatedSession('org-1', 'user-1');

    vi.spyOn(dashboardService, 'getOrganizations').mockResolvedValue([
      {
        id: 'org-1',
        name: 'InfraXen AWS Lab',
        slug: 'infraxen-aws-lab',
        createdAt: '2026-01-01T00:00:00Z',
        updatedAt: '2026-01-01T00:00:00Z',
      },
    ]);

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

    vi.spyOn(riskService, 'getRiskScore').mockResolvedValue({
      organizationId: 'org-1',
      cloudConnectionId: null,
      score: 26,
      riskLevel: 'MODERATE',
      evaluatedAt: '2026-01-02T12:00:00Z',
      rawWeightedPoints: 20,
      totalWeightedPoints: 17.5,
      activeFindingCount: 4,
      openFindingCount: 3,
      acknowledgedFindingCount: 1,
      resolvedFindingCount: 1,
      breakdownBySeverity: {},
      breakdownByFindingType: {},
      topRiskDrivers: [],
      connectionBreakdown: [],
    });

    vi.spyOn(healthService, 'getHealthOverview').mockResolvedValue({
      organizationId: 'org-1',
      cloudConnectionId: null,
      riskScore: 26,
      riskLevel: 'MODERATE',
      evaluatedAt: '2026-01-02T12:00:00Z',
      activeResourcesCount: 18,
      staleResourcesCount: 0,
      deletedResourcesCount: 0,
      activeFindingsCount: 4,
      openFindingsCount: 9,
      acknowledgedFindingsCount: 1,
      resolvedFindingsCount: 1,
      criticalFindingsCount: 0,
      highFindingsCount: 1,
      connectionCount: 1,
      staleConnectionCount: 0,
      syncStatus: 'SUCCESS',
      lastSuccessfulSyncAt: '2026-01-02T11:30:00Z',
      lastSyncAttemptAt: '2026-01-02T11:30:00Z',
      inventoryStale: false,
    });

    vi.spyOn(healthService, 'getHealthTrends').mockResolvedValue({
      organizationId: 'org-1',
      cloudConnectionId: null,
      range: '30d',
      from: '2025-12-03T12:00:00Z',
      to: '2026-01-02T12:00:00Z',
      checkpointCount: 0,
      dataSource: 'SUCCESSFUL_SYNC_SNAPSHOTS',
      riskScoreAvailable: true,
      scopeNote: null,
      points: [],
    });
  });

  it('renders summary cards, severity breakdown, findings list, and refreshes queries', async () => {
    const summarySpy = vi
      .spyOn(findingsService, 'getFindingsSummary')
      .mockResolvedValue(sampleSummary);
    const findingsSpy = vi
      .spyOn(findingsService, 'getFindings')
      .mockResolvedValue(samplePage);

    renderWithProviders(<InfrastructureInsightsPage />, { initialEntries: ['/app/insights'] });

    expect(await screen.findByText('Total Findings')).toBeInTheDocument();
    expect(within(screen.getByText('Total Findings').parentElement!).getByText('5')).toBeInTheDocument();
    const openLabels = screen.getAllByText('Open Findings');
    expect(openLabels.length).toBeGreaterThanOrEqual(1);
    expect(within(openLabels[openLabels.length - 1].parentElement!).getByText('3')).toBeInTheDocument();
    expect(screen.getByText('Acknowledged Findings')).toBeInTheDocument();
    expect(screen.getByText('Resolved Findings')).toBeInTheDocument();

    const severitySection = screen.getByText('Severity Breakdown').parentElement!;
    expect(severitySection).toBeInTheDocument();
    expect(within(severitySection).getByText('Critical')).toBeInTheDocument();
    expect(within(severitySection).getByText('High')).toBeInTheDocument();
    expect(within(severitySection).getByText('Medium')).toBeInTheDocument();
    expect(within(severitySection).getByText('Low')).toBeInTheDocument();
    expect(within(severitySection).getByText('Info')).toBeInTheDocument();

    expect(
      await screen.findByText('Potentially unattached EBS volume: vol-0abc123'),
    ).toBeInTheDocument();
    expect(
      screen.getByText('Cloud inventory may be stale for AWS Mumbai Lab'),
    ).toBeInTheDocument();
    const table = screen.getByRole('table');
    expect(within(table).getByText('Cost Observation')).toBeInTheDocument();
    expect(within(table).getByText('Stale Inventory')).toBeInTheDocument();
    expect(screen.getByText('Showing 2 of 2')).toBeInTheDocument();

    expect(summarySpy).toHaveBeenCalledWith('org-1', null);
    expect(findingsSpy).toHaveBeenCalledWith('org-1', {
      page: 0,
      size: 20,
      sortBy: 'lastDetectedAt',
      direction: 'desc',
    });

    fireEvent.click(screen.getByRole('button', { name: 'Refresh' }));
    await waitFor(() => {
      expect(summarySpy).toHaveBeenCalledTimes(2);
      expect(findingsSpy).toHaveBeenCalledTimes(2);
    });
  });

  it('renders loading skeletons while summary and findings requests are pending', async () => {
    vi.spyOn(findingsService, 'getFindingsSummary').mockImplementation(
      () => new Promise(() => undefined),
    );
    vi.spyOn(findingsService, 'getFindings').mockImplementation(
      () => new Promise(() => undefined),
    );

    renderWithProviders(<InfrastructureInsightsPage />, { initialEntries: ['/app/insights'] });

    expect(await screen.findByLabelText('Loading findings summary')).toBeInTheDocument();
    expect(screen.getByLabelText('Loading findings list')).toBeInTheDocument();
  });

  it('renders independent error states with retry buttons for summary and findings', async () => {
    const summarySpy = vi
      .spyOn(findingsService, 'getFindingsSummary')
      .mockRejectedValueOnce({ status: 500, message: 'Summary service unavailable' })
      .mockResolvedValueOnce(sampleSummary);
    const findingsSpy = vi
      .spyOn(findingsService, 'getFindings')
      .mockRejectedValueOnce({ status: 500, message: 'Findings query failed' })
      .mockResolvedValueOnce(samplePage);

    renderWithProviders(<InfrastructureInsightsPage />, { initialEntries: ['/app/insights'] });

    expect(await screen.findByText('Unable to load findings summary')).toBeInTheDocument();
    expect(screen.getByText('Summary service unavailable')).toBeInTheDocument();
    expect(screen.getByText('Unable to load findings list')).toBeInTheDocument();
    expect(screen.getByText('Findings query failed')).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: 'Retry Summary' }));
    await waitFor(() => {
      expect(summarySpy).toHaveBeenCalledTimes(2);
      expect(screen.getByText('Total Findings')).toBeInTheDocument();
    });

    fireEvent.click(screen.getByRole('button', { name: 'Retry Findings' }));
    await waitFor(() => {
      expect(findingsSpy).toHaveBeenCalledTimes(2);
      expect(
        screen.getByText('Potentially unattached EBS volume: vol-0abc123'),
      ).toBeInTheDocument();
    });
  });

  it('renders empty state when organization has zero findings', async () => {
    vi.spyOn(findingsService, 'getFindingsSummary').mockResolvedValue({
      organizationId: 'org-1',
      cloudConnectionId: null,
      totalFindings: 0,
      countsByStatus: { OPEN: 0, ACKNOWLEDGED: 0, RESOLVED: 0 },
      countsBySeverity: { CRITICAL: 0, HIGH: 0, MEDIUM: 0, LOW: 0, INFO: 0 },
    });
    vi.spyOn(findingsService, 'getFindings').mockResolvedValue({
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

    renderWithProviders(<InfrastructureInsightsPage />, { initialEntries: ['/app/insights'] });

    expect(await screen.findByText('No findings recorded')).toBeInTheDocument();
  });

  it('shows no-organization state when no active organization is available', async () => {
    seedAuthenticatedSession('missing-org', 'user-1');

    renderWithProviders(<InfrastructureInsightsPage />, { initialEntries: ['/app/insights'] });

    expect(await screen.findByText('No organization selected')).toBeInTheDocument();
  });

  it('supports server-side pagination, page-size reset, and page-transition loading state', async () => {
    vi.spyOn(findingsService, 'getFindingsSummary').mockResolvedValue(sampleSummary);

    let resolvePage2: ((val: PagedResponse<CloudFindingResponse>) => void) | null = null;
    const findingsSpy = vi
      .spyOn(findingsService, 'getFindings')
      .mockResolvedValueOnce({
        content: sampleFindings,
        page: 0,
        size: 20,
        totalElements: 45,
        totalPages: 3,
        first: true,
        last: false,
        hasNext: true,
        hasPrevious: false,
      })
      .mockImplementationOnce(
        () =>
          new Promise((resolve) => {
            resolvePage2 = resolve;
          }),
      )
      .mockResolvedValueOnce({
        content: sampleFindings,
        page: 0,
        size: 20,
        totalElements: 45,
        totalPages: 3,
        first: true,
        last: false,
        hasNext: true,
        hasPrevious: false,
      })
      .mockResolvedValueOnce({
        content: sampleFindings,
        page: 0,
        size: 50,
        totalElements: 45,
        totalPages: 1,
        first: true,
        last: true,
        hasNext: false,
        hasPrevious: false,
      });

    renderWithProviders(<InfrastructureInsightsPage />, { initialEntries: ['/app/insights'] });

    expect(await screen.findByText('Page 1 of 3 · 45 total findings')).toBeInTheDocument();
    const prevBtn = screen.getByRole('button', { name: 'Previous page' });
    const nextBtn = screen.getByRole('button', { name: 'Next page' });
    expect(prevBtn).toBeDisabled();
    expect(nextBtn).toBeEnabled();

    // Navigate to page 1 -> shows Updating... while previous page stays mounted
    fireEvent.click(nextBtn);
    expect(await screen.findByText('Updating...')).toBeInTheDocument();
    expect(nextBtn).toBeDisabled();

    resolvePage2!({
      content: [
        {
          ...sampleFindings[0],
          id: 'finding-page2',
          title: 'Page 2 finding',
        },
      ],
      page: 1,
      size: 20,
      totalElements: 45,
      totalPages: 3,
      first: false,
      last: false,
      hasNext: true,
      hasPrevious: true,
    });

    expect(await screen.findByText('Page 2 finding')).toBeInTheDocument();
    expect(screen.getByText('Page 2 of 3 · 45 total findings')).toBeInTheDocument();
    expect(findingsSpy).toHaveBeenNthCalledWith(2, 'org-1', {
      page: 1,
      size: 20,
      sortBy: 'lastDetectedAt',
      direction: 'desc',
    });

    // Previous page returns to page 0
    fireEvent.click(screen.getByRole('button', { name: 'Previous page' }));
    await waitFor(() => {
      expect(findingsSpy).toHaveBeenNthCalledWith(3, 'org-1', {
        page: 0,
        size: 20,
        sortBy: 'lastDetectedAt',
        direction: 'desc',
      });
    });

    // Changing page size resets page to 0
    fireEvent.change(screen.getByLabelText('Page size'), { target: { value: '50' } });
    await waitFor(() => {
      expect(findingsSpy).toHaveBeenNthCalledWith(4, 'org-1', {
        page: 0,
        size: 50,
        sortBy: 'lastDetectedAt',
        direction: 'desc',
      });
    });
  });

  it('supports server-side sorting across fields, direction toggles, and resets to page 0', async () => {
    vi.spyOn(findingsService, 'getFindingsSummary').mockResolvedValue(sampleSummary);
    const findingsSpy = vi.spyOn(findingsService, 'getFindings').mockResolvedValue({
      content: sampleFindings,
      page: 2,
      size: 20,
      totalElements: 50,
      totalPages: 3,
      first: false,
      last: true,
      hasNext: false,
      hasPrevious: true,
    });

    renderWithProviders(<InfrastructureInsightsPage />, {
      initialEntries: ['/app/insights?page=2'],
    });

    await screen.findByText('Potentially unattached EBS volume: vol-0abc123');
    expect(findingsSpy).toHaveBeenNthCalledWith(1, 'org-1', {
      page: 2,
      size: 20,
      sortBy: 'lastDetectedAt',
      direction: 'desc',
    });

    // Click column header sort -> changes field and resets page to 0
    fireEvent.click(screen.getByRole('button', { name: 'Sort by severity' }));
    await waitFor(() => {
      expect(findingsSpy).toHaveBeenNthCalledWith(2, 'org-1', {
        page: 0,
        size: 20,
        sortBy: 'severity',
        direction: 'desc',
      });
    });

    // Toggle direction -> asc
    fireEvent.click(screen.getByRole('button', { name: /Sort direction/i }));
    await waitFor(() => {
      expect(findingsSpy).toHaveBeenNthCalledWith(3, 'org-1', {
        page: 0,
        size: 20,
        sortBy: 'severity',
        direction: 'asc',
      });
    });

    // Select another backend-supported sort field
    fireEvent.change(screen.getByLabelText('Sort findings by'), {
      target: { value: 'firstDetectedAt' },
    });
    await waitFor(() => {
      expect(findingsSpy).toHaveBeenNthCalledWith(4, 'org-1', {
        page: 0,
        size: 20,
        sortBy: 'firstDetectedAt',
        direction: 'asc',
      });
    });
  });

  it('resets pagination and sorting when active organization changes', async () => {
    vi.spyOn(dashboardService, 'getOrganizations').mockResolvedValue([
      {
        id: 'org-1',
        name: 'Primary Org',
        slug: 'primary-org',
        createdAt: '2026-01-01T00:00:00Z',
        updatedAt: '2026-01-01T00:00:00Z',
      },
      {
        id: 'org-2',
        name: 'Secondary Org',
        slug: 'secondary-org',
        createdAt: '2026-01-01T00:00:00Z',
        updatedAt: '2026-01-01T00:00:00Z',
      },
    ]);
    vi.spyOn(findingsService, 'getFindingsSummary').mockResolvedValue(sampleSummary);
    const findingsSpy = vi.spyOn(findingsService, 'getFindings').mockResolvedValue(samplePage);

    renderWithProviders(<InfrastructureInsightsPage />, {
      initialEntries: ['/app/insights?page=2&size=50&sortBy=severity&direction=asc'],
    });

    await waitFor(() => {
      expect(findingsSpy).toHaveBeenCalledWith('org-1', {
        page: 2,
        size: 50,
        sortBy: 'severity',
        direction: 'asc',
      });
    });

    act(() => {
      useAuthStore.getState().setActiveOrganizationId('org-2');
    });

    await waitFor(() => {
      expect(findingsSpy).toHaveBeenCalledWith('org-2', expect.objectContaining({
        page: 0,
        size: 20,
        sortBy: 'lastDetectedAt',
        direction: 'desc',
      }));
    });
  });

  it('applies severity, status, findingType, cloudConnectionId, resourceId, and ruleId filters and resets page to 0', async () => {
    const summarySpy = vi
      .spyOn(findingsService, 'getFindingsSummary')
      .mockResolvedValue(sampleSummary);
    const findingsSpy = vi.spyOn(findingsService, 'getFindings').mockResolvedValue(samplePage);

    renderWithProviders(<InfrastructureInsightsPage />, {
      initialEntries: ['/app/insights?page=2'],
    });

    await screen.findByText('Potentially unattached EBS volume: vol-0abc123');

    fireEvent.change(screen.getByLabelText('Filter by severity'), { target: { value: 'HIGH' } });
    await waitFor(() => {
      expect(findingsSpy).toHaveBeenLastCalledWith('org-1', expect.objectContaining({
        page: 0,
        severity: 'HIGH',
      }));
    });

    fireEvent.change(screen.getByLabelText('Filter by status'), {
      target: { value: 'ACKNOWLEDGED' },
    });
    await waitFor(() => {
      expect(findingsSpy).toHaveBeenLastCalledWith('org-1', expect.objectContaining({
        page: 0,
        severity: 'HIGH',
        status: 'ACKNOWLEDGED',
      }));
    });

    fireEvent.change(screen.getByLabelText('Filter by finding type'), {
      target: { value: 'TOPOLOGY_GAP' },
    });
    await waitFor(() => {
      expect(findingsSpy).toHaveBeenLastCalledWith('org-1', expect.objectContaining({
        page: 0,
        findingType: 'TOPOLOGY_GAP',
      }));
    });

    fireEvent.change(screen.getByLabelText('Filter by cloud connection'), {
      target: { value: 'conn-1' },
    });
    await waitFor(() => {
      expect(findingsSpy).toHaveBeenLastCalledWith('org-1', expect.objectContaining({
        page: 0,
        cloudConnectionId: 'conn-1',
      }));
      expect(summarySpy).toHaveBeenLastCalledWith('org-1', 'conn-1');
    });

    // Invalid non-UUID resource ID shows validation message without sending invalid param
    fireEvent.change(screen.getByLabelText('Filter by resource ID'), {
      target: { value: 'not-a-uuid' },
    });
    expect(screen.getByText('Enter a valid resource UUID')).toBeInTheDocument();

    const validUuid = '11111111-1111-1111-1111-111111111111';
    fireEvent.change(screen.getByLabelText('Filter by resource ID'), {
      target: { value: validUuid },
    });
    await waitFor(() => {
      expect(findingsSpy).toHaveBeenLastCalledWith('org-1', expect.objectContaining({
        page: 0,
        resourceId: validUuid,
      }));
    });

    fireEvent.change(screen.getByLabelText('Filter by rule ID'), {
      target: { value: 'ebs_potentially_unattached' },
    });
    await waitFor(() => {
      expect(findingsSpy).toHaveBeenLastCalledWith('org-1', expect.objectContaining({
        page: 0,
        ruleId: 'EBS_POTENTIALLY_UNATTACHED',
      }));
    });

    expect(screen.getByText('6 active filters')).toBeInTheDocument();

    // Clear all filters
    fireEvent.click(screen.getAllByRole('button', { name: 'Clear Filters' })[0]);
    await waitFor(() => {
      expect(findingsSpy).toHaveBeenLastCalledWith('org-1', {
        cloudConnectionId: undefined,
        resourceId: undefined,
        severity: undefined,
        status: undefined,
        findingType: undefined,
        ruleId: undefined,
        page: 0,
        size: 20,
        sortBy: 'lastDetectedAt',
        direction: 'desc',
      });
    });
  });

  it('initializes valid URL filters, ignores invalid enum params, and shows filtered empty state', async () => {
    vi.spyOn(findingsService, 'getFindingsSummary').mockResolvedValue(sampleSummary);
    const findingsSpy = vi.spyOn(findingsService, 'getFindings').mockResolvedValue({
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

    renderWithProviders(<InfrastructureInsightsPage />, {
      initialEntries: [
        '/app/insights?severity=BOGUS&status=OPEN&findingType=COST_OBSERVATION&cloudConnectionId=conn-1',
      ],
    });

    expect(await screen.findByText('No findings match the active filters')).toBeInTheDocument();
    expect(findingsSpy).toHaveBeenCalledWith('org-1', expect.objectContaining({
      severity: undefined,
      status: 'OPEN',
      findingType: 'COST_OBSERVATION',
      cloudConnectionId: 'conn-1',
    }));

    fireEvent.click(screen.getAllByRole('button', { name: 'Clear Filters' })[0]);
    await waitFor(() => {
      expect(screen.getByText('No findings recorded')).toBeInTheDocument();
    });
  });

  it('clears unavailable cloudConnectionId and active filters on organization switch', async () => {
    vi.spyOn(dashboardService, 'getOrganizations').mockResolvedValue([
      {
        id: 'org-1',
        name: 'Primary Org',
        slug: 'primary-org',
        createdAt: '2026-01-01T00:00:00Z',
        updatedAt: '2026-01-01T00:00:00Z',
      },
      {
        id: 'org-2',
        name: 'Secondary Org',
        slug: 'secondary-org',
        createdAt: '2026-01-01T00:00:00Z',
        updatedAt: '2026-01-01T00:00:00Z',
      },
    ]);
    vi.spyOn(cloudConnectionService, 'getConnections')
      .mockResolvedValueOnce([
        {
          id: 'conn-1',
          provider: 'AWS',
          connectionName: 'Org 1 AWS',
          roleArn: 'arn:aws:iam::111122223333:role/ReadOnly',
          region: 'ap-south-1',
          accountId: '111122223333',
          status: 'ACTIVE',
          lastVerifiedAt: '2026-01-01T00:00:00Z',
          createdAt: '2026-01-01T00:00:00Z',
        },
      ])
      .mockResolvedValueOnce([
        {
          id: 'conn-2',
          provider: 'AWS',
          connectionName: 'Org 2 AWS',
          roleArn: 'arn:aws:iam::222233334444:role/ReadOnly',
          region: 'us-east-1',
          accountId: '222233334444',
          status: 'ACTIVE',
          lastVerifiedAt: '2026-01-01T00:00:00Z',
          createdAt: '2026-01-01T00:00:00Z',
        },
      ]);

    vi.spyOn(findingsService, 'getFindingsSummary').mockResolvedValue(sampleSummary);
    const findingsSpy = vi.spyOn(findingsService, 'getFindings').mockResolvedValue(samplePage);

    renderWithProviders(<InfrastructureInsightsPage />, {
      initialEntries: ['/app/insights?cloudConnectionId=conn-1&severity=HIGH'],
    });

    await waitFor(() => {
      expect(findingsSpy).toHaveBeenCalledWith('org-1', expect.objectContaining({
        cloudConnectionId: 'conn-1',
        severity: 'HIGH',
      }));
    });

    act(() => {
      act(() => {
      useAuthStore.getState().setActiveOrganizationId('org-2');
    });
    });

    await waitFor(() => {
      expect(findingsSpy).toHaveBeenCalledWith('org-2', expect.objectContaining({
        cloudConnectionId: undefined,
        severity: undefined,
        page: 0,
      }));
    });
  });
});
