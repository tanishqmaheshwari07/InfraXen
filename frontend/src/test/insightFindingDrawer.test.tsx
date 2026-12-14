import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { Route, Routes, useLocation } from 'react-router-dom';
import { EvidenceViewer } from '@/components/insights/EvidenceViewer';
import { InfrastructureInsightsPage } from '@/pages/InfrastructureInsightsPage';
import { cloudConnectionService } from '@/services/cloudConnectionService';
import { dashboardService } from '@/services/dashboardService';
import { findingsService } from '@/services/findingsService';
import { organizationService } from '@/services/organizationService';
import { useAuthStore } from '@/stores/authStore';
import { useToastStore } from '@/stores/toastStore';
import { useUiStore } from '@/stores/uiStore';
import { renderWithProviders, seedAuthenticatedSession } from '@/test/testUtils';
import type { CloudFindingResponse, CloudFindingSummaryResponse, PagedResponse } from '@/types/findings';

function LocationProbe() {
  const loc = useLocation();
  return <div data-testid="current-route">{`${loc.pathname}${loc.search}`}</div>;
}

const sampleSummary: CloudFindingSummaryResponse = {
  organizationId: 'org-1',
  cloudConnectionId: null,
  totalFindings: 2,
  countsByStatus: { OPEN: 1, ACKNOWLEDGED: 0, RESOLVED: 1 },
  countsBySeverity: { CRITICAL: 0, HIGH: 0, MEDIUM: 1, LOW: 0, INFO: 1 },
};

const resourceFinding: CloudFindingResponse = {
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
  evidence: {
    volumeId: 'vol-0abc123',
    sizeGiB: 100,
    encrypted: true,
    tags: ['backup', 'daily'],
    nested: { zone: 'ap-south-1a', note: null },
  },
  firstDetectedAt: '2026-01-01T10:00:00Z',
  lastDetectedAt: '2026-01-02T12:00:00Z',
  lastEvaluatedAt: '2026-01-02T12:00:00Z',
  resolvedAt: null,
  createdAt: '2026-01-01T10:00:00Z',
  updatedAt: '2026-01-02T12:00:00Z',
};

const connectionFinding: CloudFindingResponse = {
  id: 'finding-2',
  organizationId: 'org-1',
  cloudConnectionId: 'conn-1',
  resourceId: null,
  ruleId: 'INVENTORY_POTENTIALLY_STALE',
  findingType: 'STALE_INVENTORY',
  severity: 'INFO',
  title: 'Cloud inventory may be stale for AWS Mumbai Lab',
  description: 'No successful sync completed within the last 24 hours.',
  status: 'RESOLVED',
  evidence: {},
  firstDetectedAt: '2026-01-01T08:00:00Z',
  lastDetectedAt: '2026-01-02T08:00:00Z',
  lastEvaluatedAt: '2026-01-02T08:00:00Z',
  resolvedAt: '2026-01-03T08:00:00Z',
  createdAt: '2026-01-01T08:00:00Z',
  updatedAt: '2026-01-03T08:00:00Z',
};

const samplePage: PagedResponse<CloudFindingResponse> = {
  content: [resourceFinding, connectionFinding],
  page: 0,
  size: 20,
  totalElements: 2,
  totalPages: 1,
  first: true,
  last: true,
  hasNext: false,
  hasPrevious: false,
};

