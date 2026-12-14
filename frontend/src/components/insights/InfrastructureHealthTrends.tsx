import { AlertCircle, History, Info, RefreshCw, TrendingUp } from 'lucide-react';
import { Badge, Button, Card, CardContent, Skeleton } from '@/components/ui';
import type { NormalizedApiError } from '@/lib/apiClient';
import { cn } from '@/lib/cn';
import type {
  CloudHealthTrendPoint,
  CloudHealthTrendsResponse,
  HealthTrendRange,
} from '@/types/health';
import type { RiskLevel } from '@/types/risk';

interface InfrastructureHealthTrendsProps {
  data?: CloudHealthTrendsResponse;
  isLoading: boolean;
  isError: boolean;
  error: unknown;
  range: HealthTrendRange;
  onRangeChange: (range: HealthTrendRange) => void;
  onRetry: () => void;
  isConnectionScoped: boolean;
  selectedConnectionName?: string | null;
}

const RANGE_OPTIONS: Array<{ value: HealthTrendRange; label: string }> = [
  { value: '7d', label: '7D' },
  { value: '30d', label: '30D' },
  { value: '90d', label: '90D' },
  { value: 'all', label: 'All' },
];

const RISK_LEVEL_BADGE: Record<RiskLevel, string> = {
  LOW: 'badge-emerald',
  MODERATE: 'badge-amber',
  HIGH: 'bg-orange-50 text-orange-700 border border-orange-200',
  CRITICAL: 'badge-crimson font-semibold',
};

