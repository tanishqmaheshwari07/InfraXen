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
import {
  CLOUD_FINDING_RULE_IDS,
  CLOUD_FINDING_TYPES,
  type CloudFindingResponse,
  type CloudFindingSummaryResponse,
  type PagedResponse,
} from '@/types/findings';
import type { CloudRiskScoreResponse } from '@/types/risk';

const p1Finding: CloudFindingResponse = {
  id: 'finding-p1',
  organizationId: 'org-1',
  cloudConnectionId: 'conn-1',
  resourceId: 'res-ec2-1',
  ruleId: 'EC2_PUBLIC_EXPOSURE_PATH',
  findingType: 'NETWORK_EXPOSURE',
  severity: 'CRITICAL',
  title: 'EC2 instance exposed to internet with unrestricted sensitive/all-traffic ingress: web-01',
  description: 'Confirmed exposure path via subnet, route table, IGW, and security group.',
  status: 'OPEN',
  evidence: {
    instanceId: 'i-web01',
    publicIp: '203.0.113.10',
    subnetId: 'subnet-pub',
    routeTableId: 'rtb-pub',
    routeTableAssociationType: 'EXPLICIT',
    internetGatewayId: 'igw-1',
    defaultRouteCidr: '0.0.0.0/0',
    exposedSecurityGroupIds: ['sg-pub'],
    exposedRules: [
      {
        securityGroupId: 'sg-pub',
        ipProtocol: 'tcp',
        fromPort: 22,
        toPort: 22,
        unrestrictedCidrs: ['0.0.0.0/0'],
      },
    ],
  },
  firstDetectedAt: '2026-01-01T10:00:00Z',
  lastDetectedAt: '2026-01-02T12:00:00Z',
  lastEvaluatedAt: '2026-01-02T12:00:00Z',
  resolvedAt: null,
  createdAt: '2026-01-01T10:00:00Z',
  updatedAt: '2026-01-02T12:00:00Z',
};

const p2Finding: CloudFindingResponse = {
  id: 'finding-p2',
  organizationId: 'org-1',
  cloudConnectionId: 'conn-1',
  resourceId: 'res-sg-1',
  ruleId: 'SECURITY_GROUP_UNRESTRICTED_INGRESS_IN_USE',
  findingType: 'NETWORK_EXPOSURE',
  severity: 'HIGH',
  title: 'Security group in use allows unrestricted sensitive/all-traffic ingress: sg-priv',
  description: 'Attached to active private workloads.',
  status: 'OPEN',
  evidence: {
    securityGroupId: 'sg-priv',
    p1OverlapClassification: 'PARTIAL_OVERLAP_UNCOVERED_WORKLOADS',
    uncoveredWorkloadIds: ['i-priv'],
  },
  firstDetectedAt: '2026-01-01T10:00:00Z',
  lastDetectedAt: '2026-01-02T11:00:00Z',
  lastEvaluatedAt: '2026-01-02T11:00:00Z',
  resolvedAt: null,
  createdAt: '2026-01-01T10:00:00Z',
  updatedAt: '2026-01-02T11:00:00Z',
};

const p3Finding: CloudFindingResponse = {
  id: 'finding-p3',
  organizationId: 'org-1',
  cloudConnectionId: 'conn-1',
  resourceId: 'res-ec2-2',
  ruleId: 'EC2_PUBLIC_IP_WITHOUT_IGW_PATH',
  findingType: 'NETWORK_EXPOSURE',
  severity: 'INFO',
  title: 'EC2 instance has public IP with incomplete network path context: i-incomplete',
  description: 'Missing subnet or route table context.',
  status: 'OPEN',
  evidence: {
    instanceId: 'i-incomplete',
    publicIp: '203.0.113.50',
    contextStatus: 'INCOMPLETE_TOPOLOGY',
  },
  firstDetectedAt: '2026-01-01T10:00:00Z',
  lastDetectedAt: '2026-01-02T10:30:00Z',
  lastEvaluatedAt: '2026-01-02T10:30:00Z',
  resolvedAt: null,
  createdAt: '2026-01-01T10:00:00Z',
  updatedAt: '2026-01-02T10:30:00Z',
};