describe('Phase 2.5.5 Finding Details & Evidence Inspector', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
    seedAuthenticatedSession('org-1', 'user-1');
    useUiStore.setState({ selectedInspectorResourceId: null });
    useToastStore.setState({ toasts: [] });

    vi.spyOn(organizationService, 'listMembers').mockResolvedValue([
      {
        userId: 'user-1',
        name: 'Admin User',
        email: 'admin@infraxen.io',
        role: 'ADMIN',
        joinedAt: '2026-01-01T00:00:00Z',
      },
    ]);

    vi.spyOn(dashboardService, 'getOrganizations').mockResolvedValue([
      {
        id: 'org-1',
        name: 'InfraXen AWS Lab',
        slug: 'infraxen-aws-lab',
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

    vi.spyOn(findingsService, 'getFindingsSummary').mockResolvedValue(sampleSummary);
    vi.spyOn(findingsService, 'getFindings').mockResolvedValue(samplePage);
  });

  it('opens drawer on finding selection, fetches details, renders nested evidence, and closes cleanly', async () => {
    const detailSpy = vi
      .spyOn(findingsService, 'getFindingDetails')
      .mockResolvedValue(resourceFinding);

    renderWithProviders(<InfrastructureInsightsPage />, { initialEntries: ['/app/insights'] });

    const row = await screen.findByRole('row', {
      name: /Inspect finding Potentially unattached EBS volume: vol-0abc123/i,
    });
    fireEvent.click(row);

    expect(detailSpy).toHaveBeenCalledWith('org-1', 'finding-1');

    const dialog = await screen.findByRole('dialog', { name: 'Infrastructure finding details' });
    expect(await within(dialog).findByText('EBS_POTENTIALLY_UNATTACHED')).toBeInTheDocument();
    expect(within(dialog).getByText('Volume is available with no attached EC2 instances.')).toBeInTheDocument();
    expect(within(dialog).getByText(/AWS Mumbai Lab/)).toBeInTheDocument();

    // Structured evidence viewer renders nested values cleanly
    const evidenceRegion = within(dialog).getByRole('region', {
      name: 'Structured finding evidence',
    });
    expect(within(evidenceRegion).getByText('vol-0abc123')).toBeInTheDocument();
    expect(within(evidenceRegion).getByText('100')).toBeInTheDocument();
    expect(within(evidenceRegion).getByText('true')).toBeInTheDocument();
    expect(within(evidenceRegion).getByText('ap-south-1a')).toBeInTheDocument();
    expect(within(evidenceRegion).getByText('null')).toBeInTheDocument();
    expect(within(evidenceRegion).getByText('backup')).toBeInTheDocument();

    // Raw evidence JSON toggles cleanly
    const rawToggle = within(dialog).getByRole('button', { name: /Raw Evidence \(JSON\)/i });
    expect(rawToggle).toHaveAttribute('aria-expanded', 'false');
    fireEvent.click(rawToggle);
    expect(rawToggle).toHaveAttribute('aria-expanded', 'true');
    expect(within(dialog).getByRole('region', { name: 'Raw evidence JSON' })).toBeVisible();

    // Close drawer
    fireEvent.click(within(dialog).getByRole('button', { name: 'Close finding details drawer' }));
    await waitFor(() => {
      expect(screen.queryByRole('dialog', { name: 'Infrastructure finding details' })).not.toBeInTheDocument();
    });
  });

  it('shows loading skeleton, error state with retry, and omits resource button for connection-level findings', async () => {
    let resolvePending: ((val: CloudFindingResponse) => void) | null = null;
    const detailSpy = vi
      .spyOn(findingsService, 'getFindingDetails')
      .mockImplementationOnce(
        () =>
          new Promise((resolve) => {
            resolvePending = resolve;
          }),
      )
      .mockRejectedValueOnce({ status: 404, message: 'Finding no longer exists' })
      .mockResolvedValueOnce(connectionFinding);

    renderWithProviders(<InfrastructureInsightsPage />, { initialEntries: ['/app/insights'] });

    const row = await screen.findByRole('row', {
      name: /Inspect finding Cloud inventory may be stale for AWS Mumbai Lab/i,
    });
    fireEvent.click(row);

    expect(await screen.findByLabelText('Loading finding details')).toBeInTheDocument();

    resolvePending!(connectionFinding);

    const dialog = await screen.findByRole('dialog', { name: 'Infrastructure finding details' });
    expect(
      await within(dialog).findByText(/Connection-level observation — no individual cloud resource/),
    ).toBeInTheDocument();
    expect(within(dialog).queryByRole('button', { name: 'View Resource' })).not.toBeInTheDocument();
    expect(within(dialog).getByText('RESOLVED')).toBeInTheDocument();
    expect(
      within(dialog).getByText('No structured evidence recorded for this finding.'),
    ).toBeInTheDocument();

    // Close and reopen second finding to trigger 404 error -> Retry succeeds
    fireEvent.click(within(dialog).getByRole('button', { name: 'Close finding details drawer' }));
    await waitFor(() => {
      expect(screen.queryByRole('dialog', { name: 'Infrastructure finding details' })).not.toBeInTheDocument();
    });

    const row1 = screen.getByRole('row', {
      name: /Inspect finding Potentially unattached EBS volume: vol-0abc123/i,
    });
    fireEvent.click(row1);

    expect(await screen.findByText('Unable to load finding details')).toBeInTheDocument();
    expect(screen.getByText('Finding no longer exists')).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: 'Retry Details' }));
    await waitFor(() => {
      expect(detailSpy).toHaveBeenCalledTimes(3);
    });
  });

  it('navigates to Resource Inventory and selects resource when View Resource is clicked', async () => {
    vi.spyOn(findingsService, 'getFindingDetails').mockResolvedValue(resourceFinding);

    renderWithProviders(
      <>
        <Routes>
          <Route path="/app/insights" element={<InfrastructureInsightsPage />} />
          <Route path="/app/resources" element={<LocationProbe />} />
        </Routes>
      </>,
      { initialEntries: ['/app/insights'] },
    );

    const row = await screen.findByRole('row', {
      name: /Inspect finding Potentially unattached EBS volume: vol-0abc123/i,
    });
    fireEvent.click(row);

    const viewBtn = await screen.findByRole('button', { name: 'View Resource' });
    fireEvent.click(viewBtn);

    expect(useUiStore.getState().selectedInspectorResourceId).toBe('res-1');
    expect(await screen.findByTestId('current-route')).toHaveTextContent(
      '/app/resources?cloudConnectionId=conn-1',
    );
  });

  it('clears selected finding and closes drawer on organization switch', async () => {
    vi.spyOn(findingsService, 'getFindingDetails').mockResolvedValue(resourceFinding);

    renderWithProviders(<InfrastructureInsightsPage />, { initialEntries: ['/app/insights'] });

    const row = await screen.findByRole('row', {
      name: /Inspect finding Potentially unattached EBS volume: vol-0abc123/i,
    });
    fireEvent.click(row);

    expect(
      await screen.findByRole('dialog', { name: 'Infrastructure finding details' }),
    ).toBeInTheDocument();

    act(() => {
      useAuthStore.getState().setActiveOrganizationId('org-2');
    });

    await waitFor(() => {
      expect(
        screen.queryByRole('dialog', { name: 'Infrastructure finding details' }),
      ).not.toBeInTheDocument();
    });
  });

  it('renders EvidenceViewer empty state safely for null or non-object evidence', () => {
    renderWithProviders(<EvidenceViewer evidence={null} />);
    expect(
      screen.getByText('No structured evidence recorded for this finding.'),
    ).toBeInTheDocument();
  });

  it('supports Acknowledge, Resolve confirmation, and Reopen status flows with loading, toast, and cache refresh', async () => {
    const ackedFinding: CloudFindingResponse = {
      ...resourceFinding,
      status: 'ACKNOWLEDGED',
    };
    const resolvedFinding: CloudFindingResponse = {
      ...resourceFinding,
      status: 'RESOLVED',
      resolvedAt: '2026-01-03T12:00:00Z',
    };
    const reopenedFinding: CloudFindingResponse = {
      ...resourceFinding,
      status: 'OPEN',
      resolvedAt: null,
    };

    vi.spyOn(findingsService, 'getFindingDetails').mockResolvedValue(resourceFinding);
    const listSpy = vi
      .spyOn(findingsService, 'getFindings')
      .mockResolvedValue(samplePage);
    const summarySpy = vi
      .spyOn(findingsService, 'getFindingsSummary')
      .mockResolvedValue(sampleSummary);

    let resolvePendingPatch: ((val: CloudFindingResponse) => void) | null = null;
    const patchSpy = vi
      .spyOn(findingsService, 'updateFindingStatus')
      .mockImplementationOnce(
        () =>
          new Promise((resolve) => {
            resolvePendingPatch = resolve;
          }),
      )
      .mockResolvedValueOnce(resolvedFinding)
      .mockResolvedValueOnce(reopenedFinding);

    renderWithProviders(<InfrastructureInsightsPage />, { initialEntries: ['/app/insights'] });

    const row = await screen.findByRole('row', {
      name: /Inspect finding Potentially unattached EBS volume: vol-0abc123/i,
    });
    fireEvent.click(row);

    const dialog = await screen.findByRole('dialog', { name: 'Infrastructure finding details' });
    const ackBtn = await within(dialog).findByRole('button', { name: 'Acknowledge' });
    const resolveBtn = within(dialog).getByRole('button', { name: 'Resolve' });
    expect(ackBtn).toBeEnabled();
    expect(resolveBtn).toBeEnabled();

    // 1. Acknowledge triggers immediate mutation with loading/disabled buttons
    fireEvent.click(ackBtn);
    await waitFor(() => {
      expect(patchSpy).toHaveBeenNthCalledWith(1, 'org-1', 'finding-1', {
        status: 'ACKNOWLEDGED',
      });
    });
    expect(within(dialog).getByRole('button', { name: 'Resolve' })).toBeDisabled();

    resolvePendingPatch!(ackedFinding);

    expect(await within(dialog).findByText('Finding acknowledged.')).toBeInTheDocument();
    expect(within(dialog).getByText('ACKNOWLEDGED')).toBeInTheDocument();
    expect(useToastStore.getState().toasts.some((t) => t.message === 'Finding acknowledged.')).toBe(
      true,
    );
    await waitFor(() => {
      expect(listSpy.mock.calls.length).toBeGreaterThanOrEqual(2);
      expect(summarySpy.mock.calls.length).toBeGreaterThanOrEqual(2);
    });

    // 2. Resolve opens confirmation modal -> Confirm Resolve
    fireEvent.click(within(dialog).getByRole('button', { name: 'Resolve' }));
    const confirmModal = await screen.findByRole('dialog', {
      name: 'Resolve infrastructure finding',
    });
    fireEvent.click(within(confirmModal).getByRole('button', { name: 'Confirm Resolve' }));

    await waitFor(() => {
      expect(patchSpy).toHaveBeenNthCalledWith(2, 'org-1', 'finding-1', { status: 'RESOLVED' });
    });
    expect(await within(dialog).findByText('Finding marked as resolved.')).toBeInTheDocument();
    expect(within(dialog).getByText('RESOLVED')).toBeInTheDocument();

    // 3. Reopen transitions RESOLVED -> OPEN cleanly
    fireEvent.click(within(dialog).getByRole('button', { name: 'Reopen' }));
    await waitFor(() => {
      expect(patchSpy).toHaveBeenNthCalledWith(3, 'org-1', 'finding-1', { status: 'OPEN' });
    });
    expect(await within(dialog).findByText('Finding reopened.')).toBeInTheDocument();
    expect(within(dialog).getByText('OPEN')).toBeInTheDocument();
  });

  it('shows inline error feedback and allows retry when status update fails', async () => {
    vi.spyOn(findingsService, 'getFindingDetails').mockResolvedValue(resourceFinding);
    const patchSpy = vi
      .spyOn(findingsService, 'updateFindingStatus')
      .mockRejectedValueOnce({ status: 500, message: 'Server error updating status' })
      .mockResolvedValueOnce({ ...resourceFinding, status: 'ACKNOWLEDGED' });

    renderWithProviders(<InfrastructureInsightsPage />, { initialEntries: ['/app/insights'] });

    const row = await screen.findByRole('row', {
      name: /Inspect finding Potentially unattached EBS volume: vol-0abc123/i,
    });
    fireEvent.click(row);

    const dialog = await screen.findByRole('dialog', { name: 'Infrastructure finding details' });
    fireEvent.click(await within(dialog).findByRole('button', { name: 'Acknowledge' }));

    const alert = await within(dialog).findByRole('alert');
    expect(alert).toHaveTextContent('Server error updating status');

    // Retry succeeds while drawer stays open
    fireEvent.click(within(dialog).getByRole('button', { name: 'Acknowledge' }));
    await waitFor(() => {
      expect(patchSpy).toHaveBeenCalledTimes(2);
    });
    expect(await within(dialog).findByText('Finding acknowledged.')).toBeInTheDocument();
  });

  it('enables status actions for OWNER and disables them with read-only notice for MEMBER', async () => {
    const membersSpy = vi
      .spyOn(organizationService, 'listMembers')
      .mockResolvedValue([
        {
          userId: 'user-1',
          name: 'Member User',
          email: 'member@infraxen.io',
          role: 'MEMBER',
          joinedAt: '2026-01-01T00:00:00Z',
        },
      ]);
    vi.spyOn(findingsService, 'getFindingDetails').mockResolvedValue(resourceFinding);
    const patchSpy = vi.spyOn(findingsService, 'updateFindingStatus');

    const { unmount } = renderWithProviders(<InfrastructureInsightsPage />, {
      initialEntries: ['/app/insights'],
    });

    expect(await screen.findByText(/read-only access/i)).toBeInTheDocument();
    const row = await screen.findByRole('row', {
      name: /Inspect finding Potentially unattached EBS volume: vol-0abc123/i,
    });
    fireEvent.click(row);

    const dialog = await screen.findByRole('dialog', { name: 'Infrastructure finding details' });
    const ackBtn = await within(dialog).findByRole('button', { name: 'Acknowledge' });
    const resolveBtn = within(dialog).getByRole('button', { name: 'Resolve' });
    expect(ackBtn).toBeDisabled();
    expect(resolveBtn).toBeDisabled();
    expect(within(dialog).getByText(/ADMIN or OWNER role is required/i)).toBeInTheDocument();
    expect(patchSpy).not.toHaveBeenCalled();

    unmount();

    // Verify OWNER can mutate
    membersSpy.mockResolvedValue([
      {
        userId: 'user-1',
        name: 'Owner User',
        email: 'owner@infraxen.io',
        role: 'OWNER',
        joinedAt: '2026-01-01T00:00:00Z',
      },
    ]);

    renderWithProviders(<InfrastructureInsightsPage />, { initialEntries: ['/app/insights'] });
    const ownerRow = await screen.findByRole('row', {
      name: /Inspect finding Potentially unattached EBS volume: vol-0abc123/i,
    });
    fireEvent.click(ownerRow);

    const ownerDialog = await screen.findByRole('dialog', {
      name: 'Infrastructure finding details',
    });
    expect(
      await within(ownerDialog).findByRole('button', { name: 'Acknowledge' }),
    ).toBeEnabled();
    expect(within(ownerDialog).getByRole('button', { name: 'Resolve' })).toBeEnabled();
  });
});
