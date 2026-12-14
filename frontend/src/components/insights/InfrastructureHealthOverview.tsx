import {
  Activity,
  AlertCircle,
  Clock,
  CloudOff,
  Layers,
  RefreshCw,
} from 'lucide-react';
import { Badge, Button, Card, CardContent, Skeleton, type BadgeVariant } from '@/components/ui';
import type { NormalizedApiError } from '@/lib/apiClient';
import { cn } from '@/lib/cn';
import type { CloudFindingSeverity, CloudFindingStatus } from '@/types/findings';
import type { CloudHealthOverviewResponse } from '@/types/health';
import type { RiskLevel } from '@/types/risk';

interface InfrastructureHealthOverviewProps {
  data?: CloudHealthOverviewResponse;
  isLoading: boolean;
  isError: boolean;
  error: unknown;
  isConnectionScoped: boolean;
  selectedConnectionName?: string | null;
  onRetry: () => void;
  onFilterFindings: (updates: {
    status?: CloudFindingStatus | null;
    severity?: CloudFindingSeverity | null;
  }) => void;
}

const RISK_LEVEL_BADGE: Record<RiskLevel, string> = {
  LOW: 'badge-emerald',
  MODERATE: 'badge-amber',
  HIGH: 'bg-orange-50 text-orange-700 border border-orange-200',
  CRITICAL: 'badge-crimson font-semibold',
};

function syncStatusBadgeVariant(syncStatus: string): BadgeVariant {
  switch (syncStatus) {
    case 'SUCCESS':
      return 'success';
    case 'IN_PROGRESS':
    case 'QUEUED':
      return 'accent';
    case 'PARTIAL_FAILURE':
      return 'warning';
    case 'FAILED':
      return 'danger';
    default:
      return 'neutral';
  }
}

function formatSyncStatus(syncStatus: string | null | undefined): string {
  if (!syncStatus) return 'Unknown';
  return syncStatus
    .toLowerCase()
    .split('_')
    .filter(Boolean)
    .map((part) => part.charAt(0).toUpperCase() + part.slice(1))
    .join(' ');
}

function formatDateTime(iso: string | null | undefined): string {
  if (!iso) return 'Never synced';
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return '—';
  return date.toLocaleString(undefined, {
    month: 'short',
    day: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  });
}