const p4Finding: CloudFindingResponse = {
  id: 'finding-p4',
  organizationId: 'org-1',
  cloudConnectionId: 'conn-1',
  resourceId: 'res-nat-1',
  ruleId: 'NAT_GATEWAY_POTENTIALLY_UNUSED',
  findingType: 'COST_OBSERVATION',
  severity: 'MEDIUM',
  title: 'Potentially unused NAT gateway: nat-01',
  description: 'Not referenced by any active route table.',
  status: 'OPEN',
  evidence: {
    natGatewayId: 'nat-01',
    vpcId: 'vpc-1',
    checkedRouteTableIds: ['rtb-1'],
    routeUsageResult: 'NO_ACTIVE_ROUTE_REFERENCE',
  },
  firstDetectedAt: '2026-01-01T10:00:00Z',
  lastDetectedAt: '2026-01-02T10:00:00Z',
  lastEvaluatedAt: '2026-01-02T10:00:00Z',
  resolvedAt: null,
  createdAt: '2026-01-01T10:00:00Z',
  updatedAt: '2026-01-02T10:00:00Z',
};

const p5Finding: CloudFindingResponse = {
  id: 'finding-p5',
  organizationId: 'org-1',
  cloudConnectionId: 'conn-1',
  resourceId: 'res-ec2-3',
  ruleId: 'EC2_UNENCRYPTED_ATTACHED_EBS',
  findingType: 'DATA_PROTECTION',
  severity: 'MEDIUM',
  title: 'EC2 instance has unencrypted attached EBS storage: db-01',
  description: 'Attached EBS volumes report encrypted=false.',
  status: 'OPEN',
  evidence: {
    instanceId: 'i-db01',
    unencryptedVolumeCount: 1,
    attachedVolumeIds: ['vol-unenc'],
    totalUnencryptedGiB: 100,
    volumes: [{ volumeId: 'vol-unenc', encrypted: false, sizeGiB: 100 }],
  },
  firstDetectedAt: '2026-01-01T10:00:00Z',
  lastDetectedAt: '2026-01-02T09:30:00Z',
  lastEvaluatedAt: '2026-01-02T09:30:00Z',
  resolvedAt: null,
  createdAt: '2026-01-01T10:00:00Z',
  updatedAt: '2026-01-02T09:30:00Z',
};

const allNewFindings = [p1Finding, p2Finding, p3Finding, p4Finding, p5Finding];

const samplePage: PagedResponse<CloudFindingResponse> = {
  content: allNewFindings,
  page: 0,
  size: 20,
  totalElements: allNewFindings.length,
  totalPages: 1,
  first: true,
  last: true,
  hasNext: false,
  hasPrevious: false,
};

const sampleSummary: CloudFindingSummaryResponse = {
  organizationId: 'org-1',
  cloudConnectionId: null,
  totalFindings: 5,
  countsByStatus: { OPEN: 5, ACKNOWLEDGED: 0, RESOLVED: 0 },
  countsBySeverity: { CRITICAL: 1, HIGH: 1, MEDIUM: 2, LOW: 0, INFO: 1 },
};

