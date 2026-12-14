import {
  AlertCircle,
  AlertTriangle,
  ArrowUpRight,
  CheckCircle2,
  Cloud,
  Info,
  RefreshCw,
  ShieldAlert,
  ShieldCheck,
} from 'lucide-react';
import { Badge, Button, Card, CardContent, Skeleton, type BadgeVariant } from '@/components/ui';
import type { NormalizedApiError } from '@/lib/apiClient';
import { cn } from '@/lib/cn';
import type { CloudFindingSeverity, CloudFindingStatus } from '@/types/findings';
import type { CloudRiskScoreResponse, RiskLevel } from '@/types/risk';

interface InfrastructureRiskOverviewProps {
  data?: CloudRiskScoreResponse;
  isLoading: boolean;
  isError: boolean;
  error: unknown;
  isConnectionScoped: boolean;
  selectedConnectionName?: string | null;
  onRetry: () => void;
  onSelectFinding: (findingId: string) => void;
  onSelectConnection: (cloudConnectionId: string) => void;
}

const SEVERITY_ORDER: CloudFindingSeverity[] = ['CRITICAL', 'HIGH', 'MEDIUM', 'LOW', 'INFO'];

const SEVERITY_LABELS: Record<CloudFindingSeverity, string> = {
  CRITICAL: 'Critical',
  HIGH: 'High',
  MEDIUM: 'Medium',
  LOW: 'Low',
  INFO: 'Info',
};

const RISK_LEVEL_CONFIG: Record<
  RiskLevel,
  {
    label: string;
    badgeClass: string;
    dotClass: string;
    barClass: string;
    cardAccentClass: string;
    scoreTextClass: string;
    Icon: typeof ShieldCheck;
  }