export function InfrastructureHealthOverview({
  data,
  isLoading,
  isError,
  error,
  isConnectionScoped,
  selectedConnectionName,
  onRetry,
  onFilterFindings,
}: InfrastructureHealthOverviewProps) {
  if (isLoading) {
    return (
      <Card aria-label="Loading infrastructure health overview">
        <CardContent className="p-5 space-y-4">
          <div className="flex items-center justify-between gap-4">
            <Skeleton className="h-4 w-52" />
            <Skeleton className="h-5 w-28" />
          </div>
          <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-6 gap-3">
            {Array.from({ length: 6 }).map((_, idx) => (
              <Skeleton key={idx} className="h-16 w-full" />
            ))}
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
              <div className="font-medium">Unable to load infrastructure health overview</div>
              <div className="text-xs text-ink-secondary mt-0.5">
                {(error as NormalizedApiError | null)?.message ??
                  'An unexpected error occurred while aggregating infrastructure health.'}
              </div>
            </div>
          </div>
          <Button
            size="sm"
            variant="secondary"
            onClick={onRetry}
            leftIcon={<RefreshCw className="w-3.5 h-3.5" />}
          >
            Retry Health
          </Button>
        </CardContent>
      </Card>
    );
  }

  if (!data) {
    return null;
  }

  if (data.connectionCount === 0) {
    return (
      <section aria-label="Infrastructure Health Overview">
        <Card>
          <CardContent className="p-6 flex flex-col sm:flex-row sm:items-center justify-between gap-4">
            <div className="flex items-start gap-3">
              <CloudOff className="w-5 h-5 text-ink-muted shrink-0 mt-0.5" />
              <div>
                <div className="text-sm font-semibold text-ink">
                  No cloud connections configured
                </div>
                <p className="text-xs text-ink-secondary mt-0.5">
                  Connect an AWS account and run discovery to populate infrastructure health,
                  resource inventory, and risk posture.
                </p>
              </div>
            </div>
            <Badge variant="neutral">NO CONNECTIONS</Badge>
          </CardContent>
        </Card>
      </section>
    );
  }

  const levelBadgeClass = RISK_LEVEL_BADGE[data.riskLevel] ?? RISK_LEVEL_BADGE.LOW;

  return (
    <section aria-label="Infrastructure Health Overview">
      <Card>
        <CardContent className="p-5 space-y-4">
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div className="flex flex-wrap items-center gap-2">
              <Activity className="w-4 h-4 text-accent shrink-0" />
              <span className="font-mono text-[11px] uppercase tracking-wider text-ink-secondary">
                Infrastructure Health Overview
              </span>
              <span className="text-ink-muted">·</span>
              <span className="font-mono text-[11px] text-ink-secondary">
                {isConnectionScoped
                  ? `Connection: ${selectedConnectionName ?? data.cloudConnectionId}`
                  : `${data.connectionCount} ${data.connectionCount === 1 ? 'connection' : 'connections'}`}
              </span>
            </div>

            <div className="flex flex-wrap items-center gap-2">
              {data.inventoryStale && (
                <Badge variant="warning" dot>
                  Stale Inventory ({data.staleResourcesCount} resources · {data.staleConnectionCount}{' '}
                  {data.staleConnectionCount === 1 ? 'connection' : 'connections'})
                </Badge>
              )}
              <Badge variant={syncStatusBadgeVariant(data.syncStatus)} dot>
                Sync: {formatSyncStatus(data.syncStatus)}
              </Badge>
            </div>
          </div>

          <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-6 gap-3">
            {/* Risk Score & Level */}
            <div className="rounded-lg bg-canvas border border-hairline px-3.5 py-2.5 space-y-1">
              <div className="font-mono text-[10px] uppercase tracking-wider text-ink-secondary">
                Health Risk Score
              </div>
              <div className="flex items-center justify-between gap-2">
                <span
                  data-testid="health-risk-score"
                  className="font-display text-xl font-bold text-ink tabular-nums"
                >
                  {data.riskScore}
                  <span className="font-mono text-[11px] font-normal text-ink-secondary">
                    /100
                  </span>
                </span>
                <span
                  data-testid="health-risk-level"
                  className={cn(
                    'inline-flex items-center px-2 py-0.5 rounded-md font-mono text-[10px] leading-4',
                    levelBadgeClass,
                  )}
                >
                  {data.riskLevel}
                </span>
              </div>
            </div>

            {/* Active Resources */}
            <div className="rounded-lg bg-canvas border border-hairline px-3.5 py-2.5 space-y-1">
              <div className="font-mono text-[10px] uppercase tracking-wider text-ink-secondary flex items-center gap-1">
                <Layers className="w-3 h-3 text-ink-muted" />
                <span>Active Resources</span>
              </div>
              <div
                data-testid="health-active-resources"
                className="font-display text-xl font-bold text-ink tabular-nums"
              >
                {data.activeResourcesCount.toLocaleString()}
              </div>
            </div>

            {/* Open Findings (Clickable) */}
            <button
              type="button"
              onClick={() => onFilterFindings({ status: 'OPEN', severity: null })}
              aria-label="Filter findings by Open status"
              className="text-left rounded-lg bg-canvas border border-hairline hover:border-accent/50 hover:bg-surface px-3.5 py-2.5 space-y-1 transition-colors cursor-pointer"
            >
              <div className="font-mono text-[10px] uppercase tracking-wider text-ink-secondary">
                Open Findings
              </div>
              <div
                data-testid="health-open-findings"
                className="font-display text-xl font-bold text-ink tabular-nums"
              >
                {data.openFindingsCount.toLocaleString()}
              </div>
            </button>

            {/* Critical / High Findings (Clickable pills) */}
            <div className="rounded-lg bg-canvas border border-hairline px-3.5 py-2.5 space-y-1">
              <div className="font-mono text-[10px] uppercase tracking-wider text-ink-secondary">
                Critical / High
              </div>
              <div className="flex items-center gap-2 pt-0.5">
                <button
                  type="button"
                  onClick={() => onFilterFindings({ severity: 'CRITICAL', status: null })}
                  aria-label="Filter findings by Critical severity"
                  className="inline-flex items-center gap-1 px-2 py-0.5 rounded-md badge-crimson font-mono text-[11px] font-semibold hover:opacity-85 cursor-pointer"
                >
                  <span>C:</span>
                  <span data-testid="health-critical-findings">{data.criticalFindingsCount}</span>
                </button>
                <button
                  type="button"
                  onClick={() => onFilterFindings({ severity: 'HIGH', status: null })}
                  aria-label="Filter findings by High severity"
                  className="inline-flex items-center gap-1 px-2 py-0.5 rounded-md bg-orange-50 text-orange-700 border border-orange-200 font-mono text-[11px] font-semibold hover:opacity-85 cursor-pointer"
                >
                  <span>H:</span>
                  <span data-testid="health-high-findings">{data.highFindingsCount}</span>
                </button>
              </div>
            </div>

            {/* Acknowledged Findings (Clickable) */}
            <button
              type="button"
              onClick={() => onFilterFindings({ status: 'ACKNOWLEDGED', severity: null })}
              aria-label="Filter findings by Acknowledged status"
              className="text-left rounded-lg bg-canvas border border-hairline hover:border-accent/50 hover:bg-surface px-3.5 py-2.5 space-y-1 transition-colors cursor-pointer"
            >
              <div className="font-mono text-[10px] uppercase tracking-wider text-ink-secondary">
                Acknowledged
              </div>
              <div
                data-testid="health-acknowledged-findings"
                className="font-display text-xl font-bold text-ink tabular-nums"
              >
                {data.acknowledgedFindingsCount.toLocaleString()}
              </div>
            </button>

            {/* Last Successful Sync */}
            <div className="rounded-lg bg-canvas border border-hairline px-3.5 py-2.5 space-y-1">
              <div className="font-mono text-[10px] uppercase tracking-wider text-ink-secondary flex items-center gap-1">
                <Clock className="w-3 h-3 text-ink-muted" />
                <span>Last Successful Sync</span>
              </div>
              <div
                data-testid="health-last-sync"
                className="font-mono text-xs font-semibold text-ink truncate pt-1"
                title={data.lastSuccessfulSyncAt ?? 'Never synced'}
              >
                {formatDateTime(data.lastSuccessfulSyncAt)}
              </div>
            </div>
          </div>
        </CardContent>
      </Card>
    </section>
  );
}
