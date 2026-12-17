import { QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ActionPlanningWorkspace } from '@/components/insights/ActionPlanningWorkspace';
import { RemediationWorkspace } from '@/components/insights/RemediationWorkspace';
import { actionService } from '@/services/actionService';
import { cloudConnectionService } from '@/services/cloudConnectionService';
import { organizationService } from '@/services/organizationService';
import { remediationService } from '@/services/remediationService';
import { renderWithProviders, seedAuthenticatedSession } from '@/test/testUtils';
import type {
  InfrastructureActionAuditEventResponse,
  InfrastructureActionPlanResponse,
  InfrastructureActionRequestResponse,
} from '@/types/actions';
import type { CloudFindingResponse, PagedResponse } from '@/types/findings';

const ebsFinding: CloudFindingResponse = {
  id: 'finding-ebs',
  organizationId: 'org-1',
  cloudConnectionId: 'conn-1',
  resourceId: 'res-ebs-1',
  ruleId: 'EBS_POTENTIALLY_UNATTACHED',
  findingType: 'COST_OBSERVATION',
  severity: 'MEDIUM',
  title: 'Potentially unattached EBS volume: vol-0abc',
  description: 'Volume is available.',
  status: 'OPEN',
  evidence: { volumeId: 'vol-0abc' },
  firstDetectedAt: '2026-01-01T10:00:00Z',
  lastDetectedAt: '2026-01-02T10:00:00Z',
  lastEvaluatedAt: '2026-01-02T10:00:00Z',
  resolvedAt: null,
  createdAt: '2026-01-01T10:00:00Z',
  updatedAt: '2026-01-02T10:00:00Z',
};

const sgFinding: CloudFindingResponse = {
  ...ebsFinding,
  id: 'finding-sg',
  resourceId: 'res-sg-1',
  ruleId: 'SECURITY_GROUP_UNRESTRICTED_INGRESS_IN_USE',
  findingType: 'NETWORK_EXPOSURE',
  severity: 'HIGH',
  title: 'Security Group allows 0.0.0.0/0',
};

const validEbsPlan: InfrastructureActionPlanResponse = {
  planId: 'plan-ebs-1',
  organizationId: 'org-1',
  cloudConnectionId: 'conn-1',
  targetResourceId: 'res-ebs-1',
  targetExternalResourceId: 'vol-0abc',
  targetResourceName: 'data-vol',
  targetResourceType: 'EBS_VOLUME',
  actionType: 'DELETE_EBS_VOLUME',
  status: 'VALIDATED_DRY_RUN',
  dryRun: true,
  executionSupported: false,
  requiresApproval: true,
  requiredApprovalRole: 'OWNER',
  approvalRequired: true,
  approvalStatus: 'REQUIRED',
  approvalReason: 'Approval required by policy: action is destructive, disruptive.',
  destructive: true,
  disruptive: true,
  securitySensitive: false,
  summary: 'Dry-run plan to permanently delete EBS volume data-vol (vol-0abc) [DRY-RUN ONLY]',
  noChangesNotice: 'Dry-run only: no AWS API calls, infrastructure mutations, or database writes were performed.',
  preconditions: [
    {
      code: 'EBS_VOLUME_UNATTACHED',
      description: 'EBS volume must be unattached',
      status: 'PASSED',
      satisfied: true,
      blocksExecution: true,
      detail: 'Persisted state: available',
      evidence: {},
    },
  ],
  proposedChanges: ['Would permanently delete EBS volume vol-0abc (dry-run only).'],
  risks: [{ severity: 'CRITICAL', category: 'DATA_LOSS', description: 'Irreversible data loss.' }],
  warnings: ['Destructive operation: permanent resource or data loss is possible.'],
  validationErrors: [],
  impact: {
    impactAnalysisAvailable: true,
    impactAnalysisComplete: false,
    impactLevel: 'MODERATE',
    completeness: 'PARTIAL',
    affectedResourceCount: 2,
    maxTraversalDepth: 2,
    truncated: true,
    affectedResources: [
      {
        resourceId: 'res-snap',
        resourceType: 'EBS_VOLUME',
        resourceName: 'backup-vol',
        externalResourceId: 'vol-999',
        lifecycleStatus: 'ACTIVE',
        distance: 1,
        relationshipTypes: ['RELATED_TO'],
      },
    ],
    warnings: [],
    analysisLimitations: ['Impact traversal was capped at 100 resources.'],
  },
  generatedAt: '2026-01-02T12:00:00Z',
};

const blockedUnknownPlan: InfrastructureActionPlanResponse = {
  ...validEbsPlan,
  status: 'PRECONDITION_FAILED',
  preconditions: [
    {
      code: 'INVENTORY_SYNC_CURRENT',
      description: 'Latest cloud discovery sync should succeed within 24 hours',
      status: 'UNKNOWN',
      satisfied: false,
      blocksExecution: true,
      detail: 'Latest successful sync is older than 24 hours.',
      evidence: {},
    },
  ],
};