const initialRiskScore: CloudRiskScoreResponse = {
  organizationId: 'org-1',
  cloudConnectionId: null,
  score: 72,
  riskLevel: 'CRITICAL',
  evaluatedAt: '2026-01-02T12:00:00Z',
  rawWeightedPoints: 133.45,
  totalWeightedPoints: 128.0,
  activeFindingCount: 5,
  openFindingCount: 5,
  acknowledgedFindingCount: 0,
  resolvedFindingCount: 0,
  breakdownBySeverity: {
    CRITICAL: { openCount: 1, acknowledgedCount: 0, rawPoints: 70, effectivePoints: 70 },
    HIGH: { openCount: 1, acknowledgedCount: 0, rawPoints: 29.75, effectivePoints: 29.75 },
    MEDIUM: { openCount: 2, acknowledgedCount: 0, rawPoints: 27.75, effectivePoints: 27.75 },
    LOW: { openCount: 0, acknowledgedCount: 0, rawPoints: 0, effectivePoints: 0 },
    INFO: { openCount: 1, acknowledgedCount: 0, rawPoints: 0.7, effectivePoints: 0.7 },
  },
  breakdownByFindingType: {
    NETWORK_EXPOSURE: { count: 3, effectivePoints: 100.45 },
    COST_OBSERVATION: { count: 1, effectivePoints: 13.5 },
    DATA_PROTECTION: { count: 1, effectivePoints: 14.25 },
  },
  topRiskDrivers: [
    {
      findingId: p1Finding.id,
      cloudConnectionId: 'conn-1',
      resourceId: p1Finding.resourceId,
      ruleId: p1Finding.ruleId,
      findingType: p1Finding.findingType,
      severity: p1Finding.severity,
      status: p1Finding.status,
      title: p1Finding.title,
      effectivePoints: 70,
    },
    {
      findingId: p5Finding.id,
      cloudConnectionId: 'conn-1',
      resourceId: p5Finding.resourceId,
      ruleId: p5Finding.ruleId,
      findingType: p5Finding.findingType,
      severity: p5Finding.severity,
      status: p5Finding.status,
      title: p5Finding.title,
      effectivePoints: 14.25,
    },
  ],
  connectionBreakdown: [
    {
      cloudConnectionId: 'conn-1',
      connectionName: 'AWS Mumbai Lab',
      score: 72,
      riskLevel: 'CRITICAL',
      activeFindingCount: 5,
    },
  ],
};

