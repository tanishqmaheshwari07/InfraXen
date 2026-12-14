import { useMemo, useState } from 'react';
import {
  AlertCircle,
  ChevronDown,
  ChevronRight,
  ExternalLink,
  RefreshCw,
  ShieldAlert,
  ShieldCheck,
} from 'lucide-react';
import { Link } from 'react-router-dom';
import { EvidenceViewer } from '@/components/insights/EvidenceViewer';
import { buildNodeRiskMap } from '@/components/topology/topologyRisk';
import { Badge, Skeleton, type BadgeVariant } from '@/components/ui';
import type { NormalizedApiError } from '@/lib/apiClient';
import { cn } from '@/lib/cn';
import type { CloudFindingResponse, CloudFindingSeverity } from '@/types/findings';

interface ResourceRiskIntelligenceProps {
  resourceId: string;
  cloudConnectionId: string;
  findings?: CloudFindingResponse[];
  openTotalCount?: number;
  acknowledgedTotalCount?: number;
  isPartial?: boolean;
  isLoading: boolean;
  isError: boolean;
  error: unknown;
  onRetry: () => void;
  onInspectFinding: (findingId: string) => void;
}

const SEVERITY_CARD_ACCENT: Record<CloudFindingSeverity, string> = {
  CRITICAL: 'border-l-4 border-l-danger bg-red-50/20',
  HIGH: 'border-l-4 border-l-orange-500',
  MEDIUM: 'border-l-4 border-l-warning',
  LOW: 'border-l-4 border-l-slate-400',
  INFO: 'border-l-4 border-l-accent',
};

function severityBadgeVariant(severity: CloudFindingSeverity): BadgeVariant {
  switch (severity) {
    case 'CRITICAL':
    case 'HIGH':
      return 'danger';
    case 'MEDIUM':
      return 'warning';
    case 'INFO':
      return 'accent';
    case 'LOW':
    default:
      return 'neutral';
  }
}

