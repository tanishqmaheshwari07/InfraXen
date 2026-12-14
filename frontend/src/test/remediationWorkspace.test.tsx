import React from 'react';
import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { Route, Routes, useLocation } from 'react-router-dom';
import { InsightFindingDrawer } from '@/components/insights/InsightFindingDrawer';
import { findingsService } from '@/services/findingsService';
import { remediationService } from '@/services/remediationService';
import type { CloudConnectionSummary } from '@/services/dashboardService';
import { renderWithProviders, seedAuthenticatedSession } from '@/test/testUtils';
import type { CloudFindingResponse } from '@/types/findings';
import type {
  RemediationImpactResponse,
  RemediationPlanResponse,
  RemediationRecommendationResponse,
} from '@/types/remediation';

function LocationProbe() {
  const loc = useLocation();
  return <div data-testid="current-route">{`${loc.pathname}${loc.search}`}</div>;
}

const sampleConnection: CloudConnectionSummary = {
  id: 'conn-1',
  connectionName: 'AWS Mumbai Lab',
  provider: 'AWS',
  roleArn: 'arn:aws:iam::123456789012:role/InfraXenReadOnly',
  accountId: '123456789012',
  region: 'ap-south-1',
  status: 'CONNECTED',
  lastVerifiedAt: '2026-01-02T10:00:00Z',
  createdAt: '2026-01-01T10:00:00Z',
};

const sampleConnectionsMap = new Map<string, CloudConnectionSummary>([['conn-1', sampleConnection]]);

const resourceFinding: CloudFindingResponse = {
  id: 'finding-1',
  organizationId: 'org-1',
  cloudConnectionId: 'conn-1',
  resourceId: 'res-ec2-1',
  ruleId: 'EC2_PUBLIC_EXPOSURE_PATH',
  findingType: 'NETWORK_EXPOSURE',
  severity: 'HIGH',
  title: 'EC2 instance reachable from internet via IGW route and open SG',
  description: 'Instance has public IP, IGW default route, and 0.0.0.0/0 SSH ingress.',
  status: 'OPEN',
  evidence: { instanceId: 'i-0123456789abcdef0' },
  firstDetectedAt: '2026-01-01T10:00:00Z',
  lastDetectedAt: '2026-01-02T12:00:00Z',
  lastEvaluatedAt: '2026-01-02T12:00:00Z',
  resolvedAt: null,
  createdAt: '2026-01-01T10:00:00Z',
  updatedAt: '2026-01-02T12:00:00Z',
};

const connectionFinding: CloudFindingResponse = {
  ...resourceFinding,
  id: 'finding-conn',
  resourceId: null,
  ruleId: 'INVENTORY_POTENTIALLY_STALE',
  findingType: 'STALE_INVENTORY',
  severity: 'INFO',
  title: 'Cloud inventory may be stale for AWS Mumbai Lab',
  description: 'No recent successful sync completed.',
};

const sampleRecommendation: RemediationRecommendationResponse = {
  findingId: 'finding-1',
  ruleId: 'EC2_PUBLIC_EXPOSURE_PATH',
  findingTitle: 'EC2 instance reachable from internet via IGW route and open SG',
  findingType: 'NETWORK_EXPOSURE',
  severity: 'HIGH',
  status: 'OPEN',
  resourceId: 'res-ec2-1',
  cloudConnectionId: 'conn-1',
  rootCause:
    'EC2 instance is attached to a subnet routing 0.0.0.0/0 to an Internet Gateway with open ingress.',
  whyItMatters: 'Direct internet exposure increases brute-force and lateral-movement risk.',
  recommendedAction:
    'Replace 0.0.0.0/0 ingress rules with specific corporate CIDR ranges or move the workload behind a private subnet and bastion/SSM.',
  recommendedSteps: [
    {
      order: 1,
      stepType: 'INVESTIGATION',
      title: 'Inspect active inbound traffic',
      detail: 'Verify source IPs hitting port 22.',
      manualActionRequired: true,
    },
  ],
  priority: 'HIGH',
  safetyLevel: 'HIGH_IMPACT',
  reversible: true,
  requiresManualApproval: true,
  impactWarning: 'Restricting ingress CIDRs immediately blocks active public SSH/HTTP sessions.',
  prerequisites: ['Confirm approved corporate VPN CIDR ranges'],
  expectedOutcome: 'EC2 instance is no longer reachable from 0.0.0.0/0.',
  verificationSteps: ['Confirm InfraXen re-scan clears EC2_PUBLIC_EXPOSURE_PATH'],
  executionSupported: false,
};

