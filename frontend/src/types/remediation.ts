import type { CloudFindingSeverity, CloudFindingStatus } from '@/types/findings';

export type RemediationPriority = 'IMMEDIATE' | 'HIGH' | 'MEDIUM' | 'LOW';
export type RemediationSafetyLevel = 'INVESTIGATION_ONLY' | 'LOW_IMPACT' | 'HIGH_IMPACT';
export type RemediationStepType =
  | 'INVESTIGATION'
  | 'PREREQUISITE'
  | 'CORRECTIVE_ACTION'
  | 'VERIFICATION';

export type ImpactLevel = 'LOW' | 'MODERATE' | 'HIGH' | 'UNKNOWN';
export type AnalysisCompleteness = 'COMPLETE' | 'PARTIAL' | 'INCOMPLETE';

export interface RemediationStep {
  order: number;
  stepType: RemediationStepType;
  title: string;
  detail: string;
  manualActionRequired: boolean;
}

export interface RemediationRecommendationResponse {
  findingId: string;
  ruleId: string;
  findingTitle: string;
  findingType: string;
  severity: CloudFindingSeverity;
  status: CloudFindingStatus;
  resourceId: string | null;
  cloudConnectionId: string;
  rootCause: string;
  whyItMatters: string;
  recommendedAction: string;
  recommendedSteps: RemediationStep[];
  priority: RemediationPriority;
  safetyLevel: RemediationSafetyLevel;
  reversible: boolean;
  requiresManualApproval: boolean;
  impactWarning: string;
  prerequisites: string[];
  expectedOutcome: string;
  verificationSteps: string[];
  executionSupported: boolean;
}

export interface RemediationPlanResponse {
  planId: string;
  findingId: string;
  ruleId: string;
  findingTitle: string;
  findingType: string;
  severity: CloudFindingSeverity;
  status: CloudFindingStatus;
  resourceId: string | null;
  cloudConnectionId: string;
  planTitle: string;
  planSummary: string;
  rootCause: string;
  steps: RemediationStep[];
  prerequisites: string[];
  expectedOutcome: string;
  verificationChecklist: string[];
  safetyLevel: RemediationSafetyLevel;
  priority: RemediationPriority;
  reversible: boolean;
  manualActionRequired: boolean;
  requiresManualApproval: boolean;
  impactWarning: string;
  executionSupported: boolean;
}

export interface RelationshipHop {
  fromResourceId: string;
  toResourceId: string;
  relationshipType: string;
  direction: string;
}

export interface ImpactedResourceItem {
  resourceId: string;
  externalResourceId: string | null;
  resourceName: string | null;
  resourceType: string;
  lifecycleStatus: string;
  distance: number;
  relationshipPath: RelationshipHop[];
}

export interface RemediationImpactResponse {
  findingId: string;
  ruleId: string;
  targetResourceId: string | null;
  cloudConnectionId: string;
  targetResourceName: string | null;
  targetResourceType: string | null;
  targetExternalResourceId: string | null;
  analyzedAt: string;
  maxTraversalDepth: number;
  maxDepthReached: number;
  totalPotentiallyAffectedCount: number;
  directlyAffectedResources: ImpactedResourceItem[];
  indirectlyAffectedResources: ImpactedResourceItem[];
  affectedCountsByType: Record<string, number>;
  impactScope: ImpactLevel;
  classificationReason: string;
  completeness: AnalysisCompleteness;
  truncated: boolean;
  warnings: string[];
  executionSupported: boolean;
}
