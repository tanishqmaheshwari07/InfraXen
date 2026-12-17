import { useEffect, useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import {
  AlertCircle,
  AlertTriangle,
  CheckCircle2,
  ClipboardCheck,
  Clock,
  FileSearch,
  History,
  Inbox,
  Info,
  Play,
  RefreshCw,
  ShieldAlert,
  XCircle,
} from 'lucide-react';
import { Badge, Button, Modal, Skeleton, type BadgeVariant } from '@/components/ui';
import { ExecutionHistorySection } from '@/components/insights/ExecutionHistorySection';
import {
  useActionRequest,
  useActionRequestAudit,
  useActionRequests,
  useCancelActionRequest,
  useCreateActionRequest,
  useDecideActionRequestApproval,
  useDryRunAction,
} from '@/hooks/useActions';
import { useOrganizationRole } from '@/hooks/useOrganizationRole';
import type { NormalizedApiError } from '@/lib/apiClient';
import { cloudConnectionService } from '@/services/cloudConnectionService';
import { useAuthStore } from '@/stores/authStore';
import type { CloudFindingResponse } from '@/types/findings';
import type {
  ActionPreconditionStatus,
  ActionRequestsQueryParams,
  InfrastructureActionApprovalStatus,
  InfrastructureActionDryRunRequest,
  InfrastructureActionLifecycleStatus,
  InfrastructureActionPlanResponse,
  InfrastructureActionStatus,
  InfrastructureActionType,
} from '@/types/actions';
import type { AnalysisCompleteness, ImpactLevel } from '@/types/remediation';

interface ActionPlanningWorkspaceProps {
  organizationId: string | null;
  finding: CloudFindingResponse;
  targetResourceType?: string | null;
}

interface ActionMetadata {
  type: InfrastructureActionType;
  label: string;
  targetType: string;
  description: string;
  destructive: boolean;
  disruptive: boolean;
  securitySensitive: boolean;
  approvalNote: string;
}

const ACTION_CATALOG: Record<InfrastructureActionType, ActionMetadata> = {
  STOP_EC2_INSTANCE: {
    type: 'STOP_EC2_INSTANCE',
    label: 'Stop EC2 Instance',
    targetType: 'EC2_INSTANCE',
    description: 'Plan stopping a running EC2 instance (disruptive to active workloads).',
    destructive: false,
    disruptive: true,
    securitySensitive: false,
    approvalNote: 'Requires ADMIN or OWNER approval',
  },
  START_EC2_INSTANCE: {
    type: 'START_EC2_INSTANCE',
    label: 'Start EC2 Instance',
    targetType: 'EC2_INSTANCE',
    description: 'Plan starting a stopped EC2 instance (security-sensitive network re-exposure).',
    destructive: false,
    disruptive: false,
    securitySensitive: true,
    approvalNote: 'Requires ADMIN or OWNER approval',
  },
  DELETE_EBS_VOLUME: {
    type: 'DELETE_EBS_VOLUME',
    label: 'Delete EBS Volume',
    targetType: 'EBS_VOLUME',
    description: 'Plan permanently deleting an unattached EBS volume (irreversible data loss).',
    destructive: true,
    disruptive: true,
    securitySensitive: false,
    approvalNote: 'Requires OWNER approval',
  },
  MODIFY_SECURITY_GROUP_INGRESS: {
    type: 'MODIFY_SECURITY_GROUP_INGRESS',
    label: 'Modify Security Group Ingress',
    targetType: 'SECURITY_GROUP',
    description: 'Plan modifying ingress CIDR, protocol, and port rules on a Security Group.',
    destructive: false,
    disruptive: true,
    securitySensitive: true,
    approvalNote: 'Requires ADMIN or OWNER approval',
  },
};

function getCompatibleActions(
  finding: CloudFindingResponse,
  targetResourceType?: string | null,
): ActionMetadata[] {
  if (!finding.resourceId) {
    return [];
  }

  const normalizedType = targetResourceType?.trim().toUpperCase();
  if (normalizedType === 'EC2_INSTANCE') {
    return [ACTION_CATALOG.STOP_EC2_INSTANCE, ACTION_CATALOG.START_EC2_INSTANCE];
  }
  if (normalizedType === 'EBS_VOLUME') {
    return [ACTION_CATALOG.DELETE_EBS_VOLUME];
  }
  if (normalizedType === 'SECURITY_GROUP') {
    return [ACTION_CATALOG.MODIFY_SECURITY_GROUP_INGRESS];
  }

  return [];
}

function extractValidationMessages(err: unknown): string[] {
  if (!err || typeof err !== 'object') {
    return [];
  }
  const apiErr = err as NormalizedApiError & { validationErrors?: unknown };
  if (Array.isArray(apiErr.validationMessages)) {
    const msgs = apiErr.validationMessages.filter(
      (item): item is string => typeof item === 'string' && item.trim().length > 0,
    );
    if (msgs.length > 0) {
      return msgs;
    }
  }
  if (Array.isArray(apiErr.validationErrors)) {
    return apiErr.validationErrors.filter(
      (item): item is string => typeof item === 'string' && item.trim().length > 0,
    );
  }
  if (apiErr.validationErrors && typeof apiErr.validationErrors === 'object') {
    return Object.values(apiErr.validationErrors).filter(
      (item): item is string => typeof item === 'string' && item.trim().length > 0,
    );
  }
  return [];
}

function preconditionVariant(status: ActionPreconditionStatus): BadgeVariant {
  switch (status) {
    case 'PASSED':
      return 'success';
    case 'FAILED':
      return 'danger';
    case 'UNKNOWN':
    default:
      return 'warning';
  }
}

function planStatusVariant(status: InfrastructureActionStatus): BadgeVariant {
  switch (status) {
    case 'VALIDATED_DRY_RUN':
      return 'success';
    case 'PRECONDITION_FAILED':
      return 'warning';
    case 'INVALID_REQUEST':
    default:
      return 'danger';
  }
}

function lifecycleVariant(status: InfrastructureActionLifecycleStatus): BadgeVariant {
  switch (status) {
    case 'PLANNED':
      return 'accent';
    case 'CANCELLED':
    case 'EXPIRED':
    default:
      return 'neutral';
  }
}

function approvalVariant(status: InfrastructureActionApprovalStatus): BadgeVariant {
  switch (status) {
    case 'APPROVED':
      return 'success';
    case 'REJECTED':
      return 'danger';
    case 'REQUIRED':
    case 'PENDING':
      return 'warning';
    default:
      return 'neutral';
  }
}

function impactVariant(level: ImpactLevel): BadgeVariant {
  switch (level) {
    case 'HIGH':
      return 'danger';
    case 'MODERATE':
    case 'UNKNOWN':
      return 'warning';
    case 'LOW':
    default:
      return 'success';
  }
}

function completenessVariant(completeness: AnalysisCompleteness): BadgeVariant {
  switch (completeness) {
    case 'COMPLETE':
      return 'success';
    case 'PARTIAL':
      return 'warning';
    case 'INCOMPLETE':
    default:
      return 'danger';
  }
}

function formatDateTime(value: string | null | undefined): string {
  if (!value) {
    return '—';
  }
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) {
    return value;
  }
  return date.toLocaleString();
}