const samplePlan: RemediationPlanResponse = {
  planId: 'plan-1',
  findingId: 'finding-1',
  ruleId: 'EC2_PUBLIC_EXPOSURE_PATH',
  findingTitle: 'EC2 instance reachable from internet via IGW route and open SG',
  findingType: 'NETWORK_EXPOSURE',
  severity: 'HIGH',
  status: 'OPEN',
  resourceId: 'res-ec2-1',
  cloudConnectionId: 'conn-1',
  planTitle: 'Restrict public internet exposure path to EC2 instance',
  planSummary:
    '4-step manual remediation plan to inspect active traffic, narrow CIDR ingress, and verify reachability.',
  rootCause:
    'EC2 instance is attached to a subnet routing 0.0.0.0/0 to an Internet Gateway with open ingress.',
  steps: [
    {
      order: 1,
      stepType: 'INVESTIGATION',
      title: 'Audit active inbound connections and VPC flow logs',
      detail: 'Confirm which source IPs legitimately access port 22 or 443.',
      manualActionRequired: true,
    },
    {
      order: 2,
      stepType: 'PREREQUISITE',
      title: 'Enable AWS Systems Manager Session Manager fallback',
      detail: 'Ensure emergency administrative access does not rely on public SSH.',
      manualActionRequired: true,
    },
    {
      order: 3,
      stepType: 'CORRECTIVE_ACTION',
      title: 'Replace 0.0.0.0/0 rule in Security Group with corporate CIDR',
      detail: 'Update the Terraform module or AWS EC2 Security Group rule.',
      manualActionRequired: true,
    },
    {
      order: 4,
      stepType: 'VERIFICATION',
      title: 'Re-run InfraXen discovery and confirm finding resolution',
      detail: 'Trigger an AWS discovery sync and verify the finding transitions to RESOLVED.',
      manualActionRequired: true,
    },
  ],
  prerequisites: [
    'Confirm approved corporate VPN CIDR ranges',
    'Verify AWS Console or IaC write access',
  ],
  expectedOutcome: 'EC2 instance is no longer reachable from 0.0.0.0/0.',
  verificationChecklist: [
    'Confirm authorized users can still connect via VPN/SSM',
    'Confirm InfraXen re-scan clears EC2_PUBLIC_EXPOSURE_PATH',
  ],
  safetyLevel: 'HIGH_IMPACT',
  priority: 'HIGH',
  reversible: true,
  manualActionRequired: true,
  requiresManualApproval: true,
  impactWarning: 'Restricting ingress CIDRs immediately blocks active public SSH/HTTP sessions.',
  executionSupported: false,
};

const sampleImpact: RemediationImpactResponse = {
  findingId: 'finding-1',
  ruleId: 'EC2_PUBLIC_EXPOSURE_PATH',
  targetResourceId: 'res-ec2-1',
  cloudConnectionId: 'conn-1',
  targetResourceName: 'web-prod-01',
  targetResourceType: 'EC2_INSTANCE',
  targetExternalResourceId: 'i-0123456789abcdef0',
  analyzedAt: '2026-01-02T12:00:00Z',
  maxTraversalDepth: 2,
  maxDepthReached: 2,
  totalPotentiallyAffectedCount: 2,
  directlyAffectedResources: [
    {
      resourceId: 'res-sg-1',
      externalResourceId: 'sg-0ff112233',
      resourceName: 'prod-web-sg',
      resourceType: 'SECURITY_GROUP',
      lifecycleStatus: 'ACTIVE',
      distance: 1,
      relationshipPath: [
        {
          fromResourceId: 'res-ec2-1',
          toResourceId: 'res-sg-1',
          relationshipType: 'USES_SECURITY_GROUP',
          direction: 'OUTBOUND',
        },
      ],
    },
  ],
  indirectlyAffectedResources: [
    {
      resourceId: 'res-sub-1',
      externalResourceId: 'subnet-09988',
      resourceName: 'public-ap-south-1a',
      resourceType: 'SUBNET',
      lifecycleStatus: 'ACTIVE',
      distance: 2,
      relationshipPath: [
        {
          fromResourceId: 'res-ec2-1',
          toResourceId: 'res-sg-1',
          relationshipType: 'USES_SECURITY_GROUP',
          direction: 'OUTBOUND',
        },
        {
          fromResourceId: 'res-sg-1',
          toResourceId: 'res-sub-1',
          relationshipType: 'IN_SUBNET',
          direction: 'INBOUND',
        },
      ],
    },
  ],
  affectedCountsByType: {
    SECURITY_GROUP: 1,
    SUBNET: 1,
  },
  impactScope: 'MODERATE',
  classificationReason: '2 connected infrastructure resources may be affected across 2 hops.',
  completeness: 'PARTIAL',
  truncated: true,
  warnings: [
    'Impact traversal was truncated at the configured graph depth limit.',
    'Shared Security Group rules may govern additional non-scanned services.',
  ],
  executionSupported: false,
};