> = {
  LOW: {
    label: 'LOW',
    badgeClass: 'badge-emerald',
    dotClass: 'bg-success',
    barClass: 'bg-success',
    cardAccentClass: 'border-l-4 border-l-success',
    scoreTextClass: 'text-ink',
    Icon: ShieldCheck,
  },
  MODERATE: {
    label: 'MODERATE',
    badgeClass: 'badge-amber',
    dotClass: 'bg-warning',
    barClass: 'bg-warning',
    cardAccentClass: 'border-l-4 border-l-warning',
    scoreTextClass: 'text-ink',
    Icon: Info,
  },
  HIGH: {
    label: 'HIGH',
    badgeClass: 'bg-orange-50 text-orange-700 border border-orange-200',
    dotClass: 'bg-orange-600',
    barClass: 'bg-orange-600',
    cardAccentClass: 'border-l-4 border-l-orange-500',
    scoreTextClass: 'text-orange-700',
    Icon: AlertTriangle,
  },
  CRITICAL: {
    label: 'CRITICAL',
    badgeClass: 'badge-crimson font-semibold',
    dotClass: 'bg-danger',
    barClass: 'bg-danger',
    cardAccentClass: 'border-l-4 border-l-danger bg-red-50/20',
    scoreTextClass: 'text-danger',
    Icon: ShieldAlert,
  },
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

function statusBadgeVariant(status: CloudFindingStatus): BadgeVariant {
  switch (status) {
    case 'OPEN':
      return 'warning';
    case 'ACKNOWLEDGED':
      return 'accent';
    case 'RESOLVED':
      return 'success';
    default:
      return 'neutral';
  }
}

function formatPoints(points: number): string {
  return Number.isInteger(points) ? `${points}` : points.toFixed(1);
}

function formatEvaluatedTime(iso: string | null | undefined): string {
  if (!iso) return '—';
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return '—';
  return date.toLocaleString(undefined, {
    month: 'short',
    day: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  });
}

export function InfrastructureRiskOverview({
  data,
  isLoading,
  isError,
  error,
  isConnectionScoped,
  selectedConnectionName,
  onRetry,
  onSelectFinding,
  onSelectConnection,
}: InfrastructureRiskOverviewProps) {
  if (isLoading) {
    return (
      <Card aria-label="Loading risk overview">
        <CardContent className="p-5 space-y-4">
          <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4">
            <div className="space-y-2">
              <Skeleton className="h-4 w-44" />
              <Skeleton className="h-8 w-28" />
            </div>
            <div className="grid grid-cols-2 sm:grid-cols-4 gap-3 w-full sm:w-auto">
              {Array.from({ length: 4 }).map((_, idx) => (
                <Skeleton key={idx} className="h-14 w-24" />
              ))}
            </div>
          </div>
          <Skeleton className="h-2 w-full" />
          <div className="grid grid-cols-1 lg:grid-cols-2 gap-4">
            <Skeleton className="h-28 w-full" />
            <Skeleton className="h-28 w-full" />
          </div>
        </CardContent>
      </Card>
    );
  }

  if (isError) {
    return (
      <Card>
        <CardContent className="p-5 flex flex-col sm:flex-row sm:items-center justify-between gap-4">
          <div className="flex items-start gap-2.5 text-sm text-danger">
            <AlertCircle className="w-4 h-4 shrink-0 mt-0.5" />
            <div>
              <div className="font-medium">Unable to load infrastructure risk score</div>
              <div className="text-xs text-ink-secondary mt-0.5">
                {(error as NormalizedApiError | null)?.message ??
                  'An unexpected error occurred while calculating risk posture.'}
              </div>
            </div>
          </div>
          <Button
            size="sm"
            variant="secondary"
            onClick={onRetry}
            leftIcon={<RefreshCw className="w-3.5 h-3.5" />}
          >
            Retry Risk Score
          </Button>
        </CardContent>
      </Card>
    );
  }

  if (!data) {
    return null;
  }

  const levelCfg = RISK_LEVEL_CONFIG[data.riskLevel] ?? RISK_LEVEL_CONFIG.LOW;
  const LevelIcon = levelCfg.Icon;
  const clampedScore = Math.max(0, Math.min(100, data.score));
  const topDrivers = data.topRiskDrivers.slice(0, 5);
  const showConnections = !isConnectionScoped && data.connectionBreakdown.length > 0;
  const isResolvedOnly = data.activeFindingCount === 0 && data.resolvedFindingCount > 0;

  return (
    <section aria-label="Infrastructure Risk Overview">
      <Card className={cn('overflow-hidden', levelCfg.cardAccentClass)}>
        <CardContent className="p-5 space-y-5">
          {/* Top Row: Score + Level + Finding Status Counts */}
          <div className="flex flex-col lg:flex-row lg:items-center justify-between gap-5">
            <div className="space-y-2 max-w-xl">
              <div className="flex flex-wrap items-center gap-2">
                <span className="font-mono text-[11px] uppercase tracking-wider text-ink-secondary">
                  Infrastructure Risk Overview
                </span>
                <span className="text-ink-muted">·</span>
                <span className="font-mono text-[11px] text-ink-secondary">
                  {isConnectionScoped
                    ? `Connection: ${selectedConnectionName ?? data.cloudConnectionId}`
                    : 'Organization-wide'}
                </span>
              </div>

              <div className="flex flex-wrap items-baseline gap-3">
                <div className="flex items-baseline gap-1.5">
                  <span
                    data-testid="risk-score-value"
                    className={cn(
                      'font-display text-3xl font-bold tracking-tight tabular-nums',
                      levelCfg.scoreTextClass,
                    )}
                  >
                    {clampedScore}
                  </span>
                  <span className="font-mono text-xs text-ink-secondary">/ 100</span>
                </div>

                <span
                  data-testid="risk-level-badge"
                  className={cn(
                    'inline-flex items-center gap-1.5 px-2.5 py-0.5 rounded-md font-mono text-[11px] leading-4',
                    levelCfg.badgeClass,
                  )}
                >
                  <LevelIcon className="w-3.5 h-3.5 shrink-0" />
                  <span>{levelCfg.label} RISK</span>
                </span>

                <span className="font-mono text-[11px] text-ink-secondary tabular-nums">
                  {formatPoints(data.totalWeightedPoints)} weighted pts · Evaluated{' '}
                  {formatEvaluatedTime(data.evaluatedAt)}
                </span>
              </div>

              {/* Score bar */}
              <div
                className="h-1.5 w-full max-w-md rounded-full bg-canvas border border-hairline overflow-hidden"
                role="progressbar"
                aria-label="Infrastructure risk score"
                aria-valuenow={clampedScore}
                aria-valuemin={0}
                aria-valuemax={100}
              >
                <div
                  className={cn('h-full rounded-full transition-all duration-300', levelCfg.barClass)}
                  style={{ width: `${clampedScore}%` }}
                />
              </div>

              <p className="text-[11.5px] text-ink-secondary leading-relaxed">
                Calculated indicator based on detected findings (Open 100%, Acknowledged 50%,
                Resolved 0%), not a guarantee of infrastructure security.
              </p>
            </div>

            {/* Status Counts */}
            <div className="grid grid-cols-2 sm:grid-cols-4 gap-2.5 shrink-0">
              <div className="rounded-lg bg-canvas border border-hairline px-3 py-2.5">
                <div className="font-mono text-[10px] uppercase tracking-wider text-ink-secondary">
                  Active Findings
                </div>
                <div className="font-display text-lg font-bold text-ink tabular-nums mt-0.5">
                  {data.activeFindingCount}
                </div>
              </div>
              <div className="rounded-lg bg-canvas border border-hairline px-3 py-2.5">
                <div className="font-mono text-[10px] uppercase tracking-wider text-ink-secondary">
                  Open
                </div>
                <div className="font-display text-lg font-bold text-ink tabular-nums mt-0.5">
                  {data.openFindingCount}
                </div>
              </div>
              <div className="rounded-lg bg-canvas border border-hairline px-3 py-2.5">
                <div className="font-mono text-[10px] uppercase tracking-wider text-ink-secondary">
                  Acknowledged
                </div>
                <div className="font-display text-lg font-bold text-ink tabular-nums mt-0.5">
                  {data.acknowledgedFindingCount}
                </div>
              </div>
              <div className="rounded-lg bg-canvas border border-hairline px-3 py-2.5">
                <div className="font-mono text-[10px] uppercase tracking-wider text-ink-secondary">
                  Resolved
                </div>
                <div className="font-display text-lg font-bold text-ink tabular-nums mt-0.5">
                  {data.resolvedFindingCount}
                </div>
              </div>
            </div>
          </div>

          {/* Severity Breakdown */}
          <div className="pt-3 border-t border-border flex flex-wrap items-center justify-between gap-3">
            <span className="font-mono text-[11px] uppercase tracking-wider text-ink-secondary">
              Risk Severity Breakdown
            </span>
            <div className="flex flex-wrap items-center gap-2">
              {SEVERITY_ORDER.map((sev) => {
                const entry = data.breakdownBySeverity?.[sev];
                const count = (entry?.openCount ?? 0) + (entry?.acknowledgedCount ?? 0);
                const pts = entry?.effectivePoints ?? 0;
                return (
                  <div
                    key={sev}
                    className="inline-flex items-center gap-1.5 px-2.5 py-1 rounded-md bg-canvas border border-hairline"
                  >
                    <Badge variant={severityBadgeVariant(sev)} dot>
                      {SEVERITY_LABELS[sev]}
                    </Badge>
                    <span className="font-mono text-xs font-semibold text-ink tabular-nums">
                      {count}
                    </span>
                    <span className="font-mono text-[10.5px] text-ink-secondary tabular-nums">
                      ({formatPoints(pts)} pts)
                    </span>
                  </div>
                );
              })}
            </div>
          </div>

          {/* Bottom Grid: Top Risk Drivers + Per-Connection Risk Summaries */}
          <div
            className={cn(
              'grid grid-cols-1 gap-4 pt-3 border-t border-border',
              showConnections && 'lg:grid-cols-12',
            )}
          >
            {/* Top Risk Drivers */}
            <div className={cn('space-y-2.5', showConnections ? 'lg:col-span-7' : 'col-span-1')}>
              <div className="flex items-center justify-between">
                <h3 className="font-mono text-[11px] uppercase tracking-wider text-ink-secondary">
                  Top Risk Drivers {topDrivers.length > 0 ? `(Top ${topDrivers.length})` : ''}
                </h3>
                {topDrivers.length > 0 && (
                  <span className="text-[11px] text-ink-secondary">
                    Select a driver to inspect finding details
                  </span>
                )}
              </div>

              {topDrivers.length === 0 ? (
                <div className="rounded-lg bg-canvas border border-hairline px-4 py-4 flex items-center gap-2.5 text-xs text-ink-secondary">
                  <CheckCircle2 className="w-4 h-4 text-success shrink-0" />
                  <span>
                    {isResolvedOnly
                      ? `All ${data.resolvedFindingCount} detected findings are resolved. Current active risk score is 0.`
                      : 'No active risk drivers detected for this scope.'}
                  </span>
                </div>
              ) : (
                <div className="divide-y divide-border rounded-lg border border-border bg-surface overflow-hidden">
                  {topDrivers.map((driver) => (
                    <button
                      key={driver.findingId}
                      type="button"
                      onClick={() => onSelectFinding(driver.findingId)}
                      aria-label={`Inspect risk driver ${driver.title}`}
                      className="w-full text-left px-3.5 py-2.5 hover:bg-canvas/80 focus:bg-accent-soft/40 focus:outline-none transition-colors flex items-center justify-between gap-3 cursor-pointer"
                    >
                      <div className="min-w-0 flex-1 space-y-1">
                        <div className="flex flex-wrap items-center gap-1.5">
                          <Badge variant={severityBadgeVariant(driver.severity)} dot>
                            {driver.severity}
                          </Badge>
                          <Badge variant={statusBadgeVariant(driver.status)}>
                            {driver.status}
                          </Badge>
                          <span className="font-mono text-[10.5px] text-ink-secondary truncate">
                            {driver.ruleId}
                          </span>
                        </div>
                        <div className="text-xs font-medium text-ink truncate" title={driver.title}>
                          {driver.title}
                        </div>
                      </div>

                      <div className="flex items-center gap-2 shrink-0">
                        <span className="font-mono text-[11px] font-semibold text-ink tabular-nums">
                          {formatPoints(driver.effectivePoints)} pts
                        </span>
                        <ArrowUpRight className="w-3.5 h-3.5 text-ink-muted" />
                      </div>
                    </button>
                  ))}
                </div>
              )}
            </div>

            {/* Per-Connection Risk Summaries (Organization-wide only) */}
            {showConnections && (
              <div className="lg:col-span-5 space-y-2.5">
                <div className="flex items-center justify-between">
                  <h3 className="font-mono text-[11px] uppercase tracking-wider text-ink-secondary">
                    Risk by Cloud Connection
                  </h3>
                  <span className="text-[11px] text-ink-secondary">Click to filter</span>
                </div>

                <div className="divide-y divide-border rounded-lg border border-border bg-surface overflow-hidden">
                  {data.connectionBreakdown.map((conn) => {
                    const connCfg = RISK_LEVEL_CONFIG[conn.riskLevel] ?? RISK_LEVEL_CONFIG.LOW;
                    return (
                      <button
                        key={conn.cloudConnectionId}
                        type="button"
                        onClick={() => onSelectConnection(conn.cloudConnectionId)}
                        aria-label={`Filter risk and findings by connection ${conn.connectionName}`}
                        className="w-full text-left px-3.5 py-2.5 hover:bg-canvas/80 focus:bg-accent-soft/40 focus:outline-none transition-colors flex items-center justify-between gap-3 cursor-pointer"
                      >
                        <div className="min-w-0 flex items-center gap-2">
                          <Cloud className="w-3.5 h-3.5 text-ink-muted shrink-0" />
                          <div className="min-w-0">
                            <div
                              className="text-xs font-medium text-ink truncate"
                              title={conn.connectionName}
                            >
                              {conn.connectionName}
                            </div>
                            <div className="font-mono text-[10.5px] text-ink-secondary tabular-nums">
                              {conn.activeFindingCount} active{' '}
                              {conn.activeFindingCount === 1 ? 'finding' : 'findings'}
                            </div>
                          </div>
                        </div>

                        <div className="flex items-center gap-2 shrink-0">
                          <span className="font-display text-sm font-bold text-ink tabular-nums">
                            {conn.score}
                          </span>
                          <span
                            className={cn(
                              'inline-flex items-center px-2 py-0.5 rounded-md font-mono text-[10.5px] leading-4',
                              connCfg.badgeClass,
                            )}
                          >
                            {connCfg.label}
                          </span>
                        </div>
                      </button>
                    );
                  })}
                </div>
              </div>
            )}
          </div>
        </CardContent>
      </Card>
    </section>
  );
}
