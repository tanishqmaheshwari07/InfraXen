import {
  AlertCircle,
  AlertTriangle,
  CheckCircle2,
  ClipboardList,
  ExternalLink,
  GitBranch,
  Info,
  RefreshCw,
  ShieldAlert,
  Wrench,
} from 'lucide-react';
import { Link } from 'react-router-dom';
import { ActionPlanningWorkspace } from '@/components/insights/ActionPlanningWorkspace';
import { Badge, Button, Skeleton, type BadgeVariant } from '@/components/ui';
import {
  useFindingRemediation,
  useFindingRemediationImpact,
  useFindingRemediationPlan,
} from '@/hooks/useRemediation';
import type { NormalizedApiError } from '@/lib/apiClient';
import { cn } from '@/lib/cn';
import type { CloudConnectionSummary } from '@/services/dashboardService';
import type { CloudFindingResponse } from '@/types/findings';
import type {
  AnalysisCompleteness,
  ImpactLevel,
  ImpactedResourceItem,
  RemediationPriority,
  RemediationSafetyLevel,
  RemediationStepType,
} from '@/types/remediation';

interface RemediationWorkspaceProps {
  organizationId: string | null;
  finding: CloudFindingResponse;
  connection?: CloudConnectionSummary;
  enabled: boolean;
  onViewResource: (resourceId: string, cloudConnectionId: string) => void;
  onCloseDrawer: () => void;
}

function priorityVariant(priority: RemediationPriority): BadgeVariant {
  switch (priority) {
    case 'IMMEDIATE':
    case 'HIGH':
      return 'danger';
    case 'MEDIUM':
      return 'warning';
    case 'LOW':
    default:
      return 'neutral';
  }
}

function safetyVariant(safety: RemediationSafetyLevel): BadgeVariant {
  switch (safety) {
    case 'HIGH_IMPACT':
      return 'danger';
    case 'LOW_IMPACT':
      return 'warning';
    case 'INVESTIGATION_ONLY':
    default:
      return 'accent';
  }
}

function stepTypeVariant(stepType: RemediationStepType): BadgeVariant {
  switch (stepType) {
    case 'INVESTIGATION':
      return 'accent';
    case 'PREREQUISITE':
      return 'warning';
    case 'CORRECTIVE_ACTION':
      return 'danger';
    case 'VERIFICATION':
      return 'success';
    default:
      return 'neutral';
  }
}

function impactLevelVariant(level: ImpactLevel): BadgeVariant {
  switch (level) {
    case 'HIGH':
      return 'danger';
    case 'MODERATE':
      return 'warning';
    case 'LOW':
      return 'success';
    case 'UNKNOWN':
    default:
      return 'neutral';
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
      return 'neutral';
  }
}

function ImpactedResourceList({
  title,
  items,
  emptyLabel,
}: {
  title: string;
  items: ImpactedResourceItem[];
  emptyLabel: string;
}) {
  return (
    <div className="space-y-1.5">
      <div className="font-mono text-[10.5px] uppercase tracking-wider text-ink-secondary">
        {title} ({items.length})
      </div>
      {items.length === 0 ? (
        <div className="rounded-lg bg-surface border border-border px-3 py-2 text-xs text-ink-secondary">
          {emptyLabel}
        </div>
      ) : (
        <div className="space-y-2">
          {items.map((item) => (
            <div
              key={item.resourceId}
              className="rounded-lg bg-surface border border-border p-3 space-y-1.5"
            >
              <div className="flex flex-wrap items-center justify-between gap-2">
                <div className="min-w-0">
                  <div className="text-xs font-medium text-ink truncate">
                    {item.resourceName || item.externalResourceId || item.resourceId}
                  </div>
                  <div className="font-mono text-[10.5px] text-ink-secondary">
                    {item.resourceType} · {item.externalResourceId ?? item.resourceId}
                  </div>
                </div>
                <div className="flex items-center gap-1.5">
                  <Badge variant="neutral">{item.lifecycleStatus}</Badge>
                  <Badge variant="accent">Hop {item.distance}</Badge>
                </div>
              </div>
              {item.relationshipPath.length > 0 && (
                <div className="flex flex-wrap items-center gap-1 pt-1 text-[10.5px] font-mono text-ink-secondary">
                  {item.relationshipPath.map((hop, idx) => (
                    <span
                      key={`${hop.fromResourceId}-${hop.toResourceId}-${idx}`}
                      className="inline-flex items-center gap-1 px-1.5 py-0.5 rounded bg-canvas border border-hairline"
                    >
                      <span>{hop.relationshipType}</span>
                      <span className="text-ink-muted">({hop.direction})</span>
                    </span>
                  ))}
                </div>
              )}
            </div>
          ))}
        </div>
      )}
    </div>
  );
}