export function ResourceRiskIntelligence({
  resourceId,
  cloudConnectionId,
  findings,
  openTotalCount,
  acknowledgedTotalCount,
  isPartial = false,
  isLoading,
  isError,
  error,
  onRetry,
  onInspectFinding,
}: ResourceRiskIntelligenceProps) {
  const [expandedEvidenceId, setExpandedEvidenceId] = useState<string | null>(null);

  const summary = useMemo(() => {
    const map = buildNodeRiskMap(findings ?? []);
    return map.get(resourceId) ?? null;
  }, [findings, resourceId]);

  const fetchedOpenCount = useMemo(
    () => (summary?.findings ?? []).filter((f) => f.status === 'OPEN').length,
    [summary],
  );
  const fetchedAcknowledgedCount = useMemo(
    () => (summary?.findings ?? []).filter((f) => f.status === 'ACKNOWLEDGED').length,
    [summary],
  );
  const displayOpenCount = openTotalCount ?? fetchedOpenCount;
  const displayAckCount = acknowledgedTotalCount ?? fetchedAcknowledgedCount;
  const displayTotalCount = displayOpenCount + displayAckCount;

  return (
    <div className="space-y-2" aria-label="Resource Risk Intelligence">
      <div className="flex items-center justify-between">
        <span className="font-mono text-[10px] uppercase tracking-wider text-ink-muted flex items-center gap-1">
          <ShieldAlert className="w-3 h-3" />
          <span>Risk Intelligence</span>
        </span>
        <Link
          to={`/app/insights?resourceId=${encodeURIComponent(resourceId)}&cloudConnectionId=${encodeURIComponent(cloudConnectionId)}`}
          className="font-mono text-[10px] text-accent hover:underline inline-flex items-center gap-1"
        >
          <span>Insights</span>
          <ExternalLink className="w-2.5 h-2.5" />
        </Link>
      </div>

      {isLoading ? (
        <div
          aria-label="Loading resource risk intelligence"
          className="rounded-lg bg-canvas border border-hairline p-3 space-y-2"
        >
          <Skeleton className="h-4 w-32" />
          <Skeleton className="h-12 w-full" />
        </div>
      ) : isError ? (
        <div className="rounded-lg bg-danger-bg border border-danger-border p-3 space-y-2">
          <div className="flex items-start gap-1.5 text-[11px] text-danger">
            <AlertCircle className="w-3.5 h-3.5 shrink-0 mt-0.5" />
            <span>
              {(error as NormalizedApiError | null)?.message ??
                'Unable to load resource risk findings.'}
            </span>
          </div>
          <button
            type="button"
            onClick={onRetry}
            className="inline-flex items-center gap-1 px-2 py-1 rounded bg-surface border border-hairline text-[10.5px] font-mono text-ink cursor-pointer"
          >
            <RefreshCw className="w-3 h-3" />
            <span>Retry Risk</span>
          </button>
        </div>
      ) : !summary ? (
        <div className="rounded-lg bg-canvas border border-hairline p-3 flex items-start gap-2">
          <ShieldCheck className="w-4 h-4 text-success shrink-0 mt-0.5" />
          <div className="space-y-0.5">
            <div className="text-[11.5px] font-medium text-ink">No active findings detected</div>
            <p className="text-[10.5px] text-ink-secondary">
              Resolved findings are excluded from active resource risk.
            </p>
          </div>
        </div>
      ) : (
        <div
          className={cn(
            'rounded-lg bg-canvas border border-hairline p-3 space-y-2.5',
            SEVERITY_CARD_ACCENT[summary.highestSeverity],
          )}
        >
          {/* Summary Header */}
          <div className="flex items-center justify-between gap-2">
            <Badge
              data-testid="inspector-risk-severity"
              variant={severityBadgeVariant(summary.highestSeverity)}
              dot
            >
              {summary.highestSeverity}
            </Badge>
            <div className="flex items-center gap-2 font-mono text-[10px] text-ink-secondary tabular-nums">
              <span data-testid="inspector-open-count">{displayOpenCount} Open</span>
              <span>·</span>
              <span data-testid="inspector-ack-count">{displayAckCount} Ack</span>
            </div>
          </div>

          {isPartial && (
            <div
              role="status"
              data-testid="inspector-partial-notice"
              className="rounded-md bg-warning-bg border border-warning-border px-2.5 py-1.5 text-[10.5px] text-warning leading-snug"
            >
              Showing {summary.findings.length} of {displayTotalCount} active findings. Highest
              severity reflects loaded findings only — view all in Insights.
            </div>
          )}

          <p className="text-[10.5px] text-ink-secondary leading-snug">
            Reflects detected configuration findings, not confirmed exploitation or compromise.
          </p>

          {/* Active Findings */}
          <div className="space-y-2">
            {summary.findings.map((finding) => {
              const isExpanded = expandedEvidenceId === finding.id;
              return (
                <div
                  key={finding.id}
                  className="rounded-md bg-surface border border-border p-2.5 space-y-1.5"
                >
                  <div className="flex items-center justify-between gap-1.5">
                    <div className="flex items-center gap-1.5">
                      <Badge variant={severityBadgeVariant(finding.severity)} dot>
                        {finding.severity}
                      </Badge>
                      <Badge variant={finding.status === 'OPEN' ? 'warning' : 'accent'}>
                        {finding.status}
                      </Badge>
                    </div>
                    <button
                      type="button"
                      onClick={() => onInspectFinding(finding.id)}
                      className="font-mono text-[10px] text-accent hover:underline cursor-pointer"
                    >
                      Inspect
                    </button>
                  </div>

                  <div className="font-mono text-[10px] text-ink-secondary truncate">
                    {finding.ruleId}
                  </div>
                  <div className="text-[11.5px] font-medium text-ink leading-snug">
                    {finding.title}
                  </div>
                  <p className="text-[10.5px] text-ink-secondary leading-relaxed">
                    {finding.description}
                  </p>

                  <div>
                    <button
                      type="button"
                      onClick={() => setExpandedEvidenceId(isExpanded ? null : finding.id)}
                      aria-expanded={isExpanded}
                      className="inline-flex items-center gap-1 font-mono text-[10px] text-ink-secondary hover:text-ink cursor-pointer"
                    >
                      {isExpanded ? (
                        <ChevronDown className="w-3 h-3" />
                      ) : (
                        <ChevronRight className="w-3 h-3" />
                      )}
                      <span>{isExpanded ? 'Hide Evidence' : 'Show Evidence'}</span>
                    </button>

                    {isExpanded && (
                      <div className="mt-2">
                        <EvidenceViewer evidence={finding.evidence} />
                      </div>
                    )}
                  </div>
                </div>
              );
            })}
          </div>
        </div>
      )}
    </div>
  );
}