describe('Phase 3.2 Chunk 5 — Cross-resource finding types and regression integration', () => {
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

    vi.spyOn(findingsService, 'getFindingsSummary').mockResolvedValue(sampleSummary);
    vi.spyOn(healthService, 'getHealthOverview').mockResolvedValue({
      organizationId: 'org-1',
      cloudConnectionId: null,
      riskScore: 72,
      riskLevel: 'CRITICAL',
      evaluatedAt: '2026-01-02T12:00:00Z',
      activeResourcesCount: 20,
      staleResourcesCount: 0,
      deletedResourcesCount: 0,
      activeFindingsCount: 5,
      openFindingsCount: 5,
      acknowledgedFindingsCount: 0,
      resolvedFindingsCount: 0,
      criticalFindingsCount: 1,
      highFindingsCount: 1,
      connectionCount: 1,
      staleConnectionCount: 0,
      syncStatus: 'SUCCESS',
      lastSuccessfulSyncAt: '2026-01-02T11:30:00Z',
      lastSyncAttemptAt: '2026-01-02T11:30:00Z',
      inventoryStale: false,
    });
  });

  it('exposes all backend finding categories and rule IDs without mismatch', () => {
    expect(CLOUD_FINDING_TYPES).toEqual([
      'NETWORK_EXPOSURE',
      'DATA_PROTECTION',
      'COST_OBSERVATION',
      'TOPOLOGY_GAP',
      'STALE_INVENTORY',
      'UNUSED_NETWORK_RESOURCE',
    ]);
    expect(CLOUD_FINDING_RULE_IDS).toContain('EC2_PUBLIC_EXPOSURE_PATH');
    expect(CLOUD_FINDING_RULE_IDS).toContain('EC2_PUBLIC_IP_WITHOUT_IGW_PATH');
    expect(CLOUD_FINDING_RULE_IDS).toContain('SECURITY_GROUP_UNRESTRICTED_INGRESS_IN_USE');
    expect(CLOUD_FINDING_RULE_IDS).toContain('NAT_GATEWAY_POTENTIALLY_UNUSED');
    expect(CLOUD_FINDING_RULE_IDS).toContain('EC2_UNENCRYPTED_ATTACHED_EBS');
  });

  it('renders P1-P5 findings, filters by new categories and rule IDs, and drills down into drawer evidence', async () => {
    const findingsSpy = vi.spyOn(findingsService, 'getFindings').mockResolvedValue(samplePage);
    const riskSpy = vi.spyOn(riskService, 'getRiskScore').mockResolvedValue(initialRiskScore);
    const detailSpy = vi
      .spyOn(findingsService, 'getFindingDetails')
      .mockImplementation(async (_orgId, findingId) => {
        return allNewFindings.find((f) => f.id === findingId) ?? p1Finding;
      });
    vi.spyOn(findingsService, 'updateFindingStatus').mockResolvedValue({
      ...p1Finding,
      status: 'ACKNOWLEDGED',
    });

    renderWithProviders(<InfrastructureInsightsPage />, { initialEntries: ['/app/insights'] });

    const table = await screen.findByRole('table');
    expect(within(table).getByText(p1Finding.title)).toBeInTheDocument();
    expect(within(table).getByText(p2Finding.title)).toBeInTheDocument();
    expect(within(table).getByText(p3Finding.title)).toBeInTheDocument();
    expect(within(table).getByText(p4Finding.title)).toBeInTheDocument();
    expect(within(table).getByText(p5Finding.title)).toBeInTheDocument();
    expect(within(table).getAllByText('Network Exposure').length).toBeGreaterThanOrEqual(3);
    expect(within(table).getByText('Cost Observation')).toBeInTheDocument();
    expect(within(table).getByText('Data Protection')).toBeInTheDocument();

    // Filter by NETWORK_EXPOSURE
    fireEvent.change(screen.getByLabelText('Filter by finding type'), {
      target: { value: 'NETWORK_EXPOSURE' },
    });
    await waitFor(() => {
      expect(findingsSpy).toHaveBeenLastCalledWith(
        'org-1',
        expect.objectContaining({ findingType: 'NETWORK_EXPOSURE' }),
      );
    });

    // Filter by DATA_PROTECTION
    fireEvent.change(screen.getByLabelText('Filter by finding type'), {
      target: { value: 'DATA_PROTECTION' },
    });
    await waitFor(() => {
      expect(findingsSpy).toHaveBeenLastCalledWith(
        'org-1',
        expect.objectContaining({ findingType: 'DATA_PROTECTION' }),
      );
    });

    // Filter by ruleId
    fireEvent.change(screen.getByLabelText('Filter by rule ID'), {
      target: { value: 'EC2_UNENCRYPTED_ATTACHED_EBS' },
    });
    await waitFor(() => {
      expect(findingsSpy).toHaveBeenLastCalledWith(
        'org-1',
        expect.objectContaining({ ruleId: 'EC2_UNENCRYPTED_ATTACHED_EBS' }),
      );
    });

    // Drill down from Risk Overview top driver -> opens drawer with P1 evidence
    const overview = screen.getByLabelText('Infrastructure Risk Overview');
    fireEvent.click(
      within(overview).getByRole('button', {
        name: `Inspect risk driver ${p1Finding.title}`,
      }),
    );

    const dialog = await screen.findByRole('dialog', { name: 'Infrastructure finding details' });
    expect(within(dialog).getByText('EC2_PUBLIC_EXPOSURE_PATH')).toBeInTheDocument();
    expect(within(dialog).getByText('203.0.113.10')).toBeInTheDocument();
    expect(within(dialog).getByText('igw-1')).toBeInTheDocument();

    // Acknowledge P1 finding -> invalidates risk score cache
    const riskCallsBeforeAck = riskSpy.mock.calls.length;
    fireEvent.click(within(dialog).getByRole('button', { name: 'Acknowledge' }));
    await waitFor(() => {
      expect(riskSpy.mock.calls.length).toBeGreaterThan(riskCallsBeforeAck);
    });
    fireEvent.click(screen.getByRole('button', { name: 'Close finding details drawer' }));

    // Open P3 with optional/missing fields (no vpcId, no routeTableId) -> renders gracefully
    fireEvent.click(within(table).getByText(p3Finding.title));
    await waitFor(() => expect(detailSpy).toHaveBeenCalledWith('org-1', 'finding-p3'));
    const p3Dialog = await screen.findByRole('dialog', { name: 'Infrastructure finding details' });
    expect(within(p3Dialog).getByText('INCOMPLETE_TOPOLOGY')).toBeInTheDocument();

    // Switch organization -> resets filters and prevents stale org data
    act(() => {
      useAuthStore.getState().setActiveOrganizationId('org-2');
    });
    await waitFor(() => {
      expect(riskSpy).toHaveBeenLastCalledWith('org-2', null);
    });
  });
});