export function ActionPlanningWorkspace({
  organizationId,
  finding,
  targetResourceType,
}: ActionPlanningWorkspaceProps) {
  const compatibleActions = useMemo(
    () => getCompatibleActions(finding, targetResourceType),
    [finding, targetResourceType],
  );

  const [selectedAction, setSelectedAction] = useState<InfrastructureActionType | ''>('');
  const [reason, setReason] = useState('');
  const [ruleAction, setRuleAction] = useState('RESTRICT');
  const [cidr, setCidr] = useState('');
  const [protocol, setProtocol] = useState('tcp');
  const [portRange, setPortRange] = useState('');
  const [formError, setFormError] = useState<string | null>(null);

  const [dryRunPlan, setDryRunPlan] = useState<InfrastructureActionPlanResponse | null>(null);
  const [dryRunError, setDryRunError] = useState<string | null>(null);
  const [dryRunValidationErrors, setDryRunValidationErrors] = useState<string[]>([]);
  const [persistError, setPersistError] = useState<string | null>(null);
  const [activeRequestId, setActiveRequestId] = useState<string | null>(null);
  const [activeRequestConnectionId, setActiveRequestConnectionId] = useState<string>(
    finding.cloudConnectionId,
  );
  const [lookupInput, setLookupInput] = useState('');
  const [auditPage, setAuditPage] = useState(0);
  const [inboxPage, setInboxPage] = useState(0);
  const [inboxConnectionFilter, setInboxConnectionFilter] = useState('');
  const [inboxApprovalFilter, setInboxApprovalFilter] = useState<
    InfrastructureActionApprovalStatus | ''
  >('');
  const [inboxLifecycleFilter, setInboxLifecycleFilter] = useState<
    InfrastructureActionLifecycleStatus | ''
  >('');
  const [inboxActionTypeFilter, setInboxActionTypeFilter] = useState<
    InfrastructureActionType | ''
  >('');

  const [confirmPersistOpen, setConfirmPersistOpen] = useState(false);
  const [confirmApprovalDecision, setConfirmApprovalDecision] = useState<'APPROVE' | 'REJECT' | null>(
    null,
  );
  const [approvalDecisionReason, setApprovalDecisionReason] = useState('');
  const [approvalError, setApprovalError] = useState<string | null>(null);
  const [confirmCancelOpen, setConfirmCancelOpen] = useState(false);
  const [cancelError, setCancelError] = useState<string | null>(null);

  const invalidateDryRunPlan = () => {
    setDryRunPlan(null);
    setDryRunError(null);
    setDryRunValidationErrors([]);
    setPersistError(null);
    setFormError(null);
    setConfirmPersistOpen(false);
  };

  useEffect(() => {
    setSelectedAction(compatibleActions[0]?.type ?? '');
    setReason('');
    setRuleAction('RESTRICT');
    setCidr('');
    setProtocol('tcp');
    setPortRange('');
    setFormError(null);
    setDryRunPlan(null);
    setDryRunError(null);
    setDryRunValidationErrors([]);
    setPersistError(null);
    setActiveRequestId(null);
    setActiveRequestConnectionId(finding.cloudConnectionId);
    setLookupInput('');
    setAuditPage(0);
    setInboxPage(0);
    setInboxConnectionFilter('');
    setInboxApprovalFilter('');
    setInboxLifecycleFilter('');
    setInboxActionTypeFilter('');
    setConfirmPersistOpen(false);
    setConfirmApprovalDecision(null);
    setApprovalDecisionReason('');
    setApprovalError(null);
    setConfirmCancelOpen(false);
    setCancelError(null);
  }, [
    organizationId,
    finding.id,
    finding.cloudConnectionId,
    finding.resourceId,
    targetResourceType,
    compatibleActions,
  ]);

  const currentUserId = useAuthStore((s) => s.user?.id ?? null);
  const {
    role: orgRole,
    isMemberOnly,
    isLoading: orgRoleLoading,
  } = useOrganizationRole(organizationId);
  const connectionsQuery = useQuery({
    queryKey: ['cloud-connections', organizationId],
    queryFn: () => cloudConnectionService.getConnections(organizationId!),
    enabled: Boolean(organizationId),
    staleTime: 60_000,
  });

  const inboxParams = useMemo<ActionRequestsQueryParams>(
    () => ({
      ...(inboxConnectionFilter ? { cloudConnectionId: inboxConnectionFilter } : {}),
      ...(inboxApprovalFilter ? { approvalStatus: inboxApprovalFilter } : {}),
      ...(inboxLifecycleFilter ? { lifecycleStatus: inboxLifecycleFilter } : {}),
      ...(inboxActionTypeFilter ? { actionType: inboxActionTypeFilter } : {}),
      page: inboxPage,
      size: 10,
      sortBy: 'createdAt',
      direction: 'desc',
    }),
    [
      inboxConnectionFilter,
      inboxApprovalFilter,
      inboxLifecycleFilter,
      inboxActionTypeFilter,
      inboxPage,
    ],
  );

  const requestsQuery = useActionRequests(organizationId, inboxParams, Boolean(organizationId));

  const dryRunMutation = useDryRunAction();
  const createRequestMutation = useCreateActionRequest();
  const approvalMutation = useDecideActionRequestApproval();
  const cancelMutation = useCancelActionRequest();

  const resolvedRequestConnectionId = activeRequestConnectionId || finding.cloudConnectionId;

  const requestQuery = useActionRequest(
    organizationId,
    resolvedRequestConnectionId,
    activeRequestId,
    Boolean(activeRequestId),
  );
  const auditQuery = useActionRequestAudit(
    organizationId,
    resolvedRequestConnectionId,
    activeRequestId,
    auditPage,
    20,
    Boolean(activeRequestId),
  );

  const currentActionMeta = compatibleActions.find((a) => a.type === selectedAction) ?? null;

  const buildRequestPayload = (): InfrastructureActionDryRunRequest | null => {
    if (!selectedAction || !finding.resourceId) {
      setFormError('Select a compatible action for this resource.');
      return null;
    }

    if (selectedAction === 'MODIFY_SECURITY_GROUP_INGRESS') {
      if (!cidr.trim() || !protocol.trim() || !portRange.trim()) {
        setFormError('CIDR, protocol, and port range are required for Security Group ingress planning.');
        return null;
      }
      setFormError(null);
      return {
        actionType: selectedAction,
        targetResourceId: finding.resourceId,
        ...(reason.trim() ? { reason: reason.trim() } : {}),
        parameters: {
          ruleAction: ruleAction.trim(),
          cidr: cidr.trim(),
          protocol: protocol.trim(),
          portRange: portRange.trim(),
        },
      };
    }

    setFormError(null);
    return {
      actionType: selectedAction,
      targetResourceId: finding.resourceId,
      ...(reason.trim() ? { reason: reason.trim() } : {}),
      parameters: {},
    };
  };

  const handleRunDryRun = async () => {
    if (!organizationId) {
      return;
    }
    const payload = buildRequestPayload();
    if (!payload) {
      return;
    }

    setDryRunError(null);
    setDryRunValidationErrors([]);
    setPersistError(null);
    try {
      const result = await dryRunMutation.mutateAsync({
        organizationId,
        cloudConnectionId: finding.cloudConnectionId,
        payload,
      });
      setDryRunPlan(result);
    } catch (err) {
      setDryRunPlan(null);
      const messages = extractValidationMessages(err);
      if (messages.length > 0) {
        setDryRunValidationErrors(messages);
      } else {
        const apiErr = err as unknown as NormalizedApiError;
        setDryRunError(apiErr?.message || 'Unable to generate dry-run plan.');
      }
    }
  };

  const executePersistRequest = async () => {
    if (!organizationId || !dryRunPlan || dryRunPlan.status !== 'VALIDATED_DRY_RUN') {
      return;
    }
    const payload = buildRequestPayload();
    if (!payload) {
      return;
    }

    setPersistError(null);
    setConfirmPersistOpen(false);
    try {
      const created = await createRequestMutation.mutateAsync({
        organizationId,
        cloudConnectionId: finding.cloudConnectionId,
        payload,
      });
      setActiveRequestId(created.requestId);
      setActiveRequestConnectionId(created.cloudConnectionId);
      setLookupInput(created.requestId);
      setAuditPage(0);
      await requestsQuery.refetch();
    } catch (err) {
      const apiErr = err as unknown as NormalizedApiError;
      setPersistError(apiErr?.message ?? 'Unable to persist action request.');
    }
  };

  const handleApprovalConfirm = async () => {
    if (!organizationId || !activeRequestId || !confirmApprovalDecision) {
      return;
    }
    setApprovalError(null);
    try {
      await approvalMutation.mutateAsync({
        organizationId,
        cloudConnectionId: resolvedRequestConnectionId,
        requestId: activeRequestId,
        payload: {
          decision: confirmApprovalDecision,
          ...(approvalDecisionReason.trim() ? { reason: approvalDecisionReason.trim() } : {}),
        },
      });
      setConfirmApprovalDecision(null);
      setApprovalDecisionReason('');
      await Promise.all([requestQuery.refetch(), auditQuery.refetch(), requestsQuery.refetch()]);
    } catch (err) {
      const apiErr = err as unknown as NormalizedApiError;
      setApprovalError(apiErr?.message ?? 'Unable to submit approval decision.');
    }
  };

  const handleCancelConfirm = async () => {
    if (!organizationId || !activeRequestId) {
      return;
    }
    setCancelError(null);
    try {
      await cancelMutation.mutateAsync({
        organizationId,
        cloudConnectionId: resolvedRequestConnectionId,
        requestId: activeRequestId,
      });
      setConfirmCancelOpen(false);
      await Promise.all([requestQuery.refetch(), auditQuery.refetch(), requestsQuery.refetch()]);
    } catch (err) {
      const apiErr = err as unknown as NormalizedApiError;
      setCancelError(apiErr?.message ?? 'Unable to cancel action request.');
    }
  };

  const persistedRequest = requestQuery.data ?? null;
  const canDecideApproval = Boolean(
    persistedRequest &&
      persistedRequest.lifecycleStatus === 'PLANNED' &&
      persistedRequest.approvalRequired &&
      (persistedRequest.approvalStatus === 'REQUIRED' || persistedRequest.approvalStatus === 'PENDING'),
  );
  const canCancel = Boolean(
    persistedRequest &&
      persistedRequest.lifecycleStatus === 'PLANNED' &&
      persistedRequest.approvalStatus !== 'APPROVED' &&
      persistedRequest.approvalStatus !== 'REJECTED',
  );
  const roleUnknown = !orgRoleLoading && orgRole === null;
  const roleBlocksGovernance = orgRole === null || isMemberOnly;
  const roleInsufficientForApproval = Boolean(
    orgRole !== null &&
      persistedRequest?.minimumApproverRole === 'OWNER' &&
      orgRole !== 'OWNER',
  );
  const selfApprovalBlocked = Boolean(
    orgRole !== null &&
      persistedRequest?.selfApprovalProhibited &&
      currentUserId &&
      persistedRequest.requestedByUserId === currentUserId,
  );
  const hasInboxFilters = Boolean(
    inboxConnectionFilter || inboxApprovalFilter || inboxLifecycleFilter || inboxActionTypeFilter,
  );
  const connectionOptions = useMemo(() => {
    const list = connectionsQuery.data ?? [];
    if (list.some((conn) => conn.id === finding.cloudConnectionId)) {
      return list;
    }
    return [
      {
        id: finding.cloudConnectionId,
        connectionName: 'Current finding connection',
      },
      ...list,
    ];
  }, [connectionsQuery.data, finding.cloudConnectionId]);

  if (!finding.resourceId) {
    return null;
  }

  return (
    <div className="rounded-xl bg-canvas border border-border p-4 space-y-4" aria-label="Action-Planning Workspace">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-2">
          <ClipboardCheck className="w-4 h-4 text-accent shrink-0" />
          <h3 className="font-mono text-[11px] uppercase tracking-wider text-ink-secondary">
            Safe Action-Planning Workspace (Dry-Run &amp; Governance)
          </h3>
        </div>
        <Badge variant="accent">Dry-Run Only</Badge>
      </div>

      <div
        role="note"
        className="rounded-lg border border-border bg-surface px-3 py-2 flex items-start gap-2 text-xs text-ink-secondary"
      >
        <Info className="w-4 h-4 text-accent shrink-0 mt-0.5" />
        <span>
          <strong className="text-ink">Dry-run only — no infrastructure changes will be performed.</strong>{' '}
          Planning and approvals are recorded for governance only; AWS execution is disabled.
        </span>
      </div>

      {compatibleActions.length === 0 ? (
        <div className="text-xs text-ink-secondary">
          {!targetResourceType || targetResourceType.trim().toUpperCase() === 'UNKNOWN'
            ? 'Action planning is unavailable because the target resource type could not be confirmed.'
            : `No dry-run infrastructure actions are registered for resource type ${targetResourceType}.`}
        </div>
      ) : (
        <div className="space-y-3">
          {/* Action selector */}
          <div className="space-y-1.5">
            <label htmlFor="action-type-select" className="block font-mono text-[10.5px] uppercase tracking-wider text-ink-secondary">
              Select Infrastructure Action
            </label>
            <select
              id="action-type-select"
              value={selectedAction}
              onChange={(e) => {
                setSelectedAction(e.target.value as InfrastructureActionType);
                invalidateDryRunPlan();
              }}
              className="w-full rounded-lg border border-border bg-surface px-3 py-2 text-xs text-ink focus:outline-none focus:ring-2 focus:ring-accent/30"
            >
              {compatibleActions.map((action) => (
                <option key={action.type} value={action.type}>
                  {action.label} ({action.type})
                </option>
              ))}
            </select>
          </div>

          {currentActionMeta && (
            <div className="rounded-lg border border-border bg-surface p-3 space-y-2 text-xs">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <span className="font-semibold text-ink">{currentActionMeta.label}</span>
                <div className="flex flex-wrap items-center gap-1.5">
                  {currentActionMeta.destructive && <Badge variant="danger">DESTRUCTIVE</Badge>}
                  {currentActionMeta.disruptive && <Badge variant="warning">DISRUPTIVE</Badge>}
                  {currentActionMeta.securitySensitive && (
                    <Badge variant="warning">SECURITY-SENSITIVE</Badge>
                  )}
                  <Badge variant="neutral">{currentActionMeta.approvalNote}</Badge>
                </div>
              </div>
              <p className="text-ink-secondary">{currentActionMeta.description}</p>
              {currentActionMeta.destructive && (
                <div className="rounded-md border border-danger/30 bg-danger/5 px-2.5 py-2 text-danger flex items-start gap-2">
                  <AlertTriangle className="w-4 h-4 shrink-0 mt-0.5" />
                  <span>
                    Destructive action warning: deleting an EBS volume permanently destroys data unless a snapshot exists.
                  </span>
                </div>
              )}
            </div>
          )}

          {/* Action-specific parameters */}
          {selectedAction === 'MODIFY_SECURITY_GROUP_INGRESS' && (
            <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5">
              <div>
                <label htmlFor="sg-rule-action" className="block font-mono text-[10.5px] uppercase tracking-wider text-ink-secondary mb-1">
                  Rule Action
                </label>
                <select
                  id="sg-rule-action"
                  value={ruleAction}
                  onChange={(e) => {
                    setRuleAction(e.target.value);
                    invalidateDryRunPlan();
                  }}
                  className="w-full rounded-lg border border-border bg-surface px-2.5 py-1.5 text-xs text-ink"
                >
                  <option value="RESTRICT">RESTRICT</option>
                  <option value="REVOKE">REVOKE</option>
                  <option value="REMOVE">REMOVE</option>
                  <option value="REPLACE">REPLACE</option>
                  <option value="ALLOW">ALLOW</option>
                  <option value="ADD">ADD</option>
                </select>
              </div>
              <div>
                <label htmlFor="sg-cidr" className="block font-mono text-[10.5px] uppercase tracking-wider text-ink-secondary mb-1">
                  CIDR Block
                </label>
                <input
                  id="sg-cidr"
                  type="text"
                  value={cidr}
                  onChange={(e) => {
                    setCidr(e.target.value);
                    invalidateDryRunPlan();
                  }}
                  placeholder="10.0.0.0/24"
                  className="w-full rounded-lg border border-border bg-surface px-2.5 py-1.5 text-xs text-ink font-mono"
                />
              </div>
              <div>
                <label htmlFor="sg-protocol" className="block font-mono text-[10.5px] uppercase tracking-wider text-ink-secondary mb-1">
                  Protocol
                </label>
                <input
                  id="sg-protocol"
                  type="text"
                  value={protocol}
                  onChange={(e) => {
                    setProtocol(e.target.value);
                    invalidateDryRunPlan();
                  }}
                  placeholder="tcp | udp | icmp | -1"
                  className="w-full rounded-lg border border-border bg-surface px-2.5 py-1.5 text-xs text-ink font-mono"
                />
              </div>
              <div>
                <label htmlFor="sg-port-range" className="block font-mono text-[10.5px] uppercase tracking-wider text-ink-secondary mb-1">
                  Port Range
                </label>
                <input
                  id="sg-port-range"
                  type="text"
                  value={portRange}
                  onChange={(e) => {
                    setPortRange(e.target.value);
                    invalidateDryRunPlan();
                  }}
                  placeholder="443 or 1000-2000 or all"
                  className="w-full rounded-lg border border-border bg-surface px-2.5 py-1.5 text-xs text-ink font-mono"
                />
              </div>
            </div>
          )}

          <div>
            <label htmlFor="action-plan-reason" className="block font-mono text-[10.5px] uppercase tracking-wider text-ink-secondary mb-1">
              Planning Reason (Optional)
            </label>
            <input
              id="action-plan-reason"
              type="text"
              maxLength={500}
              value={reason}
              onChange={(e) => {
                setReason(e.target.value);
                invalidateDryRunPlan();
              }}
              placeholder="Document why this change is being evaluated"
              className="w-full rounded-lg border border-border bg-surface px-2.5 py-1.5 text-xs text-ink"
            />
          </div>

          {formError && (
            <div className="text-xs text-danger flex items-center gap-1.5">
              <AlertCircle className="w-3.5 h-3.5 shrink-0" />
              <span>{formError}</span>
            </div>
          )}

          <div className="flex flex-wrap items-center gap-2">
            <Button
              size="sm"
              variant="primary"
              loading={dryRunMutation.isPending}
              onClick={() => void handleRunDryRun()}
              leftIcon={<Play className="w-3.5 h-3.5" />}
            >
              Generate Dry-Run Plan
            </Button>

            {dryRunPlan?.status === 'VALIDATED_DRY_RUN' && (
              <Button
                size="sm"
                variant="secondary"
                loading={createRequestMutation.isPending}
                onClick={() => {
                  if (dryRunPlan.destructive || dryRunPlan.disruptive) {
                    setConfirmPersistOpen(true);
                  } else {
                    void executePersistRequest();
                  }
                }}
              >
                Save Action Request (PLANNED)
              </Button>
            )}
          </div>

          {dryRunValidationErrors.length > 0 && (
            <div className="rounded-lg border border-danger/30 bg-danger/5 px-3 py-2 text-xs text-danger space-y-1">
              <div className="font-semibold flex items-center gap-1.5">
                <AlertCircle className="w-4 h-4 shrink-0" />
                <span>Dry-Run Validation Errors</span>
              </div>
              <ul className="list-disc pl-5 space-y-0.5">
                {dryRunValidationErrors.map((err, idx) => (
                  <li key={idx}>{err}</li>
                ))}
              </ul>
            </div>
          )}
          {dryRunError && (
            <div className="rounded-lg border border-danger/30 bg-danger/5 px-3 py-2 text-xs text-danger flex items-center gap-2">
              <AlertCircle className="w-4 h-4 shrink-0" />
              <span>{dryRunError}</span>
            </div>
          )}
          {persistError && (
            <div className="rounded-lg border border-danger/30 bg-danger/5 px-3 py-2 text-xs text-danger flex items-center gap-2">
              <AlertCircle className="w-4 h-4 shrink-0" />
              <span>{persistError}</span>
            </div>
          )}

          {/* Dry-Run Plan Output */}
          {dryRunPlan && (
            <div className="rounded-xl border border-border bg-surface p-3.5 space-y-3 text-xs">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <div className="font-semibold text-ink">{dryRunPlan.summary}</div>
                <div className="flex flex-wrap items-center gap-1.5">
                  <Badge variant={planStatusVariant(dryRunPlan.status)}>{dryRunPlan.status}</Badge>
                  <Badge variant={approvalVariant(dryRunPlan.approvalStatus)}>
                    Approval: {dryRunPlan.approvalStatus}
                  </Badge>
                </div>
              </div>

              <div className="flex flex-wrap gap-1.5 font-mono text-[10.5px]">
                <Badge variant="neutral">Plan ID: {dryRunPlan.planId}</Badge>
                <Badge variant="neutral">Dry-Run: {dryRunPlan.dryRun ? 'Yes' : 'No'}</Badge>
                <Badge variant="neutral">
                  Execution Supported: {dryRunPlan.executionSupported ? 'Yes' : 'No'}
                </Badge>
                {dryRunPlan.requiredApprovalRole && (
                  <Badge variant="neutral">Approver Role: {dryRunPlan.requiredApprovalRole}</Badge>
                )}
                <Badge variant="neutral">Generated: {formatDateTime(dryRunPlan.generatedAt)}</Badge>
              </div>

              {dryRunPlan.approvalReason && (
                <p className="text-ink-secondary">{dryRunPlan.approvalReason}</p>
              )}

              {(dryRunPlan.validationErrors ?? []).length > 0 && (
                <div className="rounded-lg border border-danger/30 bg-danger/5 px-3 py-2 text-danger space-y-1">
                  <div className="font-semibold">Validation Errors</div>
                  <ul className="list-disc pl-5 space-y-0.5">
                    {(dryRunPlan.validationErrors ?? []).map((err, idx) => (
                      <li key={idx}>{err}</li>
                    ))}
                  </ul>
                </div>
              )}

              {(dryRunPlan.proposedChanges ?? []).length > 0 && (
                <div className="space-y-1">
                  <div className="font-mono text-[10.5px] uppercase tracking-wider text-ink-secondary">
                    Proposed Changes (Descriptive Only)
                  </div>
                  <ul className="list-disc pl-5 space-y-0.5 text-ink">
                    {(dryRunPlan.proposedChanges ?? []).map((ch, idx) => (
                      <li key={idx}>{ch}</li>
                    ))}
                  </ul>
                </div>
              )}

              {/* Preconditions */}
              <div className="space-y-1.5">
                <div className="font-mono text-[10.5px] uppercase tracking-wider text-ink-secondary">
                  Preconditions
                </div>
                {(dryRunPlan.preconditions ?? []).some(
                  (p) => p.blocksExecution && p.status !== 'PASSED',
                ) && (
                  <div className="rounded-md border border-warning-border bg-warning-bg/70 px-2.5 py-1.5 text-warning">
                    One or more blocking preconditions are FAILED or UNKNOWN; this plan is not eligible for future execution.
                  </div>
                )}
                <div className="space-y-1.5">
                  {(dryRunPlan.preconditions ?? []).map((pre) => (
                    <div
                      key={pre.code}
                      className="rounded-lg border border-border bg-canvas px-3 py-2 space-y-1"
                    >
                      <div className="flex flex-wrap items-center justify-between gap-2">
                        <span className="font-mono text-[11px] font-semibold text-ink">
                          {pre.code}
                        </span>
                        <div className="flex items-center gap-1.5">
                          <Badge variant={preconditionVariant(pre.status)}>{pre.status}</Badge>
                          <Badge variant="neutral">
                            {pre.blocksExecution ? 'Blocking' : 'Advisory'}
                          </Badge>
                        </div>
                      </div>
                      <div className="text-ink-secondary">{pre.description}</div>
                      {pre.detail && <div className="text-[11px] text-ink">{pre.detail}</div>}
                    </div>
                  ))}
                </div>
              </div>

              {/* Impact Analysis */}
              {dryRunPlan.impact && (
                <div className="rounded-lg border border-border bg-canvas p-3 space-y-2">
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <span className="font-mono text-[10.5px] uppercase tracking-wider text-ink-secondary">
                      Action Impact Analysis
                    </span>
                    <div className="flex flex-wrap items-center gap-1.5">
                      <Badge variant={impactVariant(dryRunPlan.impact.impactLevel)}>
                        Impact: {dryRunPlan.impact.impactLevel}
                      </Badge>
                      <Badge variant={completenessVariant(dryRunPlan.impact.completeness)}>
                        {dryRunPlan.impact.completeness}
                      </Badge>
                      <Badge variant="neutral">
                        Affected: {dryRunPlan.impact.affectedResourceCount}
                      </Badge>
                      <Badge variant="neutral">
                        Depth: {dryRunPlan.impact.maxTraversalDepth}
                      </Badge>
                      {dryRunPlan.impact.truncated && (
                        <Badge variant="warning">Truncated</Badge>
                      )}
                    </div>
                  </div>
                  {(dryRunPlan.impact.analysisLimitations ?? []).length > 0 && (
                    <ul className="list-disc pl-5 space-y-0.5 text-[11px] text-ink-secondary">
                      {(dryRunPlan.impact.analysisLimitations ?? []).map((lim, idx) => (
                        <li key={idx}>{lim}</li>
                      ))}
                    </ul>
                  )}
                  {(dryRunPlan.impact.affectedResources ?? []).length > 0 && (
                    <div className="space-y-1">
                      {(dryRunPlan.impact.affectedResources ?? []).map((res) => (
                        <div
                          key={res.resourceId}
                          className="flex flex-wrap items-center justify-between gap-2 rounded bg-surface border border-border px-2.5 py-1.5 text-[11px]"
                        >
                          <div>
                            <span className="font-medium text-ink">
                              {res.resourceName || res.externalResourceId || res.resourceId}
                            </span>{' '}
                            <span className="font-mono text-ink-secondary">({res.resourceType})</span>
                          </div>
                          <span className="font-mono text-ink-secondary">
                            {res.distance}-hop · {(res.relationshipTypes ?? []).join(', ')}
                          </span>
                        </div>
                      ))}
                    </div>
                  )}
                </div>
              )}

              {(dryRunPlan.risks ?? []).length > 0 && (
                <div className="space-y-1">
                  <div className="font-mono text-[10.5px] uppercase tracking-wider text-ink-secondary">
                    Risks
                  </div>
                  <div className="space-y-1">
                    {(dryRunPlan.risks ?? []).map((risk, idx) => (
                      <div key={idx} className="flex items-start gap-2 text-ink-secondary">
                        <Badge variant={risk.severity === 'CRITICAL' || risk.severity === 'HIGH' ? 'danger' : 'warning'}>
                          {risk.severity}
                        </Badge>
                        <span>{risk.description}</span>
                      </div>
                    ))}
                  </div>
                </div>
              )}

              {(dryRunPlan.warnings ?? []).length > 0 && (
                <div className="rounded-lg border border-warning-border bg-warning-bg/70 px-3 py-2 text-warning space-y-1">
                  <div className="flex items-center gap-1.5 font-semibold">
                    <ShieldAlert className="w-3.5 h-3.5 shrink-0" />
                    <span>Warnings</span>
                  </div>
                  <ul className="list-disc pl-5 space-y-0.5 text-[11px]">
                    {(dryRunPlan.warnings ?? []).map((w, idx) => (
                      <li key={idx}>{w}</li>
                    ))}
                  </ul>
                </div>
              )}
            </div>
          )}
        </div>
      )}

      {/* Persisted Action Requests Inbox & Governance */}
      <div className="rounded-xl border border-border bg-surface p-3.5 space-y-3.5 text-xs">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="flex items-center gap-1.5 font-mono text-[10.5px] uppercase tracking-wider text-ink-secondary">
                <Inbox className="w-3.5 h-3.5 text-accent" />
                <span>Action Requests Inbox</span>
              </div>
              <Button
                size="sm"
                variant="secondary"
                onClick={() => void requestsQuery.refetch()}
                disabled={requestsQuery.isFetching}
                leftIcon={<RefreshCw className="w-3.5 h-3.5" />}
              >
                Refresh Inbox
              </Button>
            </div>

            {/* Inbox Filters */}
            <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-2">
              <select
                aria-label="Filter inbox by cloud connection"
                value={inboxConnectionFilter}
                onChange={(e) => {
                  setInboxConnectionFilter(e.target.value);
                  setInboxPage(0);
                }}
                className="rounded-lg border border-border bg-canvas px-2.5 py-1.5 text-xs text-ink"
              >
                <option value="">All connections</option>
                {connectionOptions.map((conn) => (
                  <option key={conn.id} value={conn.id}>
                    {conn.connectionName}
                  </option>
                ))}
              </select>

              <select
                aria-label="Filter inbox by approval status"
                value={inboxApprovalFilter}
                onChange={(e) => {
                  setInboxApprovalFilter(
                    e.target.value as InfrastructureActionApprovalStatus | '',
                  );
                  setInboxPage(0);
                }}
                className="rounded-lg border border-border bg-canvas px-2.5 py-1.5 text-xs text-ink"
              >
                <option value="">All approval states</option>
                <option value="REQUIRED">Required</option>
                <option value="PENDING">Pending</option>
                <option value="APPROVED">Approved</option>
                <option value="REJECTED">Rejected</option>
                <option value="EXPIRED">Expired</option>
                <option value="CANCELLED">Cancelled</option>
                <option value="NOT_REQUIRED">Not required</option>
              </select>

              <select
                aria-label="Filter inbox by lifecycle status"
                value={inboxLifecycleFilter}
                onChange={(e) => {
                  setInboxLifecycleFilter(
                    e.target.value as InfrastructureActionLifecycleStatus | '',
                  );
                  setInboxPage(0);
                }}
                className="rounded-lg border border-border bg-canvas px-2.5 py-1.5 text-xs text-ink"
              >
                <option value="">All lifecycle states</option>
                <option value="PLANNED">Planned</option>
                <option value="CANCELLED">Cancelled</option>
                <option value="EXPIRED">Expired</option>
              </select>

              <select
                aria-label="Filter inbox by action type"
                value={inboxActionTypeFilter}
                onChange={(e) => {
                  setInboxActionTypeFilter(e.target.value as InfrastructureActionType | '');
                  setInboxPage(0);
                }}
                className="rounded-lg border border-border bg-canvas px-2.5 py-1.5 text-xs text-ink"
              >
                <option value="">All action types</option>
                <option value="STOP_EC2_INSTANCE">Stop EC2 Instance</option>
                <option value="START_EC2_INSTANCE">Start EC2 Instance</option>
                <option value="DELETE_EBS_VOLUME">Delete EBS Volume</option>
                <option value="MODIFY_SECURITY_GROUP_INGRESS">Modify Security Group Ingress</option>
              </select>
            </div>

            {requestsQuery.isLoading ? (
              <div className="space-y-1.5" aria-label="Loading action requests">
                <Skeleton className="h-9 w-full" />
                <Skeleton className="h-9 w-full" />
                <Skeleton className="h-9 w-full" />
              </div>
            ) : requestsQuery.isError ? (
              <div className="rounded-lg border border-danger/30 bg-danger/5 px-3 py-2 text-danger flex items-center justify-between gap-2">
                <span>
                  {(requestsQuery.error as unknown as NormalizedApiError | null)?.message ??
                    'Unable to load action requests.'}
                </span>
                <Button
                  size="sm"
                  variant="secondary"
                  onClick={() => void requestsQuery.refetch()}
                  leftIcon={<RefreshCw className="w-3.5 h-3.5" />}
                >
                  Retry Inbox
                </Button>
              </div>
            ) : (requestsQuery.data?.content ?? []).length === 0 ? (
              <div className="rounded-lg border border-border bg-canvas px-3 py-4 text-center space-y-2">
                <p className="text-ink-secondary">
                  {hasInboxFilters
                    ? 'No action requests match the current filters.'
                    : 'No action requests have been saved for this organization yet.'}
                </p>
                {hasInboxFilters && (
                  <Button
                    size="sm"
                    variant="secondary"
                    onClick={() => {
                      setInboxConnectionFilter('');
                      setInboxApprovalFilter('');
                      setInboxLifecycleFilter('');
                      setInboxActionTypeFilter('');
                      setInboxPage(0);
                    }}
                  >
                    Reset Filters
                  </Button>
                )}
              </div>
            ) : (
              <div className="space-y-2">
                <div className="overflow-x-auto rounded-lg border border-border bg-canvas">
                  <table className="w-full text-left border-collapse text-[11px]">
                    <thead>
                      <tr className="border-b border-border text-ink-secondary font-mono uppercase tracking-wider text-[10px]">
                        <th className="py-2 px-2.5">Request</th>
                        <th className="py-2 px-2.5">Action</th>
                        <th className="py-2 px-2.5">Target</th>
                        <th className="py-2 px-2.5">Lifecycle</th>
                        <th className="py-2 px-2.5">Approval</th>
                        <th className="py-2 px-2.5">Created</th>
                        <th className="py-2 px-2.5 text-right">Inspect</th>
                      </tr>
                    </thead>
                    <tbody className="divide-y divide-border">
                      {(requestsQuery.data?.content ?? []).map((item) => {
                        const isSelected = activeRequestId === item.requestId;
                        return (
                          <tr
                            key={item.requestId}
                            className={isSelected ? 'bg-accent/5' : 'hover:bg-surface/70'}
                          >
                            <td className="py-2 px-2.5 font-mono text-ink" title={item.requestId}>
                              <div>{item.requestId.slice(0, 8)}...</div>
                              <div className="text-[10px] text-ink-muted" title={item.requestedByUserId}>
                                By {item.requestedByUserId.slice(0, 8)}
                              </div>
                            </td>
                            <td className="py-2 px-2.5 font-mono text-ink">{item.actionType}</td>
                            <td className="py-2 px-2.5">
                              <div className="font-mono text-ink">{item.targetExternalResourceId}</div>
                              <div className="text-[10px] text-ink-secondary">
                                {item.targetResourceType}
                              </div>
                            </td>
                            <td className="py-2 px-2.5">
                              <Badge variant={lifecycleVariant(item.lifecycleStatus)}>
                                {item.lifecycleStatus}
                              </Badge>
                            </td>
                            <td className="py-2 px-2.5">
                              <Badge variant={approvalVariant(item.approvalStatus)}>
                                {item.approvalStatus}
                              </Badge>
                            </td>
                            <td className="py-2 px-2.5 text-ink-secondary whitespace-nowrap">
                              {formatDateTime(item.createdAt)}
                            </td>
                            <td className="py-2 px-2.5 text-right">
                              <Button
                                size="sm"
                                variant={isSelected ? 'primary' : 'secondary'}
                                onClick={() => {
                                  setActiveRequestId(item.requestId);
                                  setActiveRequestConnectionId(item.cloudConnectionId);
                                  setLookupInput(item.requestId);
                                  setAuditPage(0);
                                }}
                              >
                                {isSelected ? 'Selected' : 'Inspect'}
                              </Button>
                            </td>
                          </tr>
                        );
                      })}
                    </tbody>
                  </table>
                </div>

                {requestsQuery.data && (
                  <div className="flex flex-wrap items-center justify-between gap-2 text-[11px] text-ink-secondary">
                    <span className="font-mono">
                      Page {(requestsQuery.data.page ?? 0) + 1} of{' '}
                      {Math.max(1, requestsQuery.data.totalPages ?? 1)} ·{' '}
                      {requestsQuery.data.totalElements} request
                      {requestsQuery.data.totalElements === 1 ? '' : 's'}
                    </span>
                    {(requestsQuery.data.totalPages ?? 0) > 1 && (
                      <div className="flex items-center gap-2">
                        <Button
                          size="sm"
                          variant="secondary"
                          aria-label="Previous requests page"
                          disabled={!requestsQuery.data.hasPrevious}
                          onClick={() => setInboxPage((p) => Math.max(0, p - 1))}
                        >
                          Previous
                        </Button>
                        <Button
                          size="sm"
                          variant="secondary"
                          aria-label="Next requests page"
                          disabled={!requestsQuery.data.hasNext}
                          onClick={() => setInboxPage((p) => p + 1)}
                        >
                          Next
                        </Button>
                      </div>
                    )}
                  </div>
                )}
              </div>
            )}

            <div className="pt-2 border-t border-border space-y-2">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <div className="flex items-center gap-1.5 font-mono text-[10.5px] uppercase tracking-wider text-ink-secondary">
                  <FileSearch className="w-3.5 h-3.5 text-accent" />
                  <span>Action Request Governance &amp; Audit</span>
                </div>
                <span className="text-[11px] text-ink-muted">
                  Select a request above or load by UUID
                </span>
              </div>

              <div className="flex items-center gap-2">
                <input
                  type="text"
                  aria-label="Lookup Action Request ID"
                  value={lookupInput}
                  onChange={(e) => setLookupInput(e.target.value)}
                  placeholder="Paste action request UUID"
                  className="flex-1 rounded-lg border border-border bg-canvas px-2.5 py-1.5 text-xs font-mono text-ink"
                />
                <Button
                  size="sm"
                  variant="secondary"
                  disabled={!lookupInput.trim()}
                  onClick={() => {
                    setActiveRequestId(lookupInput.trim());
                    setActiveRequestConnectionId(finding.cloudConnectionId);
                    setAuditPage(0);
                  }}
                >
                  Load Request
                </Button>
              </div>
            </div>

            {requestQuery.isLoading ? (
              <Skeleton className="h-20 w-full" />
            ) : requestQuery.isError ? (
              <div className="rounded-lg border border-danger/30 bg-danger/5 px-3 py-2 text-danger flex items-center justify-between gap-2">
                <span>
                  {(requestQuery.error as unknown as NormalizedApiError | null)?.message ??
                    'Unable to load action request.'}
                </span>
                <Button
                  size="sm"
                  variant="secondary"
                  onClick={() => void requestQuery.refetch()}
                  leftIcon={<RefreshCw className="w-3.5 h-3.5" />}
                >
                  Retry
                </Button>
              </div>
            ) : persistedRequest ? (
              <div className="space-y-3">
                <div className="rounded-lg border border-border bg-canvas p-3 space-y-2">
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <span className="font-mono text-[11px] font-semibold text-ink">
                      Request: {persistedRequest.requestId}
                    </span>
                    <div className="flex flex-wrap items-center gap-1.5">
                      <Badge variant={lifecycleVariant(persistedRequest.lifecycleStatus)}>
                        {persistedRequest.lifecycleStatus}
                      </Badge>
                      <Badge variant={approvalVariant(persistedRequest.approvalStatus)}>
                        {persistedRequest.approvalStatus}
                      </Badge>
                      <Badge variant="neutral">
                        Execution Supported: {persistedRequest.executionSupported ? 'Yes' : 'No'}
                      </Badge>
                    </div>
                  </div>
                  <div className="grid grid-cols-1 sm:grid-cols-2 gap-1.5 text-[11px] text-ink-secondary">
                    <div>Action: <span className="font-mono text-ink">{persistedRequest.actionType}</span></div>
                    <div>Target: <span className="font-mono text-ink">{persistedRequest.targetExternalResourceId}</span></div>
                    <div>Requester: <span className="font-mono text-ink">{persistedRequest.requestedByUserId}</span></div>
                    <div>Created: <span className="text-ink">{formatDateTime(persistedRequest.createdAt)}</span></div>
                    {persistedRequest.expiresAt && (
                      <div>Expires: <span className="text-ink">{formatDateTime(persistedRequest.expiresAt)}</span></div>
                    )}
                    {persistedRequest.decidedByUserId && (
                      <div>Decided By: <span className="font-mono text-ink">{persistedRequest.decidedByUserId}</span></div>
                    )}
                    {persistedRequest.decisionReason && (
                      <div className="sm:col-span-2">
                        Decision Reason: <span className="text-ink">{persistedRequest.decisionReason}</span>
                      </div>
                    )}
                  </div>

                  {/* Governance Controls (Approval / Cancellation only; never Execution) */}
                  {orgRoleLoading ? (
                    <div className="rounded-lg border border-border bg-surface px-2.5 py-1.5 text-[11px] text-ink-secondary">
                      Checking organization permissions...
                    </div>
                  ) : (
                    <>
                      {roleUnknown && (
                        <div className="rounded-lg border border-warning-border bg-warning-bg/70 px-2.5 py-1.5 text-[11px] text-warning">
                          Governance controls are disabled because your organization role could not be verified.
                        </div>
                      )}
                      {!roleUnknown && roleBlocksGovernance && (
                        <div className="rounded-lg border border-border bg-surface px-2.5 py-1.5 text-[11px] text-ink-secondary">
                          Read-only governance view: MEMBER role cannot approve, reject, or cancel action requests (ADMIN or OWNER required).
                        </div>
                      )}
                      {!roleBlocksGovernance && roleInsufficientForApproval && canDecideApproval && (
                        <div className="rounded-lg border border-warning-border bg-warning-bg/70 px-2.5 py-1.5 text-[11px] text-warning">
                          Approval decision requires {persistedRequest.minimumApproverRole} role (current role: {orgRole}).
                        </div>
                      )}
                      {!roleBlocksGovernance && selfApprovalBlocked && canDecideApproval && (
                        <div className="rounded-lg border border-warning-border bg-warning-bg/70 px-2.5 py-1.5 text-[11px] text-warning">
                          Self-approval is prohibited by policy; another authorized reviewer must approve or reject.
                        </div>
                      )}
                      <div className="flex flex-wrap items-center gap-2 pt-1">
                        {canDecideApproval && !roleBlocksGovernance && (
                          <>
                            <Button
                              size="sm"
                              variant="primary"
                              disabled={roleInsufficientForApproval || selfApprovalBlocked}
                              onClick={() => {
                                setApprovalError(null);
                                setConfirmApprovalDecision('APPROVE');
                              }}
                              leftIcon={<CheckCircle2 className="w-3.5 h-3.5" />}
                            >
                              Approve Request
                            </Button>
                            <Button
                              size="sm"
                              variant="danger"
                              disabled={roleInsufficientForApproval || selfApprovalBlocked}
                              onClick={() => {
                                setApprovalError(null);
                                setConfirmApprovalDecision('REJECT');
                              }}
                              leftIcon={<XCircle className="w-3.5 h-3.5" />}
                            >
                              Reject Request
                            </Button>
                          </>
                        )}
                        {canCancel && !roleBlocksGovernance && (
                          <Button
                            size="sm"
                            variant="secondary"
                            onClick={() => {
                              setCancelError(null);
                              setConfirmCancelOpen(true);
                            }}
                          >
                            Cancel Request
                          </Button>
                        )}
                      </div>
                    </>
                  )}
                </div>

                {/* Execution History, Status & UNKNOWN Reconciliation */}
                <ExecutionHistorySection
                  organizationId={organizationId}
                  persistedRequest={persistedRequest}
                  canManageCloud={orgRole === 'ADMIN' || orgRole === 'OWNER'}
                  orgRoleLoading={orgRoleLoading}
                  formatDateTime={formatDateTime}
                />

                {/* Audit History */}
                <div className="space-y-2">
                  <div className="flex items-center justify-between gap-2">
                    <div className="flex items-center gap-1.5 font-mono text-[10.5px] uppercase tracking-wider text-ink-secondary">
                      <History className="w-3.5 h-3.5 text-accent" />
                      <span>Audit History</span>
                    </div>
                    {auditQuery.data && (auditQuery.data.content ?? []).length > 0 && (
                      <span className="font-mono text-[10.5px] text-ink-secondary">
                        Page {(auditQuery.data.page ?? 0) + 1} of{' '}
                        {Math.max(1, auditQuery.data.totalPages ?? 1)} ·{' '}
                        {auditQuery.data.totalElements} event
                        {auditQuery.data.totalElements === 1 ? '' : 's'}
                      </span>
                    )}
                  </div>
                  {auditQuery.isLoading ? (
                    <Skeleton className="h-16 w-full" />
                  ) : auditQuery.isError ? (
                    <div className="text-danger">Unable to load audit history.</div>
                  ) : (auditQuery.data?.content ?? []).length === 0 ? (
                    <div className="text-ink-secondary">No audit events recorded.</div>
                  ) : (
                    <div className="space-y-1.5">
                      {(auditQuery.data?.content ?? []).map((evt) => (
                        <div
                          key={evt.eventId}
                          className="rounded-lg border border-border bg-canvas px-3 py-2 space-y-1 text-[11px]"
                        >
                          <div className="flex flex-wrap items-center justify-between gap-2">
                            <span className="font-mono font-semibold text-ink">{evt.eventType}</span>
                            <span className="inline-flex items-center gap-1 text-ink-secondary">
                              <Clock className="w-3 h-3" />
                              {formatDateTime(evt.createdAt)}
                            </span>
                          </div>
                          <div className="text-ink-secondary">
                            Transition:{' '}
                            <span className="font-mono text-ink">
                              {evt.previousState ?? 'NONE'} &rarr; {evt.newState}
                            </span>
                            {evt.actorUserId && (
                              <>
                                {' · '}Actor: <span className="font-mono text-ink">{evt.actorUserId}</span>
                              </>
                            )}
                          </div>
                        </div>
                      ))}
                      {(auditQuery.data?.totalPages ?? 0) > 1 && (
                        <div className="flex items-center justify-end gap-2 pt-1">
                          <Button
                            size="sm"
                            variant="secondary"
                            disabled={!auditQuery.data?.hasPrevious}
                            onClick={() => setAuditPage((p) => Math.max(0, p - 1))}
                          >
                            Previous
                          </Button>
                          <Button
                            size="sm"
                            variant="secondary"
                            disabled={!auditQuery.data?.hasNext}
                            onClick={() => setAuditPage((p) => p + 1)}
                          >
                            Next
                          </Button>
                        </div>
                      )}
                    </div>
                  )}
                </div>
              </div>
            ) : (
              <div className="text-ink-secondary">
                Select a request from the inbox, save a validated dry-run plan, or enter a request UUID above to inspect its lifecycle and audit history.
              </div>
            )}
          </div>

      {/* Confirm Persist Modal */}
      <Modal
        open={confirmPersistOpen}
        onClose={() => setConfirmPersistOpen(false)}
        title="Confirm Saving Action Request"
      >
        <div className="space-y-3 text-xs text-ink-secondary">
          <p>
            You are saving a <strong className="text-ink">PLANNED</strong> governance record for{' '}
            <span className="font-mono text-ink">{dryRunPlan?.actionType}</span>. No AWS changes will be executed.
          </p>
          {dryRunPlan?.destructive && (
            <div className="rounded-md border border-danger/30 bg-danger/5 px-3 py-2 text-danger">
              Destructive action: requires OWNER approval before any future execution.
            </div>
          )}
          <div className="flex justify-end gap-2 pt-2">
            <Button size="sm" variant="secondary" onClick={() => setConfirmPersistOpen(false)}>
              Keep Reviewing
            </Button>
            <Button
              size="sm"
              variant="primary"
              loading={createRequestMutation.isPending}
              onClick={() => void executePersistRequest()}
            >
              Confirm Save Request
            </Button>
          </div>
        </div>
      </Modal>

      {/* Confirm Approval Modal */}
      <Modal
        open={confirmApprovalDecision !== null}
        onClose={() => setConfirmApprovalDecision(null)}
        title={
          confirmApprovalDecision === 'APPROVE'
            ? 'Confirm Action Request Approval'
            : 'Confirm Action Request Rejection'
        }
      >
        <div className="space-y-3 text-xs text-ink-secondary">
          <p>
            {confirmApprovalDecision === 'APPROVE'
              ? 'Approving records governance sign-off only. It does NOT execute any AWS operation.'
              : 'Rejecting finalizes this action request as REJECTED.'}
          </p>
          <div>
            <label htmlFor="approval-decision-reason" className="block font-mono text-[10.5px] uppercase tracking-wider text-ink-secondary mb-1">
              Decision Reason (Optional)
            </label>
            <input
              id="approval-decision-reason"
              type="text"
              maxLength={500}
              value={approvalDecisionReason}
              onChange={(e) => setApprovalDecisionReason(e.target.value)}
              placeholder="Provide audit rationale"
              className="w-full rounded-lg border border-border bg-canvas px-2.5 py-1.5 text-xs text-ink"
            />
          </div>
          {approvalError && <div className="text-danger">{approvalError}</div>}
          <div className="flex justify-end gap-2 pt-2">
            <Button size="sm" variant="secondary" onClick={() => setConfirmApprovalDecision(null)}>
              Back
            </Button>
            <Button
              size="sm"
              variant={confirmApprovalDecision === 'APPROVE' ? 'primary' : 'danger'}
              loading={approvalMutation.isPending}
              onClick={() => void handleApprovalConfirm()}
            >
              Confirm {confirmApprovalDecision}
            </Button>
          </div>
        </div>
      </Modal>

      {/* Confirm Cancel Modal */}
      <Modal
        open={confirmCancelOpen}
        onClose={() => setConfirmCancelOpen(false)}
        title="Confirm Action Request Cancellation"
      >
        <div className="space-y-3 text-xs text-ink-secondary">
          <p>Cancelling transitions this action request to CANCELLED and appends an audit event.</p>
          {cancelError && <div className="text-danger">{cancelError}</div>}
          <div className="flex justify-end gap-2 pt-2">
            <Button size="sm" variant="secondary" onClick={() => setConfirmCancelOpen(false)}>
              Back
            </Button>
            <Button
              size="sm"
              variant="danger"
              loading={cancelMutation.isPending}
              onClick={() => void handleCancelConfirm()}
            >
              Confirm Cancel Request
            </Button>
          </div>
        </div>
      </Modal>
    </div>
  );
}