export function RemediationWorkspace({
  organizationId,
  finding,
  connection,
  enabled,
  onViewResource,
  onCloseDrawer,
}: RemediationWorkspaceProps) {
  const remediationQuery = useFindingRemediation(organizationId, finding.id, enabled);
  const planQuery = useFindingRemediationPlan(organizationId, finding.id, enabled);
  const impactQuery = useFindingRemediationImpact(organizationId, finding.id, 2, enabled);

  const rec = remediationQuery.data;
  const plan = planQuery.data;
  const impact = impactQuery.data;

  return (
    <div className="space-y-4" aria-label="Remediation Workspace">
      {/* Explicit Read-Only / Non-Executable Safety Notice */}
      <div
        role="note"
        className="rounded-xl border border-border bg-canvas px-3.5 py-2.5 flex items-start gap-2.5 text-xs text-ink-secondary"
      >
        <Info className="w-4 h-4 text-accent shrink-0 mt-0.5" />
        <div>
          <span className="font-semibold text-ink">
            Manual Guidance Only — Execution Not Supported.
          </span>{' '}
          InfraXen does not execute AWS changes or apply remediations automatically. Review all
          prerequisites, warnings, and impact estimates before making manual changes in AWS or IaC.
        </div>
      </div>

      {/* Finding Context */}
      <div className="rounded-xl bg-canvas border border-border p-4 space-y-2.5">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <span className="font-mono text-[10.5px] uppercase tracking-wider text-ink-secondary">
            Target Finding Context
          </span>
          <span className="font-mono text-[11px] text-ink-muted">{finding.ruleId}</span>
        </div>
        <div className="text-xs font-medium text-ink">{finding.title}</div>
        <div className="text-[11px] text-ink-secondary">
          Connection:{' '}
          <span className="font-mono text-ink">
            {connection
              ? `${connection.connectionName} (${connection.region})`
              : finding.cloudConnectionId}
          </span>
        </div>
        {finding.resourceId ? (
          <div className="flex flex-wrap items-center gap-2 pt-1">
            <Link
              to={`/app/topology?resourceId=${encodeURIComponent(finding.resourceId)}&cloudConnectionId=${encodeURIComponent(finding.cloudConnectionId)}`}
              onClick={onCloseDrawer}
              className="inline-flex items-center gap-1.5 px-2.5 py-1.5 rounded-lg bg-surface border border-border hover:bg-subtle text-xs font-medium text-ink transition-colors"
            >
              <span>View in Topology</span>
              <ExternalLink className="w-3.5 h-3.5" />
            </Link>
            <Button
              size="sm"
              variant="secondary"
              onClick={() => onViewResource(finding.resourceId!, finding.cloudConnectionId)}
              rightIcon={<ExternalLink className="w-3.5 h-3.5" />}
            >
              View Resource
            </Button>
          </div>
        ) : (
          <div className="text-[11px] text-ink-secondary">
            Connection-scoped finding — no single target resource is attached.
          </div>
        )}
      </div>

      {/* Recommendation Section */}
      <div className="rounded-xl bg-canvas border border-border p-4 space-y-3">
        <div className="flex items-center justify-between gap-2">
          <div className="flex items-center gap-2">
            <Wrench className="w-4 h-4 text-accent shrink-0" />
            <h3 className="font-mono text-[11px] uppercase tracking-wider text-ink-secondary">
              Recommendation
            </h3>
          </div>
          {rec && (
            <div className="flex flex-wrap items-center gap-1.5">
              <Badge variant={priorityVariant(rec.priority)}>Priority: {rec.priority}</Badge>
              <Badge variant={safetyVariant(rec.safetyLevel)}>{rec.safetyLevel}</Badge>
            </div>
          )}
        </div>

        {remediationQuery.isLoading ? (
          <div className="space-y-2" aria-label="Loading remediation recommendation">
            <Skeleton className="h-4 w-3/4" />
            <Skeleton className="h-14 w-full" />
          </div>
        ) : remediationQuery.isError ? (
          <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3 text-xs text-danger">
            <div className="flex items-start gap-2">
              <AlertCircle className="w-4 h-4 shrink-0 mt-0.5" />
              <span>
                {(remediationQuery.error as unknown as NormalizedApiError | null)?.message ??
                  'Unable to load remediation recommendation.'}
              </span>
            </div>
            <Button
              size="sm"
              variant="secondary"
              onClick={() => void remediationQuery.refetch()}
              leftIcon={<RefreshCw className="w-3.5 h-3.5" />}
            >
              Retry Recommendation
            </Button>
          </div>
        ) : rec ? (
          <div className="space-y-3 text-xs">
            <div className="rounded-lg border border-warning-border bg-warning-bg/70 px-3 py-2 text-warning flex items-start gap-2">
              <AlertTriangle className="w-4 h-4 shrink-0 mt-0.5" />
              <div>
                <span className="font-semibold">Impact Warning: </span>
                <span>{rec.impactWarning}</span>
              </div>
            </div>

            <div className="space-y-1">
              <div className="font-mono text-[10.5px] uppercase tracking-wider text-ink-secondary">
                Root Cause
              </div>
              <p className="text-ink leading-relaxed">{rec.rootCause}</p>
            </div>

            <div className="space-y-1">
              <div className="font-mono text-[10.5px] uppercase tracking-wider text-ink-secondary">
                Why It Matters
              </div>
              <p className="text-ink-secondary leading-relaxed">{rec.whyItMatters}</p>
            </div>

            <div className="space-y-1">
              <div className="font-mono text-[10.5px] uppercase tracking-wider text-ink-secondary">
                Recommended Approach
              </div>
              <p className="text-ink leading-relaxed">{rec.recommendedAction}</p>
            </div>

            <div className="flex flex-wrap items-center gap-2 pt-1 font-mono text-[11px] text-ink-secondary">
              <Badge variant="neutral">
                Reversible: {rec.reversible ? 'Yes' : 'No'}
              </Badge>
              <Badge variant="neutral">
                Manual Approval: {rec.requiresManualApproval ? 'Required' : 'Not Required'}
              </Badge>
              <Badge variant="neutral">
                Execution Supported: {rec.executionSupported ? 'Yes' : 'No'}
              </Badge>
            </div>
          </div>
        ) : null}
      </div>

      {/* Ordered Remediation Plan */}
      <div className="rounded-xl bg-canvas border border-border p-4 space-y-3">
        <div className="flex items-center justify-between gap-2">
          <div className="flex items-center gap-2">
            <ClipboardList className="w-4 h-4 text-accent shrink-0" />
            <h3 className="font-mono text-[11px] uppercase tracking-wider text-ink-secondary">
              Ordered Remediation Plan
            </h3>
          </div>
          {plan && (
            <Badge variant="neutral">{(plan.steps ?? []).length} steps</Badge>
          )}
        </div>

        {planQuery.isLoading ? (
          <div className="space-y-2" aria-label="Loading remediation plan">
            <Skeleton className="h-16 w-full" />
            <Skeleton className="h-16 w-full" />
          </div>
        ) : planQuery.isError ? (
          <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3 text-xs text-danger">
            <div className="flex items-start gap-2">
              <AlertCircle className="w-4 h-4 shrink-0 mt-0.5" />
              <span>
                {(planQuery.error as unknown as NormalizedApiError | null)?.message ??
                  'Unable to load ordered remediation plan.'}
              </span>
            </div>
            <Button
              size="sm"
              variant="secondary"
              onClick={() => void planQuery.refetch()}
              leftIcon={<RefreshCw className="w-3.5 h-3.5" />}
            >
              Retry Plan
            </Button>
          </div>
        ) : plan ? (
          <div className="space-y-3 text-xs">
            <div className="space-y-2">
              {(plan.steps ?? []).map((step) => (
                <div
                  key={step.order}
                  className="rounded-lg bg-surface border border-border p-3 space-y-1.5"
                >
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <div className="flex items-center gap-2">
                      <span className="inline-flex items-center justify-center w-5 h-5 rounded-full bg-canvas border border-border font-mono text-[11px] font-semibold text-ink">
                        {step.order}
                      </span>
                      <span className="font-semibold text-ink">{step.title}</span>
                    </div>
                    <div className="flex flex-wrap items-center gap-1.5">
                      <Badge variant={stepTypeVariant(step.stepType)}>{step.stepType}</Badge>
                      {step.manualActionRequired && (
                        <Badge variant="warning">Manual AWS/IaC Step</Badge>
                      )}
                    </div>
                  </div>
                  <p className="text-ink-secondary leading-relaxed pl-7">{step.detail}</p>
                </div>
              ))}
            </div>

            {(plan.prerequisites ?? []).length > 0 && (
              <div className="space-y-1">
                <div className="font-mono text-[10.5px] uppercase tracking-wider text-ink-secondary">
                  Prerequisites
                </div>
                <ul className="list-disc pl-5 space-y-1 text-ink-secondary">
                  {(plan.prerequisites ?? []).map((prereq, idx) => (
                    <li key={idx}>{prereq}</li>
                  ))}
                </ul>
              </div>
            )}

            <div className="space-y-1">
              <div className="font-mono text-[10.5px] uppercase tracking-wider text-ink-secondary">
                Expected Outcome
              </div>
              <p className="text-ink leading-relaxed">{plan.expectedOutcome}</p>
            </div>

            {(plan.verificationChecklist ?? []).length > 0 && (
              <div className="space-y-1">
                <div className="font-mono text-[10.5px] uppercase tracking-wider text-ink-secondary">
                  Verification Checklist
                </div>
                <ul className="space-y-1 text-ink-secondary">
                  {(plan.verificationChecklist ?? []).map((item, idx) => (
                    <li key={idx} className="flex items-start gap-1.5">
                      <CheckCircle2 className="w-3.5 h-3.5 text-success shrink-0 mt-0.5" />
                      <span>{item}</span>
                    </li>
                  ))}
                </ul>
              </div>
            )}
          </div>
        ) : null}
      </div>

      {/* Change Impact Analysis */}
      <div className="rounded-xl bg-canvas border border-border p-4 space-y-3">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div className="flex items-center gap-2">
            <GitBranch className="w-4 h-4 text-accent shrink-0" />
            <h3 className="font-mono text-[11px] uppercase tracking-wider text-ink-secondary">
              Change Impact Analysis (Estimate)
            </h3>
          </div>
          {impact && (
            <div className="flex flex-wrap items-center gap-1.5">
              <Badge variant={impactLevelVariant(impact.impactScope)}>
                Impact: {impact.impactScope}
              </Badge>
              <Badge variant={completenessVariant(impact.completeness)}>
                {impact.completeness}
              </Badge>
            </div>
          )}
        </div>

        {impactQuery.isLoading ? (
          <div className="space-y-2" aria-label="Loading change impact analysis">
            <Skeleton className="h-12 w-full" />
            <Skeleton className="h-20 w-full" />
          </div>
        ) : impactQuery.isError ? (
          <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3 text-xs text-danger">
            <div className="flex items-start gap-2">
              <AlertCircle className="w-4 h-4 shrink-0 mt-0.5" />
              <span>
                {(impactQuery.error as unknown as NormalizedApiError | null)?.message ??
                  'Unable to load change impact analysis.'}
              </span>
            </div>
            <Button
              size="sm"
              variant="secondary"
              onClick={() => void impactQuery.refetch()}
              leftIcon={<RefreshCw className="w-3.5 h-3.5" />}
            >
              Retry Impact
            </Button>
          </div>
        ) : impact ? (
          <div className="space-y-3 text-xs">
            <p className="text-ink leading-relaxed">{impact.classificationReason}</p>

            <div className="flex flex-wrap items-center gap-2 font-mono text-[11px] text-ink-secondary">
              <Badge variant="neutral">
                Potentially Affected: {impact.totalPotentiallyAffectedCount}
              </Badge>
              <Badge variant="neutral">
                Depth: {impact.maxDepthReached} / {impact.maxTraversalDepth}
              </Badge>
              {impact.truncated && <Badge variant="warning">Truncated at safety cap</Badge>}
            </div>

            {Object.keys(impact.affectedCountsByType ?? {}).length > 0 && (
              <div className="flex flex-wrap gap-1.5">
                {Object.entries(impact.affectedCountsByType ?? {}).map(([type, count]) => (
                  <span
                    key={type}
                    className="px-2 py-0.5 rounded bg-surface border border-border font-mono text-[10.5px] text-ink-secondary"
                  >
                    {type}: {count}
                  </span>
                ))}
              </div>
            )}

            {(impact.warnings ?? []).length > 0 && (
              <div
                className={cn(
                  'rounded-lg border px-3 py-2 space-y-1',
                  impact.impactScope === 'HIGH' ||
                    impact.impactScope === 'UNKNOWN' ||
                    impact.completeness !== 'COMPLETE' ||
                    impact.truncated
                    ? 'border-warning-border bg-warning-bg/70 text-warning'
                    : 'border-border bg-surface text-ink-secondary',
                )}
              >
                <div className="flex items-center gap-1.5 font-semibold">
                  <ShieldAlert className="w-3.5 h-3.5 shrink-0" />
                  <span>Analysis Warnings &amp; Limitations</span>
                </div>
                <ul className="list-disc pl-5 space-y-0.5 text-[11px]">
                  {(impact.warnings ?? []).map((w, idx) => (
                    <li key={idx}>{w}</li>
                  ))}
                </ul>
              </div>
            )}

            <ImpactedResourceList
              title="Directly Potentially Affected (1-Hop)"
              items={impact.directlyAffectedResources ?? []}
              emptyLabel="No directly connected resources found in persisted graph."
            />

            <ImpactedResourceList
              title="Indirectly Potentially Affected (Multi-Hop)"
              items={impact.indirectlyAffectedResources ?? []}
              emptyLabel="No indirectly connected resources found within traversal depth."
            />
          </div>
        ) : null}
      </div>

      {/* Safe Action-Planning Workspace */}
      <ActionPlanningWorkspace
        organizationId={organizationId}
        finding={finding}
        targetResourceType={impact?.targetResourceType ?? null}
      />
    </div>
  );
}