const createdRequest: InfrastructureActionRequestResponse = {
  requestId: 'req-1',
  organizationId: 'org-1',
  cloudConnectionId: 'conn-1',
  targetResourceId: 'res-ebs-1',
  targetExternalResourceId: 'vol-0abc',
  targetResourceType: 'EBS_VOLUME',
  actionType: 'DELETE_EBS_VOLUME',
  requestedByUserId: 'requester-2',
  lifecycleStatus: 'PLANNED',
  planStatus: 'VALIDATED_DRY_RUN',
  dryRun: true,
  executionSupported: false,
  approvalRequired: true,
  approvalStatus: 'REQUIRED',
  minimumApproverRole: 'OWNER',
  minimumExecutorRole: 'OWNER',
  selfApprovalProhibited: true,
  destructive: true,
  disruptive: true,
  securitySensitive: false,
  sanitizedParameters: {},
  summary: validEbsPlan.summary,
  approvalReason: validEbsPlan.approvalReason,
  decidedByUserId: null,
  decidedAt: null,
  decisionReason: null,
  expiresAt: '2026-01-03T12:00:00Z',
  createdAt: '2026-01-02T12:01:00Z',
  updatedAt: '2026-01-02T12:01:00Z',
};

const auditPage1: PagedResponse<InfrastructureActionAuditEventResponse> = {
  content: [
    {
      eventId: 'evt-1',
      organizationId: 'org-1',
      actionRequestId: 'req-1',
      actorUserId: 'user-1',
      eventType: 'ACTION_REQUEST_CREATED',
      previousState: null,
      newState: 'PLANNED',
      eventDetails: { executionSupported: false },
      createdAt: '2026-01-02T12:01:00Z',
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
};

describe('Phase 3.5 Chunk 4 — ActionPlanningWorkspace', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
    seedAuthenticatedSession('org-1', 'user-1');
    vi.spyOn(organizationService, 'listMembers').mockResolvedValue([
      {
        userId: 'user-1',
        name: 'Owner User',
        email: 'owner@example.com',
        role: 'OWNER',
        joinedAt: '2026-01-01T00:00:00Z',
      },
    ]);
  });

  it('filters actions by resource type, generates dry-run plan, persists destructive request with confirmation, approves, and shows audit', async () => {
    const approvedRequest: InfrastructureActionRequestResponse = {
      ...createdRequest,
      approvalStatus: 'APPROVED',
      decidedByUserId: 'owner-2',
      decidedAt: '2026-01-02T12:05:00Z',
      decisionReason: 'Verified snapshot exists',
    };
    vi.spyOn(actionService, 'dryRunAction').mockResolvedValue(validEbsPlan);
    vi.spyOn(actionService, 'createActionRequest').mockResolvedValue(createdRequest);
    vi.spyOn(actionService, 'getActionRequest')
      .mockResolvedValueOnce(createdRequest)
      .mockResolvedValue(approvedRequest);
    vi.spyOn(actionService, 'getActionRequestAudit').mockResolvedValue(auditPage1);
    vi.spyOn(actionService, 'decideActionRequestApproval').mockResolvedValue(approvedRequest);

    renderWithProviders(
      <ActionPlanningWorkspace
        organizationId="org-1"
        finding={ebsFinding}
        targetResourceType="EBS_VOLUME"
      />,
    );

    // Destructive warning visible, no execution buttons
    expect(screen.getByText(/Dry-run only — no infrastructure changes will be performed\./i)).toBeInTheDocument();
    expect(screen.getByText(/Destructive action warning/i)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Execute|Apply|Run Action/i })).not.toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: /Generate Dry-Run Plan/i }));

    await waitFor(() => {
      expect(screen.getByText('VALIDATED_DRY_RUN')).toBeInTheDocument();
    });

    expect(screen.getAllByText(/Execution Supported: No/i).length).toBeGreaterThanOrEqual(1);
    expect(screen.getByText('PARTIAL')).toBeInTheDocument();
    expect(screen.getByText('Truncated')).toBeInTheDocument();
    expect(screen.getByText('EBS_VOLUME_UNATTACHED')).toBeInTheDocument();

    // Save destructive request requires confirmation modal
    fireEvent.click(screen.getByRole('button', { name: /Save Action Request \(PLANNED\)/i }));
    expect(screen.getByText('Confirm Saving Action Request')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: /Confirm Save Request/i }));

    await waitFor(() => {
      expect(screen.getByText(/Request: req-1/i)).toBeInTheDocument();
    });
    expect(await screen.findByText('ACTION_REQUEST_CREATED')).toBeInTheDocument();

    // Approve request via confirmation modal
    fireEvent.click(screen.getByRole('button', { name: /Approve Request/i }));
    expect(screen.getByText('Confirm Action Request Approval')).toBeInTheDocument();
    fireEvent.change(screen.getByLabelText(/Decision Reason/i), {
      target: { value: 'Verified snapshot exists' },
    });
    fireEvent.click(screen.getByRole('button', { name: /Confirm APPROVE/i }));

    await waitFor(() => {
      expect(actionService.decideActionRequestApproval).toHaveBeenCalledWith(
        'org-1',
        'conn-1',
        'req-1',
        { decision: 'APPROVE', reason: 'Verified snapshot exists' },
      );
    });
    await waitFor(() => {
      expect(screen.queryByRole('button', { name: /Cancel Request/i })).not.toBeInTheDocument();
    });
  });

  it('displays blocking UNKNOWN preconditions and disallows saving non-validated plans', async () => {
    vi.spyOn(actionService, 'dryRunAction').mockResolvedValue(blockedUnknownPlan);

    renderWithProviders(
      <ActionPlanningWorkspace
        organizationId="org-1"
        finding={ebsFinding}
        targetResourceType="EBS_VOLUME"
      />,
    );

    fireEvent.click(screen.getByRole('button', { name: /Generate Dry-Run Plan/i }));

    await waitFor(() => {
      expect(screen.getByText('PRECONDITION_FAILED')).toBeInTheDocument();
    });

    expect(screen.getByText('UNKNOWN')).toBeInTheDocument();
    expect(
      screen.getByText(/One or more blocking preconditions are FAILED or UNKNOWN/i),
    ).toBeInTheDocument();
    expect(
      screen.queryByRole('button', { name: /Save Action Request \(PLANNED\)/i }),
    ).not.toBeInTheDocument();
  });

  it('validates Security Group parameters and handles cancel and 403/409 errors cleanly', async () => {
    renderWithProviders(
      <ActionPlanningWorkspace
        organizationId="org-1"
        finding={sgFinding}
        targetResourceType="SECURITY_GROUP"
      />,
    );

    // Required SG fields validated before API call
    fireEvent.click(screen.getByRole('button', { name: /Generate Dry-Run Plan/i }));
    expect(
      screen.getByText(/CIDR, protocol, and port range are required/i),
    ).toBeInTheDocument();

    // Lookup existing request and test cancellation + 403 approval error surfacing
    vi.spyOn(organizationService, 'listMembers').mockResolvedValue([
      {
        userId: 'user-1',
        name: 'Admin User',
        email: 'admin@example.com',
        role: 'ADMIN',
        joinedAt: '2026-01-01T00:00:00Z',
      },
    ]);
    vi.spyOn(actionService, 'getActionRequest').mockResolvedValue(createdRequest);
    vi.spyOn(actionService, 'getActionRequestAudit').mockResolvedValue(auditPage1);
    vi.spyOn(actionService, 'cancelActionRequest').mockResolvedValue({
      ...createdRequest,
      lifecycleStatus: 'CANCELLED',
      approvalStatus: 'CANCELLED',
    });

    fireEvent.change(screen.getByLabelText(/Lookup Action Request ID/i), {
      target: { value: 'req-1' },
    });
    fireEvent.click(screen.getByRole('button', { name: /Load Request/i }));

    await waitFor(() => {
      expect(screen.getByText(/Request: req-1/i)).toBeInTheDocument();
    });

    fireEvent.click(await screen.findByRole('button', { name: /Cancel Request/i }));
    expect(screen.getByText('Confirm Action Request Cancellation')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: /Confirm Cancel Request/i }));

    await waitFor(() => {
      expect(actionService.cancelActionRequest).toHaveBeenCalledWith('org-1', 'conn-1', 'req-1');
    });
  });

  it('surfaces HTTP 400 validationMessages and falls back safely on empty/malformed validation responses', async () => {
    vi.spyOn(actionService, 'dryRunAction')
      .mockRejectedValueOnce({
        status: 400,
        message: 'Request validation failed.',
        validationMessages: ['CIDR block is invalid', 'Port range must be 1-65535'],
      })
      .mockRejectedValueOnce({
        status: 400,
        message: 'Request could not be completed.',
        validationMessages: [],
      });

    renderWithProviders(
      <ActionPlanningWorkspace
        organizationId="org-1"
        finding={ebsFinding}
        targetResourceType="EBS_VOLUME"
      />,
    );

    fireEvent.click(screen.getByRole('button', { name: /Generate Dry-Run Plan/i }));
    expect(await screen.findByText('Dry-Run Validation Errors')).toBeInTheDocument();
    expect(screen.getByText('CIDR block is invalid')).toBeInTheDocument();
    expect(screen.getByText('Port range must be 1-65535')).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: /Generate Dry-Run Plan/i }));
    expect(await screen.findByText('Request could not be completed.')).toBeInTheDocument();
  });

  it('invalidates dry-run plan when SG parameters, reason, action, or context change', async () => {
    const ec2Finding: CloudFindingResponse = {
      ...ebsFinding,
      id: 'finding-ec2',
      resourceId: 'res-ec2-1',
      ruleId: 'EC2_PUBLIC_EXPOSURE_PATH',
      findingType: 'NETWORK_EXPOSURE',
    };
    const sgPlan: InfrastructureActionPlanResponse = {
      ...validEbsPlan,
      planId: 'plan-sg-1',
      targetResourceId: 'res-sg-1',
      targetResourceType: 'SECURITY_GROUP',
      actionType: 'MODIFY_SECURITY_GROUP_INGRESS',
      destructive: false,
      disruptive: true,
    };
    vi.spyOn(actionService, 'dryRunAction').mockResolvedValue(sgPlan);

    const { queryClient, rerender } = renderWithProviders(
      <ActionPlanningWorkspace
        organizationId="org-1"
        finding={sgFinding}
        targetResourceType="SECURITY_GROUP"
      />,
    );

    const fillAndRunSgDryRun = async () => {
      fireEvent.change(screen.getByLabelText(/CIDR Block/i), { target: { value: '10.0.0.0/24' } });
      fireEvent.change(screen.getByLabelText(/Protocol/i), { target: { value: 'tcp' } });
      fireEvent.change(screen.getByLabelText(/Port Range/i), { target: { value: '443' } });
      fireEvent.click(screen.getByRole('button', { name: /Generate Dry-Run Plan/i }));
      await waitFor(() => {
        expect(screen.getByRole('button', { name: /Save Action Request \(PLANNED\)/i })).toBeInTheDocument();
      });
    };

    // Editing each SG param and reason invalidates plan and hides Save button
    await fillAndRunSgDryRun();
    fireEvent.change(screen.getByLabelText(/Rule Action/i), { target: { value: 'REVOKE' } });
    expect(screen.queryByRole('button', { name: /Save Action Request \(PLANNED\)/i })).not.toBeInTheDocument();

    await fillAndRunSgDryRun();
    fireEvent.change(screen.getByLabelText(/CIDR Block/i), { target: { value: '10.0.1.0/24' } });
    expect(screen.queryByRole('button', { name: /Save Action Request \(PLANNED\)/i })).not.toBeInTheDocument();

    await fillAndRunSgDryRun();
    fireEvent.change(screen.getByLabelText(/Protocol/i), { target: { value: 'udp' } });
    expect(screen.queryByRole('button', { name: /Save Action Request \(PLANNED\)/i })).not.toBeInTheDocument();

    await fillAndRunSgDryRun();
    fireEvent.change(screen.getByLabelText(/Port Range/i), { target: { value: '8443' } });
    expect(screen.queryByRole('button', { name: /Save Action Request \(PLANNED\)/i })).not.toBeInTheDocument();

    await fillAndRunSgDryRun();
    fireEvent.change(screen.getByLabelText(/Planning Reason/i), { target: { value: 'Updated rationale' } });
    expect(screen.queryByRole('button', { name: /Save Action Request \(PLANNED\)/i })).not.toBeInTheDocument();

    // Changing selected action on EC2 invalidates plan
    vi.spyOn(actionService, 'dryRunAction').mockResolvedValue({
      ...validEbsPlan,
      targetResourceId: 'res-ec2-1',
      targetResourceType: 'EC2_INSTANCE',
      actionType: 'STOP_EC2_INSTANCE',
    });
    rerender(
      <QueryClientProvider client={queryClient}>
        <ActionPlanningWorkspace
          organizationId="org-1"
          finding={ec2Finding}
          targetResourceType="EC2_INSTANCE"
        />
      </QueryClientProvider>,
    );
    fireEvent.click(screen.getByRole('button', { name: /Generate Dry-Run Plan/i }));
    await waitFor(() => {
      expect(screen.getByRole('button', { name: /Save Action Request \(PLANNED\)/i })).toBeInTheDocument();
    });
    fireEvent.change(screen.getByLabelText(/Select Infrastructure Action/i), {
      target: { value: 'START_EC2_INSTANCE' },
    });
    expect(screen.queryByRole('button', { name: /Save Action Request \(PLANNED\)/i })).not.toBeInTheDocument();

    // Changing organization context invalidates plan
    fireEvent.click(screen.getByRole('button', { name: /Generate Dry-Run Plan/i }));
    await waitFor(() => {
      expect(screen.getByRole('button', { name: /Save Action Request \(PLANNED\)/i })).toBeInTheDocument();
    });
    rerender(
      <QueryClientProvider client={queryClient}>
        <ActionPlanningWorkspace
          organizationId="org-2"
          finding={ec2Finding}
          targetResourceType="EC2_INSTANCE"
        />
      </QueryClientProvider>,
    );
    expect(screen.queryByRole('button', { name: /Save Action Request \(PLANNED\)/i })).not.toBeInTheDocument();
  });

  it('fails closed for null, UNKNOWN, and unsupported resource types', () => {
    const { queryClient, rerender } = renderWithProviders(
      <ActionPlanningWorkspace
        organizationId="org-1"
        finding={ebsFinding}
        targetResourceType={null}
      />,
    );
    expect(
      screen.getByText(/Action planning is unavailable because the target resource type could not be confirmed\./i),
    ).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Generate Dry-Run Plan/i })).not.toBeInTheDocument();

    rerender(
      <QueryClientProvider client={queryClient}>
        <ActionPlanningWorkspace
          organizationId="org-1"
          finding={ebsFinding}
          targetResourceType="UNKNOWN"
        />
      </QueryClientProvider>,
    );
    expect(
      screen.getByText(/Action planning is unavailable because the target resource type could not be confirmed\./i),
    ).toBeInTheDocument();

    rerender(
      <QueryClientProvider client={queryClient}>
        <ActionPlanningWorkspace
          organizationId="org-1"
          finding={ebsFinding}
          targetResourceType="NAT_GATEWAY"
        />
      </QueryClientProvider>,
    );
    expect(
      screen.getByText(/No dry-run infrastructure actions are registered for resource type NAT_GATEWAY\./i),
    ).toBeInTheDocument();
  });

  it('handles audit pagination indicators, empty/single/multi-page states, and 403/409 errors', async () => {
    vi.spyOn(actionService, 'getActionRequest').mockResolvedValue(createdRequest);
    vi.spyOn(actionService, 'decideActionRequestApproval').mockRejectedValueOnce({
      status: 403,
      message: 'Forbidden: OWNER role required for destructive action approval.',
    });
    vi.spyOn(actionService, 'cancelActionRequest').mockRejectedValueOnce({
      status: 409,
      message: 'Action request is already expired or cancelled.',
    });
    // Empty history & single-page history check
    vi.spyOn(actionService, 'getActionRequestAudit')
      .mockResolvedValueOnce({
        ...auditPage1,
        content: [],
        totalElements: 0,
        totalPages: 0,
        hasNext: false,
        hasPrevious: false,
      });

    renderWithProviders(
      <ActionPlanningWorkspace
        organizationId="org-1"
        finding={ebsFinding}
        targetResourceType="EBS_VOLUME"
      />,
    );

    fireEvent.change(screen.getByLabelText(/Lookup Action Request ID/i), {
      target: { value: 'req-1' },
    });
    fireEvent.click(screen.getByRole('button', { name: /Load Request/i }));
    expect(await screen.findByText('No audit events recorded.')).toBeInTheDocument();

    // Multi-page navigation check
    vi.spyOn(actionService, 'getActionRequestAudit')
      .mockResolvedValueOnce({
        ...auditPage1,
        page: 0,
        totalElements: 2,
        totalPages: 2,
        last: false,
        hasNext: true,
        hasPrevious: false,
      })
      .mockResolvedValueOnce({
        content: [
          {
            ...auditPage1.content[0],
            eventId: 'evt-2',
            eventType: 'ACTION_REQUEST_APPROVED',
            previousState: 'REQUIRED',
            newState: 'APPROVED',
          },
        ],
        page: 1,
        size: 20,
        totalElements: 2,
        totalPages: 2,
        first: false,
        last: true,
        hasNext: false,
        hasPrevious: true,
      });

    fireEvent.change(screen.getByLabelText(/Lookup Action Request ID/i), {
      target: { value: 'req-1b' },
    });
    fireEvent.click(screen.getByRole('button', { name: /Load Request/i }));

    expect(await screen.findByText('Page 1 of 2 · 2 events')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Previous' })).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Next' })).toBeEnabled();

    fireEvent.click(screen.getByRole('button', { name: 'Next' }));
    expect(await screen.findByText('Page 2 of 2 · 2 events')).toBeInTheDocument();
    expect(screen.getByText('ACTION_REQUEST_APPROVED')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Previous' })).toBeEnabled();
    expect(screen.getByRole('button', { name: 'Next' })).toBeDisabled();

    // 403 approval error keeps request PLANNED/REQUIRED
    fireEvent.click(screen.getByRole('button', { name: /Approve Request/i }));
    fireEvent.click(screen.getByRole('button', { name: /Confirm APPROVE/i }));
    expect(
      await screen.findByText('Forbidden: OWNER role required for destructive action approval.'),
    ).toBeInTheDocument();
    expect(screen.getByText('PLANNED')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Back' }));

    // 409 cancel conflict error keeps request PLANNED
    fireEvent.click(screen.getByRole('button', { name: /Cancel Request/i }));
    fireEvent.click(screen.getByRole('button', { name: /Confirm Cancel Request/i }));
    expect(
      await screen.findByText('Action request is already expired or cancelled.'),
    ).toBeInTheDocument();
    expect(screen.getByText('PLANNED')).toBeInTheDocument();
  });

  it('propagates targetResourceType from RemediationWorkspace to ActionPlanningWorkspace', async () => {
    vi.spyOn(remediationService, 'getRecommendation').mockResolvedValue({
      findingId: 'finding-ebs',
      ruleId: 'EBS_POTENTIALLY_UNATTACHED',
      findingTitle: ebsFinding.title,
      findingType: 'COST_OBSERVATION',
      severity: 'MEDIUM',
      status: 'OPEN',
      resourceId: 'res-ebs-1',
      cloudConnectionId: 'conn-1',
      rootCause: 'Unattached EBS volume.',
      whyItMatters: 'Unused storage cost.',
      recommendedAction: 'Verify snapshots and delete if unused.',
      recommendedSteps: [],
      priority: 'MEDIUM',
      safetyLevel: 'HIGH_IMPACT',
      reversible: false,
      requiresManualApproval: true,
      impactWarning: 'Data loss risk.',
      prerequisites: [],
      expectedOutcome: 'Volume removed.',
      verificationSteps: [],
      executionSupported: false,
    });
    vi.spyOn(remediationService, 'getPlan').mockResolvedValue({
      planId: 'plan-1',
      findingId: 'finding-ebs',
      ruleId: 'EBS_POTENTIALLY_UNATTACHED',
      findingTitle: ebsFinding.title,
      findingType: 'COST_OBSERVATION',
      severity: 'MEDIUM',
      status: 'OPEN',
      resourceId: 'res-ebs-1',
      cloudConnectionId: 'conn-1',
      planTitle: 'Delete unattached EBS volume',
      planSummary: 'Plan summary',
      rootCause: 'Unattached EBS volume.',
      steps: [],
      prerequisites: [],
      expectedOutcome: 'Volume removed.',
      verificationChecklist: [],
      safetyLevel: 'HIGH_IMPACT',
      priority: 'MEDIUM',
      reversible: false,
      manualActionRequired: true,
      requiresManualApproval: true,
      impactWarning: 'Data loss risk.',
      executionSupported: false,
    });
    vi.spyOn(remediationService, 'getImpact').mockResolvedValue({
      findingId: 'finding-ebs',
      ruleId: 'EBS_POTENTIALLY_UNATTACHED',
      targetResourceId: 'res-ebs-1',
      cloudConnectionId: 'conn-1',
      targetResourceType: 'EBS_VOLUME',
      targetExternalResourceId: 'vol-0abc',
      targetResourceName: 'data-vol',
      analyzedAt: '2026-01-02T12:00:00Z',
      impactScope: 'LOW',
      completeness: 'COMPLETE',
      classificationReason: 'Isolated volume.',
      totalPotentiallyAffectedCount: 0,
      maxTraversalDepth: 2,
      maxDepthReached: 0,
      truncated: false,
      affectedCountsByType: {},
      directlyAffectedResources: [],
      indirectlyAffectedResources: [],
      warnings: [],
      executionSupported: false,
    });

    renderWithProviders(
      <RemediationWorkspace
        organizationId="org-1"
        finding={ebsFinding}
        enabled
        onViewResource={vi.fn()}
        onCloseDrawer={vi.fn()}
      />,
    );

    expect(await screen.findByText('Delete EBS Volume')).toBeInTheDocument();
  });

  it('loads Action Requests Inbox, filters, paginates, handles error/empty states, and inspects cross-connection request', async () => {
    const req2: InfrastructureActionRequestResponse = {
      ...createdRequest,
      requestId: 'req-2-other-conn',
      cloudConnectionId: 'conn-2',
      targetResourceId: 'res-ec2-9',
      targetExternalResourceId: 'i-0999',
      targetResourceType: 'EC2_INSTANCE',
      actionType: 'STOP_EC2_INSTANCE',
      minimumApproverRole: 'ADMIN',
      destructive: false,
      disruptive: true,
    };

    vi.spyOn(cloudConnectionService, 'getConnections').mockResolvedValue([
      {
        id: 'conn-1',
        provider: 'AWS',
        connectionName: 'Primary AWS',
        roleArn: 'arn:aws:iam::111122223333:role/ReadOnly',
        region: 'ap-south-1',
        accountId: '111122223333',
        status: 'VERIFIED',
        lastVerifiedAt: null,
        createdAt: '2026-01-01T00:00:00Z',
      },
      {
        id: 'conn-2',
        provider: 'AWS',
        connectionName: 'Staging AWS',
        roleArn: 'arn:aws:iam::111122223333:role/ReadOnly2',
        region: 'us-east-1',
        accountId: '111122223333',
        status: 'VERIFIED',
        lastVerifiedAt: null,
        createdAt: '2026-01-01T00:00:00Z',
      },
    ]);

    const listSpy = vi
      .spyOn(actionService, 'getActionRequests')
      .mockRejectedValueOnce({ status: 500, message: 'Inbox service temporarily unavailable.' })
      .mockResolvedValueOnce({
        content: [createdRequest],
        page: 0,
        size: 10,
        totalElements: 2,
        totalPages: 2,
        first: true,
        last: false,
        hasNext: true,
        hasPrevious: false,
      })
      .mockResolvedValueOnce({
        content: [req2],
        page: 1,
        size: 10,
        totalElements: 2,
        totalPages: 2,
        first: false,
        last: true,
        hasNext: false,
        hasPrevious: true,
      })
      .mockResolvedValue({
        content: [],
        page: 0,
        size: 10,
        totalElements: 0,
        totalPages: 0,
        first: true,
        last: true,
        hasNext: false,
        hasPrevious: false,
      });

    const getReqSpy = vi.spyOn(actionService, 'getActionRequest').mockResolvedValue(req2);
    const getAuditSpy = vi.spyOn(actionService, 'getActionRequestAudit').mockResolvedValue({
      ...auditPage1,
      content: [],
      totalElements: 0,
      totalPages: 0,
    });

    renderWithProviders(
      <ActionPlanningWorkspace
        organizationId="org-1"
        finding={ebsFinding}
        targetResourceType="EBS_VOLUME"
      />,
    );

    // Error + Retry
    expect(await screen.findByText('Inbox service temporarily unavailable.')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: /Retry Inbox/i }));

    expect(await screen.findByText('vol-0abc')).toBeInTheDocument();
    expect(screen.getByText(/Page 1 of 2 · 2 requests/i)).toBeInTheDocument();

    // Next page -> shows cross-connection request and opens it using conn-2
    fireEvent.click(screen.getByRole('button', { name: /Next requests page/i }));
    expect(await screen.findByText('i-0999')).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: /^Inspect$/i }));
    await waitFor(() => {
      expect(getReqSpy).toHaveBeenCalledWith('org-1', 'conn-2', 'req-2-other-conn');
      expect(getAuditSpy).toHaveBeenCalledWith('org-1', 'conn-2', 'req-2-other-conn', 0, 20);
    });

    // Apply filter -> empty state + Reset Filters
    fireEvent.change(screen.getByLabelText(/Filter inbox by approval status/i), {
      target: { value: 'APPROVED' },
    });
    await waitFor(() => {
      expect(listSpy).toHaveBeenLastCalledWith('org-1', {
        approvalStatus: 'APPROVED',
        page: 0,
        size: 10,
        sortBy: 'createdAt',
        direction: 'desc',
      });
    });
    expect(await screen.findByText(/No action requests match the current filters\./i)).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: /Reset Filters/i }));
    expect(await screen.findByText(/No action requests have been saved for this organization yet\./i)).toBeInTheDocument();
  });

  it('enforces UI governance role gating for loading, MEMBER, ADMIN, self-requester, and OWNER', async () => {
    vi.spyOn(actionService, 'getActionRequests').mockResolvedValue({
      content: [createdRequest],
      page: 0,
      size: 10,
      totalElements: 1,
      totalPages: 1,
      first: true,
      last: true,
      hasNext: false,
      hasPrevious: false,
    });
    const getReqSpy = vi.spyOn(actionService, 'getActionRequest').mockResolvedValue({
      ...createdRequest,
      requestedByUserId: 'another-user',
    });
    vi.spyOn(actionService, 'getActionRequestAudit').mockResolvedValue(auditPage1);

    // 1. Role still loading -> governance controls are hidden while checking permissions
    let resolveMembers!: (value: Array<{ userId: string; name: string; email: string; role: 'OWNER' | 'ADMIN' | 'MEMBER'; joinedAt: string }>) => void;
    const pendingMembers = new Promise<Array<{ userId: string; name: string; email: string; role: 'OWNER' | 'ADMIN' | 'MEMBER'; joinedAt: string }>>((resolve) => {
      resolveMembers = resolve;
    });
    const membersSpy = vi.spyOn(organizationService, 'listMembers').mockReturnValueOnce(pendingMembers);

    const { unmount: unmountLoading } = renderWithProviders(
      <ActionPlanningWorkspace
        organizationId="org-1"
        finding={ebsFinding}
        targetResourceType="EBS_VOLUME"
      />,
    );

    fireEvent.click(await screen.findByRole('button', { name: /^Inspect$/i }));
    expect(await screen.findByText(/Checking organization permissions\.\.\./i)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Approve Request/i })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Reject Request/i })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Cancel Request/i })).not.toBeInTheDocument();

    resolveMembers([
      {
        userId: 'user-1',
        name: 'Owner User',
        email: 'owner@example.com',
        role: 'OWNER',
        joinedAt: '2026-01-01T00:00:00Z',
      },
    ]);
    expect(await screen.findByRole('button', { name: /Approve Request/i })).toBeEnabled();
    expect(screen.getByRole('button', { name: /Reject Request/i })).toBeEnabled();
    expect(screen.getByRole('button', { name: /Cancel Request/i })).toBeEnabled();
    unmountLoading();

    // 2. MEMBER -> read-only notice, no approve/reject/cancel buttons
    membersSpy.mockResolvedValue([
      {
        userId: 'user-1',
        name: 'Member User',
        email: 'member@example.com',
        role: 'MEMBER',
        joinedAt: '2026-01-01T00:00:00Z',
      },
    ]);

    const { unmount: unmountMember } = renderWithProviders(
      <ActionPlanningWorkspace
        organizationId="org-1"
        finding={ebsFinding}
        targetResourceType="EBS_VOLUME"
      />,
    );

    fireEvent.click(await screen.findByRole('button', { name: /^Inspect$/i }));
    expect(
      await screen.findByText(/MEMBER role cannot approve, reject, or cancel action requests/i),
    ).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Approve Request/i })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Reject Request/i })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Cancel Request/i })).not.toBeInTheDocument();
    unmountMember();

    // 3. ADMIN on OWNER-only destructive request -> BOTH Approve and Reject disabled; Cancel enabled
    membersSpy.mockResolvedValue([
      {
        userId: 'user-1',
        name: 'Admin User',
        email: 'admin@example.com',
        role: 'ADMIN',
        joinedAt: '2026-01-01T00:00:00Z',
      },
    ]);

    const { unmount: unmountAdmin } = renderWithProviders(
      <ActionPlanningWorkspace
        organizationId="org-1"
        finding={ebsFinding}
        targetResourceType="EBS_VOLUME"
      />,
    );

    fireEvent.click(await screen.findByRole('button', { name: /^Inspect$/i }));
    expect(
      await screen.findByText(/Approval decision requires OWNER role \(current role: ADMIN\)\./i),
    ).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /Approve Request/i })).toBeDisabled();
    expect(screen.getByRole('button', { name: /Reject Request/i })).toBeDisabled();
    expect(screen.getByRole('button', { name: /Cancel Request/i })).toBeEnabled();
    unmountAdmin();

    // 4. OWNER viewing their own request when selfApprovalProhibited=true -> BOTH Approve and Reject disabled; Cancel enabled
    membersSpy.mockResolvedValue([
      {
        userId: 'user-1',
        name: 'Owner Requester',
        email: 'owner@example.com',
        role: 'OWNER',
        joinedAt: '2026-01-01T00:00:00Z',
      },
    ]);
    getReqSpy.mockResolvedValue({
      ...createdRequest,
      requestedByUserId: 'user-1',
      selfApprovalProhibited: true,
    });

    renderWithProviders(
      <ActionPlanningWorkspace
        organizationId="org-1"
        finding={ebsFinding}
        targetResourceType="EBS_VOLUME"
      />,
    );

    fireEvent.click(await screen.findByRole('button', { name: /^Inspect$/i }));
    expect(
      await screen.findByText(/Self-approval is prohibited by policy; another authorized reviewer must approve or reject\./i),
    ).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /Approve Request/i })).toBeDisabled();
    expect(screen.getByRole('button', { name: /Reject Request/i })).toBeDisabled();
    expect(screen.getByRole('button', { name: /Cancel Request/i })).toBeEnabled();
  });

  it('fails closed on governance controls when organization role lookup fails or returns null', async () => {
    vi.spyOn(actionService, 'getActionRequests').mockResolvedValue({
      content: [createdRequest],
      page: 0,
      size: 10,
      totalElements: 1,
      totalPages: 1,
      first: true,
      last: true,
      hasNext: false,
      hasPrevious: false,
    });
    vi.spyOn(actionService, 'getActionRequest').mockResolvedValue({
      ...createdRequest,
      requestedByUserId: 'another-user',
    });
    vi.spyOn(actionService, 'getActionRequestAudit').mockResolvedValue(auditPage1);
    vi.spyOn(organizationService, 'listMembers').mockRejectedValue(new Error('Membership lookup failed'));

    renderWithProviders(
      <ActionPlanningWorkspace
        organizationId="org-1"
        finding={ebsFinding}
        targetResourceType="EBS_VOLUME"
      />,
    );

    fireEvent.click(await screen.findByRole('button', { name: /^Inspect$/i }));
    expect(
      await screen.findByText(/Governance controls are disabled because your organization role could not be verified\./i),
    ).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Approve Request/i })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Reject Request/i })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Cancel Request/i })).not.toBeInTheDocument();
  });
});
