import type { AnalysisCompleteness, ImpactLevel } from '@/types/remediation';

export type InfrastructureActionType =
  | 'STOP_EC2_INSTANCE'
  | 'START_EC2_INSTANCE'
  | 'DELETE_EBS_VOLUME'
  | 'MODIFY_SECURITY_GROUP_INGRESS';

export type InfrastructureActionStatus =
  | 'VALIDATED_DRY_RUN'
  | 'PRECONDITION_FAILED'
  | 'INVALID_REQUEST';

export type InfrastructureActionLifecycleStatus = 'PLANNED' | 'CANCELLED' | 'EXPIRED';

export type InfrastructureActionApprovalStatus =
  | 'NOT_REQUIRED'
  | 'REQUIRED'
  | 'PENDING'
  | 'APPROVED'
  | 'REJECTED'
  | 'EXPIRED'
  | 'CANCELLED';

export type ActionPreconditionStatus = 'PASSED' | 'FAILED' | 'UNKNOWN';

export type InfrastructureActionAuditEventType =
  | 'ACTION_REQUEST_CREATED'
  | 'ACTION_REQUEST_APPROVED'
  | 'ACTION_REQUEST_REJECTED'
  | 'ACTION_REQUEST_CANCELLED'
  | 'ACTION_REQUEST_EXPIRED'
  | 'DRY_RUN_VALIDATED'
  | 'APPROVAL_REQUESTED'
  | 'APPROVAL_GRANTED'
  | 'APPROVAL_REJECTED'
  | 'APPROVAL_EXPIRED'
  | 'APPROVAL_CANCELLED';

export interface InfrastructureActionDryRunRequest {
  actionType: InfrastructureActionType;
  targetResourceId: string;
  reason?: string;
  parameters?: Record<string, unknown>;
}

export interface ActionPrecondition {
  code: string;
  description: string;
  status: ActionPreconditionStatus;
  satisfied: boolean;
  blocksExecution: boolean;
  detail: string;
  evidence: Record<string, unknown>;
}

export interface ActionRisk {
  severity: string;
  category: string;
  description: string;
}

export interface ActionImpactedResource {
  resourceId: string;
  resourceType: string;
  resourceName: string | null;
  externalResourceId: string | null;
  lifecycleStatus: string;
  distance: number;
  relationshipTypes: string[];
}

export interface ActionImpactContext {
  impactAnalysisAvailable: boolean;
  impactAnalysisComplete: boolean;
  impactLevel: ImpactLevel;
  completeness: AnalysisCompleteness;
  affectedResourceCount: number;
  maxTraversalDepth: number;
  truncated: boolean;
  affectedResources: ActionImpactedResource[];
  warnings: string[];
  analysisLimitations: string[];
}

export interface InfrastructureActionPlanResponse {
  planId: string;
  organizationId: string;
  cloudConnectionId: string;
  targetResourceId: string;
  targetExternalResourceId: string;
  targetResourceName: string | null;
  targetResourceType: string;
  actionType: InfrastructureActionType;
  status: InfrastructureActionStatus;
  dryRun: boolean;
  executionSupported: boolean;
  requiresApproval: boolean;
  requiredApprovalRole: string | null;
  approvalRequired: boolean;
  approvalStatus: InfrastructureActionApprovalStatus;
  approvalReason: string | null;
  destructive: boolean;
  disruptive: boolean;
  securitySensitive: boolean;
  summary: string;
  noChangesNotice: string;
  preconditions: ActionPrecondition[];
  proposedChanges: string[];
  risks: ActionRisk[];
  warnings: string[];
  validationErrors: string[];
  impact: ActionImpactContext;
  generatedAt: string;
}

export interface InfrastructureActionRequestResponse {
  requestId: string;
  organizationId: string;
  cloudConnectionId: string;
  targetResourceId: string | null;
  targetExternalResourceId: string;
  targetResourceType: string;
  actionType: InfrastructureActionType;
  requestedByUserId: string;
  lifecycleStatus: InfrastructureActionLifecycleStatus;
  planStatus: InfrastructureActionStatus;
  dryRun: boolean;
  executionSupported: boolean;
  approvalRequired: boolean;
  approvalStatus: InfrastructureActionApprovalStatus;
  minimumApproverRole: 'OWNER' | 'ADMIN' | 'MEMBER' | null;
  minimumExecutorRole: 'OWNER' | 'ADMIN' | 'MEMBER';
  selfApprovalProhibited: boolean;
  destructive: boolean;
  disruptive: boolean;
  securitySensitive: boolean;
  sanitizedParameters: Record<string, unknown>;
  summary: string;
  approvalReason: string | null;
  decidedByUserId: string | null;
  decidedAt: string | null;
  decisionReason: string | null;
  expiresAt: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface InfrastructureActionApprovalDecisionRequest {
  decision: 'APPROVE' | 'REJECT';
  reason?: string;
}

export interface InfrastructureActionAuditEventResponse {
  eventId: string;
  organizationId: string;
  actionRequestId: string;
  actorUserId: string | null;
  eventType: InfrastructureActionAuditEventType;
  previousState: string | null;
  newState: string;
  eventDetails: Record<string, unknown>;
  createdAt: string;
}

export type ActionRequestSortField =
  | 'createdAt'
  | 'updatedAt'
  | 'expiresAt'
  | 'decidedAt'
  | 'approvalStatus'
  | 'lifecycleStatus'
  | 'actionType';

export interface ActionRequestsQueryParams {
  cloudConnectionId?: string;
  approvalStatus?: InfrastructureActionApprovalStatus;
  lifecycleStatus?: InfrastructureActionLifecycleStatus;
  actionType?: InfrastructureActionType;
  page?: number;
  size?: number;
  sortBy?: ActionRequestSortField;
  direction?: 'asc' | 'desc';
}

export type InfrastructureActionExecutionStatus =
  | 'QUEUED'
  | 'RUNNING'
  | 'SUCCEEDED'
  | 'FAILED'
  | 'TIMED_OUT'
  | 'UNKNOWN'
  | 'CANCELLED';

export type ExecutionSortField =
  | 'createdAt'
  | 'updatedAt'
  | 'queuedAt'
  | 'startedAt'
  | 'completedAt'
  | 'executionStatus'
  | 'actionType';

export interface RequestExecutionsQueryParams {
  page?: number;
  size?: number;
  sortBy?: ExecutionSortField;
  direction?: 'asc' | 'desc';
}

export interface InfrastructureActionExecutionResponse {
  executionId: string;
  organizationId: string;
  cloudConnectionId: string;
  actionRequestId: string;
  triggeredByUserId: string;
  idempotencyKey: string;
  actionType: InfrastructureActionType;
  targetResourceId: string | null;
  targetExternalResourceId: string;
  targetResourceType: string;
  executionStatus: InfrastructureActionExecutionStatus;
  attemptCount: number;
  verificationStatus: string | null;
  failureCode: string | null;
  failureMessage: string | null;
  resultMetadata: Record<string, unknown>;
  queuedAt: string;
  startedAt: string | null;
  completedAt: string | null;
  createdAt: string;
  updatedAt: string;
}