function formatDateTime(iso: string | null | undefined): string {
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

function formatDateShort(iso: string | null | undefined): string {
  if (!iso) return '—';
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return '—';
  return date.toLocaleDateString(undefined, {
    month: 'short',
    day: 'numeric',
  });
}

function TrendSparkline({
  values,
  maxValue,
  strokeColor,
  fillColor,
  label,
}: {
  values: number[];
  maxValue?: number;
  strokeColor: string;
  fillColor: string;
  label: string;
}) {
  if (values.length < 2) return null;

  const width = 260;
  const height = 56;
  const padX = 6;
  const padY = 6;
  const innerW = width - padX * 2;
  const innerH = height - padY * 2;

  const computedMax = maxValue ?? Math.max(...values, 1);
  const safeMax = computedMax > 0 ? computedMax : 1;

  const coords = values.map((val, idx) => {
    const x = padX + (idx / (values.length - 1)) * innerW;
    const clamped = Math.max(0, Math.min(val, safeMax));
    const y = padY + innerH - (clamped / safeMax) * innerH;
    return { x, y };
  });

  const linePoints = coords.map((c) => `${c.x.toFixed(1)},${c.y.toFixed(1)}`).join(' ');
  const areaPoints = [
    `${coords[0].x.toFixed(1)},${(padY + innerH).toFixed(1)}`,
    linePoints,
    `${coords[coords.length - 1].x.toFixed(1)},${(padY + innerH).toFixed(1)}`,
  ].join(' ');

  return (
    <svg
      viewBox={`0 0 ${width} ${height}`}
      className="w-full h-14 overflow-visible"
      role="img"
      aria-label={label}
    >
      <polygon points={areaPoints} fill={fillColor} />
      <polyline
        fill="none"
        stroke={strokeColor}
        strokeWidth="2"
        strokeLinecap="round"
        strokeLinejoin="round"
        points={linePoints}
      />
      {coords.map((c, idx) => (
        <circle
          key={idx}
          cx={c.x}
          cy={c.y}
          r={idx === coords.length - 1 ? 3 : 2}
          fill={strokeColor}
        />
      ))}
    </svg>
  );
}

export function InfrastructureHealthTrends({
  data,
  isLoading,
  isError,
  error,
  range,
  onRangeChange,
  onRetry,
  isConnectionScoped,
  selectedConnectionName,
}: InfrastructureHealthTrendsProps) {
  const headerControls = (
    <div className="flex flex-wrap items-center justify-between gap-3">
      <div className="flex flex-wrap items-center gap-2">
        <TrendingUp className="w-4 h-4 text-accent shrink-0" />
        <span className="font-mono text-[11px] uppercase tracking-wider text-ink-secondary">
          Infrastructure Health Trends
        </span>
        <span className="text-ink-muted">·</span>
        <span className="font-mono text-[11px] text-ink-secondary">
          {isConnectionScoped
            ? `Connection: ${selectedConnectionName ?? data?.cloudConnectionId ?? 'Selected'}`
            : 'Organization-wide'}
        </span>
      </div>

      <div className="flex items-center gap-1" role="group" aria-label="Health trend time range">
        {RANGE_OPTIONS.map((opt) => (
          <button
            key={opt.value}
            type="button"
            onClick={() => onRangeChange(opt.value)}
            aria-pressed={range === opt.value}
            className={cn(
              'px-2.5 py-1 rounded text-[11px] font-mono transition-colors border',
              range === opt.value
                ? 'bg-accent text-white border-accent font-medium'
                : 'bg-surface text-ink-secondary border-border hover:bg-surface-secondary hover:text-ink',
            )}
          >
            {opt.label}
          </button>
        ))}
      </div>
    </div>
  );

  if (isLoading) {
    return (
      <Card aria-label="Loading infrastructure health trends">
        <CardContent className="p-5 space-y-4">
          {headerControls}
          <div className="grid grid-cols-1 md:grid-cols-2 gap-3">
            <Skeleton className="h-24 w-full" />
            <Skeleton className="h-24 w-full" />
          </div>
          <Skeleton className="h-28 w-full" />
        </CardContent>
      </Card>
    );
  }

  if (isError) {
    return (
      <section aria-label="Infrastructure Health Trends">
        <Card>
          <CardContent className="p-5 space-y-3">
            {headerControls}
            <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4 pt-1">
              <div className="flex items-start gap-2.5 text-sm text-danger">
                <AlertCircle className="w-4 h-4 shrink-0 mt-0.5" />
                <div>
                  <div className="font-medium">Unable to load infrastructure health trends</div>
                  <div className="text-xs text-ink-secondary mt-0.5">
                    {(error as NormalizedApiError | null)?.message ??
                      'An unexpected error occurred while loading historical sync checkpoints.'}
                  </div>
                </div>
              </div>
              <Button
                size="sm"
                variant="secondary"
                onClick={onRetry}
                leftIcon={<RefreshCw className="w-3.5 h-3.5" />}
              >
                Retry Trends
              </Button>
            </div>
          </CardContent>
        </Card>
      </section>
    );
  }

  if (!data) {
    return null;
  }

  const points = data.points ?? [];
  const latestPoint: CloudHealthTrendPoint | undefined = points[points.length - 1];
  const firstPoint: CloudHealthTrendPoint | undefined = points[0];
  const reverseChronological = [...points].reverse();

  return (
    <section aria-label="Infrastructure Health Trends">
      <Card>
        <CardContent className="p-5 space-y-4">
          {headerControls}

          <div className="flex flex-wrap items-center justify-between gap-2 text-xs text-ink-secondary">
            <div className="flex flex-wrap items-center gap-2">
              <Badge variant="neutral">
                {data.checkpointCount} {data.checkpointCount === 1 ? 'checkpoint' : 'checkpoints'}
              </Badge>
              <span className="font-mono text-[11px] text-ink-muted">
                Source: Successful sync snapshots
              </span>
            </div>
            {data.from ? (
              <span className="font-mono text-[11px] text-ink-muted">
                Window: {formatDateShort(data.from)} – {formatDateShort(data.to)}
              </span>
            ) : (
              <span className="font-mono text-[11px] text-ink-muted">Window: All recorded syncs</span>
            )}
          </div>

          {points.length === 0 ? (
            <div className="rounded-lg border border-border bg-surface-secondary/50 p-4 flex items-start gap-3">
              <History className="w-4 h-4 text-ink-muted shrink-0 mt-0.5" />
              <div>
                <div className="text-sm font-medium text-ink">
                  No historical sync checkpoints in this range
                </div>
                <p className="text-xs text-ink-secondary mt-0.5">
                  Health trend checkpoints are recorded after each successful cloud discovery sync.
                  Failed or in-progress syncs are excluded.
                </p>
              </div>
            </div>
          ) : (
            <>
              {points.length === 1 && (
                <div className="rounded-lg border border-border bg-surface-secondary/60 px-3.5 py-2.5 flex items-start gap-2.5 text-xs text-ink-secondary">
                  <Info className="w-4 h-4 text-accent shrink-0 mt-0.5" />
                  <span>
                    Only 1 successful sync checkpoint is recorded in this window. Run additional
                    discovery syncs to build a multi-point trend line.
                  </span>
                </div>
              )}

              {data.scopeNote && (
                <div className="rounded-lg border border-amber-200 bg-amber-50/70 px-3.5 py-2.5 flex items-start gap-2.5 text-xs text-amber-900">
                  <Info className="w-4 h-4 text-amber-600 shrink-0 mt-0.5" />
                  <span>{data.scopeNote}</span>
                </div>
              )}

              {points.length >= 2 && (
                <div className="grid grid-cols-1 md:grid-cols-2 gap-3">
                  <div className="rounded-lg border border-border bg-surface p-3.5 space-y-2">
                    <div className="flex items-center justify-between gap-2">
                      <span className="font-mono text-[11px] uppercase tracking-wider text-ink-secondary">
                        Active Findings Over Time
                      </span>
                      <span className="font-mono text-xs font-semibold text-ink">
                        {firstPoint.activeFindingsCount} → {latestPoint.activeFindingsCount}
                      </span>
                    </div>
                    <TrendSparkline
                      values={points.map((p) => p.activeFindingsCount)}
                      strokeColor="#2563EB"
                      fillColor="rgba(37, 99, 235, 0.10)"
                      label="Active findings trend across successful syncs"
                    />
                  </div>

                  <div className="rounded-lg border border-border bg-surface p-3.5 space-y-2">
                    <div className="flex items-center justify-between gap-2">
                      <span className="font-mono text-[11px] uppercase tracking-wider text-ink-secondary">
                        Risk Score Over Time
                      </span>
                      {data.riskScoreAvailable &&
                      firstPoint.riskScore !== null &&
                      latestPoint.riskScore !== null ? (
                        <span className="font-mono text-xs font-semibold text-ink">
                          {firstPoint.riskScore} → {latestPoint.riskScore}
                        </span>
                      ) : (
                        <span className="font-mono text-[11px] text-ink-muted">
                          Select single connection
                        </span>
                      )}
                    </div>
                    {data.riskScoreAvailable &&
                    points.every((p) => p.riskScore !== null) ? (
                      <TrendSparkline
                        values={points.map((p) => p.riskScore ?? 0)}
                        maxValue={100}
                        strokeColor="#D97706"
                        fillColor="rgba(217, 119, 6, 0.10)"
                        label="Risk score trend across successful syncs"
                      />
                    ) : (
                      <div className="h-14 flex items-center text-xs text-ink-secondary">
                        Exact historical risk score is shown when scoped to a single cloud
                        connection.
                      </div>
                    )}
                  </div>
                </div>
              )}

              <div className="overflow-x-auto rounded-lg border border-border">
                <table className="w-full text-left border-collapse text-xs">
                  <thead>
                    <tr className="border-b border-border bg-surface-secondary/70 font-mono text-[11px] uppercase tracking-wider text-ink-secondary">
                      <th className="py-2 px-3 font-medium">Checkpoint</th>
                      <th className="py-2 px-3 font-medium">Risk Score</th>
                      <th className="py-2 px-3 font-medium">Active Findings</th>
                      <th className="py-2 px-3 font-medium">Severity (C/H/M/L)</th>
                      <th className="py-2 px-3 font-medium text-right">Resources</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-border bg-surface">
                    {reverseChronological.map((pt, idx) => {
                      const levelClass = pt.riskLevel
                        ? (RISK_LEVEL_BADGE[pt.riskLevel] ?? RISK_LEVEL_BADGE.LOW)
                        : '';
                      return (
                        <tr key={pt.syncRunId ?? `${pt.recordedAt}-${idx}`}>
                          <td className="py-2 px-3 font-mono text-ink whitespace-nowrap">
                            {formatDateTime(pt.recordedAt)}
                          </td>
                          <td className="py-2 px-3 whitespace-nowrap">
                            {data.riskScoreAvailable && pt.riskScore !== null ? (
                              <div className="inline-flex items-center gap-1.5">
                                <span className="font-mono font-semibold text-ink">
                                  {pt.riskScore}
                                </span>
                                {pt.riskLevel && (
                                  <span
                                    className={cn(
                                      'px-1.5 py-0.5 rounded text-[10px] font-mono',
                                      levelClass,
                                    )}
                                  >
                                    {pt.riskLevel}
                                  </span>
                                )}
                              </div>
                            ) : (
                              <span className="font-mono text-ink-muted">—</span>
                            )}
                          </td>
                          <td className="py-2 px-3 whitespace-nowrap">
                            <span className="font-mono font-semibold text-ink">
                              {pt.activeFindingsCount}
                            </span>
                            <span className="text-ink-muted ml-1.5 font-mono text-[11px]">
                              ({pt.openFindingsCount} open · {pt.acknowledgedFindingsCount} ack)
                            </span>
                          </td>
                          <td className="py-2 px-3 font-mono text-[11px] text-ink-secondary whitespace-nowrap">
                            {pt.criticalFindingsCount} / {pt.highFindingsCount} /{' '}
                            {pt.mediumFindingsCount} / {pt.lowFindingsCount + pt.infoFindingsCount}
                          </td>
                          <td className="py-2 px-3 font-mono text-right text-ink-secondary whitespace-nowrap">
                            {pt.activeResourcesCount} active
                            {pt.staleResourcesCount > 0 ? ` · ${pt.staleResourcesCount} stale` : ''}
                          </td>
                        </tr>
                      );
                    })}
                  </tbody>
                </table>
              </div>
            </>
          )}
        </CardContent>
      </Card>
    </section>
  );
}