function renderDrawer(props?: Partial<React.ComponentProps<typeof InsightFindingDrawer>>) {
  const onClose = props?.onClose ?? vi.fn();
  const onViewResource = props?.onViewResource ?? vi.fn();

  return renderWithProviders(
    <Routes>
      <Route
        path="/app/insights"
        element={
          <>
            <LocationProbe />
            <InsightFindingDrawer
              open={true}
              organizationId="org-1"
              organizationName="Acme Cloud"
              findingId="finding-1"
              connectionsById={sampleConnectionsMap}
              canManageFindings={true}
              isMemberOnly={false}
              onClose={onClose}
              onViewResource={onViewResource}
              {...props}
            />
          </>
        }
      />
      <Route path="/app/topology" element={<LocationProbe />} />
    </Routes>,
    { initialEntries: ['/app/insights'] },
  );
}

describe('Phase 3.4 Chunk 4 — Remediation Workspace UI', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
    seedAuthenticatedSession('org-1', 'user-1');

    vi.spyOn(findingsService, 'getFindingDetails').mockResolvedValue(resourceFinding);
    vi.spyOn(remediationService, 'getRecommendation').mockResolvedValue(sampleRecommendation);
    vi.spyOn(remediationService, 'getPlan').mockResolvedValue(samplePlan);
    vi.spyOn(remediationService, 'getImpact').mockResolvedValue(sampleImpact);
  });

  it('lazy-loads remediation data only when Remediation Workspace tab is activated and renders full read-only guidance', async () => {
    renderDrawer();

    await waitFor(() => {
      expect(screen.getByRole('tab', { name: /Overview & Evidence/i })).toBeInTheDocument();
    });

    // Queries must NOT run until the user opens the Remediation Workspace tab
    expect(remediationService.getRecommendation).not.toHaveBeenCalled();
    expect(remediationService.getPlan).not.toHaveBeenCalled();
    expect(remediationService.getImpact).not.toHaveBeenCalled();

    fireEvent.click(screen.getByRole('tab', { name: /Remediation Workspace/i }));

    await waitFor(() => {
      expect(remediationService.getRecommendation).toHaveBeenCalledWith('org-1', 'finding-1');
      expect(remediationService.getPlan).toHaveBeenCalledWith('org-1', 'finding-1');
      expect(remediationService.getImpact).toHaveBeenCalledWith('org-1', 'finding-1', 2);
    });

    // Safety banner & non-executable guarantee
    expect(screen.getByText(/Manual Guidance Only — Execution Not Supported\./i)).toBeInTheDocument();
    await waitFor(() => {
      expect(screen.getByText(/Execution Supported: No/i)).toBeInTheDocument();
    });

    // Verify no execute/apply/delete buttons exist
    expect(screen.queryByRole('button', { name: /^Execute$/i })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Apply Fix/i })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Auto-Remediate/i })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Delete Resource/i })).not.toBeInTheDocument();

    // Recommendation section
    expect(screen.getByText('Priority: HIGH')).toBeInTheDocument();
    expect(screen.getByText('HIGH_IMPACT')).toBeInTheDocument();
    expect(screen.getByText(/Reversible: Yes/i)).toBeInTheDocument();
    expect(screen.getByText(/Manual Approval: Required/i)).toBeInTheDocument();
    expect(
      screen.getByText(/Restricting ingress CIDRs immediately blocks active public SSH\/HTTP sessions/i),
    ).toBeInTheDocument();
    expect(screen.getByText(/Replace 0\.0\.0\.0\/0 ingress rules/i)).toBeInTheDocument();

    // Ordered plan steps & metadata
    expect(
      screen.getByText('Audit active inbound connections and VPC flow logs'),
    ).toBeInTheDocument();
    expect(screen.getByText('INVESTIGATION')).toBeInTheDocument();
    expect(screen.getByText('PREREQUISITE')).toBeInTheDocument();
    expect(screen.getByText('CORRECTIVE_ACTION')).toBeInTheDocument();
    expect(screen.getByText('VERIFICATION')).toBeInTheDocument();
    expect(screen.getAllByText('Manual AWS/IaC Step').length).toBe(4);
    expect(screen.getByText('Confirm approved corporate VPN CIDR ranges')).toBeInTheDocument();
    expect(
      screen.getByText('EC2 instance is no longer reachable from 0.0.0.0/0.'),
    ).toBeInTheDocument();

    // Impact analysis section: summary, partial/truncated warning, direct & indirect hops
    expect(screen.getByText('Impact: MODERATE')).toBeInTheDocument();
    expect(screen.getByText('PARTIAL')).toBeInTheDocument();
    expect(screen.getByText('Truncated at safety cap')).toBeInTheDocument();
    expect(
      screen.getByText(/Impact traversal was truncated at the configured graph depth limit/i),
    ).toBeInTheDocument();
    expect(screen.getByText('prod-web-sg')).toBeInTheDocument();
    expect(screen.getByText('public-ap-south-1a')).toBeInTheDocument();
    expect(screen.getAllByText(/USES_SECURITY_GROUP/).length).toBeGreaterThanOrEqual(1);
    expect(screen.getByText(/IN_SUBNET/)).toBeInTheDocument();
  });

  it('supports UNKNOWN impact level and connection-scoped findings without resourceId', async () => {
    vi.spyOn(findingsService, 'getFindingDetails').mockResolvedValue(connectionFinding);
    vi.spyOn(remediationService, 'getImpact').mockResolvedValue({
      ...sampleImpact,
      findingId: 'finding-conn',
      targetResourceId: null,
      targetResourceName: null,
      targetResourceType: null,
      targetExternalResourceId: null,
      impactScope: 'UNKNOWN',
      completeness: 'INCOMPLETE',
      truncated: false,
      totalPotentiallyAffectedCount: 0,
      affectedCountsByType: {},
      directlyAffectedResources: [],
      indirectlyAffectedResources: [],
      warnings: ['No target resource is attached to this connection-level finding.'],
    });

    renderDrawer({ findingId: 'finding-conn' });

    await waitFor(() => {
      expect(screen.getByRole('button', { name: /Open Remediation Workspace/i })).toBeInTheDocument();
    });

    fireEvent.click(screen.getByRole('button', { name: /Open Remediation Workspace/i }));

    await waitFor(() => {
      expect(screen.getByText('Impact: UNKNOWN')).toBeInTheDocument();
    });

    expect(screen.getByText('INCOMPLETE')).toBeInTheDocument();
    expect(
      screen.getByText(/Connection-scoped finding — no single target resource is attached\./i),
    ).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: /View in Topology/i })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /View Resource/i })).not.toBeInTheDocument();
  });

  it('shows independent loading and error/retry states for failed sections without blocking successful ones', async () => {
    vi.spyOn(remediationService, 'getPlan').mockRejectedValueOnce({
      message: 'Failed to assemble remediation plan',
      status: 500,
    });

    renderDrawer();

    await waitFor(() => {
      expect(screen.getByRole('tab', { name: /Remediation Workspace/i })).toBeInTheDocument();
    });

    fireEvent.click(screen.getByRole('tab', { name: /Remediation Workspace/i }));

    await waitFor(() => {
      expect(screen.getByText('Failed to assemble remediation plan')).toBeInTheDocument();
    });

    // Recommendation and Impact still render cleanly
    expect(screen.getByText('Priority: HIGH')).toBeInTheDocument();
    expect(screen.getByText('Impact: MODERATE')).toBeInTheDocument();

    // Retry loads the plan cleanly
    vi.spyOn(remediationService, 'getPlan').mockResolvedValueOnce(samplePlan);
    fireEvent.click(screen.getByRole('button', { name: /Retry Plan/i }));

    await waitFor(() => {
      expect(
        screen.getByText('Audit active inbound connections and VPC flow logs'),
      ).toBeInTheDocument();
    });
  });

  it('navigates to Resource Inspector and Topology from Target Finding Context', async () => {
    const onViewResource = vi.fn();
    const onClose = vi.fn();

    renderDrawer({ onViewResource, onClose });

    await waitFor(() => {
      expect(screen.getByRole('tab', { name: /Remediation Workspace/i })).toBeInTheDocument();
    });
    fireEvent.click(screen.getByRole('tab', { name: /Remediation Workspace/i }));

    await waitFor(() => {
      expect(screen.getByRole('button', { name: /^View Resource$/i })).toBeInTheDocument();
    });

    fireEvent.click(screen.getByRole('button', { name: /^View Resource$/i }));
    expect(onViewResource).toHaveBeenCalledWith('res-ec2-1', 'conn-1');

    const topoLink = screen.getByRole('link', { name: /View in Topology/i });
    expect(topoLink).toHaveAttribute(
      'href',
      '/app/topology?resourceId=res-ec2-1&cloudConnectionId=conn-1',
    );
  });

  it('resets tab to Overview & Evidence and isolates queries when organizationId or findingId changes', async () => {
    const org2Finding: CloudFindingResponse = {
      ...resourceFinding,
      id: 'finding-org2',
      organizationId: 'org-2',
      title: 'Org 2 Finding',
    };
    const detailsSpy = vi
      .spyOn(findingsService, 'getFindingDetails')
      .mockResolvedValueOnce(resourceFinding)
      .mockResolvedValueOnce(org2Finding);

    function OrgSwitchHarness() {
      const [orgId, setOrgId] = React.useState('org-1');
      const [fId, setFId] = React.useState('finding-1');
      return (
        <>
          <button
            type="button"
            onClick={() => {
              setOrgId('org-2');
              setFId('finding-org2');
            }}
          >
            Switch Org
          </button>
          <InsightFindingDrawer
            open={true}
            organizationId={orgId}
            organizationName={orgId === 'org-1' ? 'Acme Cloud' : 'Beta Cloud'}
            findingId={fId}
            connectionsById={sampleConnectionsMap}
            canManageFindings={orgId === 'org-1'}
            isMemberOnly={orgId !== 'org-1'}
            onClose={vi.fn()}
            onViewResource={vi.fn()}
          />
        </>
      );
    }

    renderWithProviders(<OrgSwitchHarness />, { initialEntries: ['/app/insights'] });

    await waitFor(() => {
      expect(screen.getByRole('tab', { name: /Remediation Workspace/i })).toBeInTheDocument();
    });
    fireEvent.click(screen.getByRole('tab', { name: /Remediation Workspace/i }));

    await waitFor(() => {
      expect(remediationService.getRecommendation).toHaveBeenCalledWith('org-1', 'finding-1');
    });

    fireEvent.click(screen.getByRole('button', { name: 'Switch Org' }));

    await waitFor(() => {
      expect(detailsSpy).toHaveBeenCalledWith('org-2', 'finding-org2');
      const overviewTab = screen.getByRole('tab', { name: /Overview & Evidence/i });
      expect(overviewTab).toHaveAttribute('aria-selected', 'true');
    });

    // Should not show org-1 remediation content under org-2
    expect(
      screen.queryByText(/Restricting ingress CIDRs immediately blocks active public SSH\/HTTP sessions/i),
    ).not.toBeInTheDocument();

    // Drawer dialog remains accessible
    const drawer = screen.getByRole('dialog');
    expect(within(drawer).getByText('Org 2 Finding')).toBeInTheDocument();
  });
});
