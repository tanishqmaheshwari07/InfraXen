import { useEffect, useMemo, useState, type KeyboardEvent } from 'react';
import { useQuery } from '@tanstack/react-query';
import { motion } from 'framer-motion';
import {
  AlertCircle,
  ArrowDownUp,
  ArrowUpDown,
  ChevronLeft,
  ChevronRight,
  CloudCog,
  Eye,
  FilterX,
  History,
  Plus,
  RefreshCw,
  Search,
} from 'lucide-react';
import { Link, useSearchParams } from 'react-router-dom';
import {
  formatDuration,
  SyncRunDetailsDrawer,
} from '@/components/sync/SyncRunDetailsDrawer';
import {
  Badge,
  Button,
  Card,
  CardContent,
  Input,
  Skeleton,
  type BadgeVariant,
} from '@/components/ui';
import type { NormalizedApiError } from '@/lib/apiClient';
import { cn } from '@/lib/cn';
import { syncUrlSearchParams } from '@/lib/filterParams';
import { cloudConnectionService } from '@/services/cloudConnectionService';
import { dashboardService, type SyncHistoryItem } from '@/services/dashboardService';
import { useAuthStore } from '@/stores/authStore';
import { usePreferencesStore } from '@/stores/preferencesStore';

const SYNC_STATUS_FILTERS = ['ALL', 'QUEUED', 'IN_PROGRESS', 'SUCCESS', 'FAILED'] as const;
const PAGE_SIZE_OPTIONS = [10, 20, 50] as const;
type SyncSortField = 'startedAt' | 'completedAt' | 'syncStatus' | 'discoveredCount';

function statusBadgeVariant(status: string): BadgeVariant {
  switch (status.toUpperCase()) {
    case 'SUCCESS':
      return 'success';
    case 'QUEUED':
    case 'IN_PROGRESS':
      return 'warning';
    case 'FAILED':
      return 'danger';
    default:
      return 'neutral';
  }
}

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

export function SyncHistoryPage() {
  const { activeOrganizationId } = useAuthStore();
  const defaultPageSize = usePreferencesStore((s) => s.defaultPageSize);
  const [searchParams, setSearchParams] = useSearchParams();
  const paramConnectionId = searchParams.get('cloudConnectionId') ?? '';

  const [statusFilter, setStatusFilter] = useState<(typeof SYNC_STATUS_FILTERS)[number]>('ALL');
  const [searchRunId, setSearchRunId] = useState('');
  const [page, setPage] = useState(0);
  const [size, setSize] = useState<number>(defaultPageSize);
  const [sortBy, setSortBy] = useState<SyncSortField>('startedAt');
  const [direction, setDirection] = useState<'asc' | 'desc'>('desc');
  const [selectedRunId, setSelectedRunId] = useState<string | null>(null);

  const { data: organizations = [] } = useQuery({
    queryKey: ['organizations'],
    queryFn: dashboardService.getOrganizations,
  });

  const activeOrg = organizations.find((o) => o.id === activeOrganizationId) ?? null;
  const orgId = activeOrg?.id ?? null;

  const {
    data: connections = [],
    isLoading: connsLoading,
    isFetched: connsFetched,
  } = useQuery({
    queryKey: ['cloud-connections', orgId],
    queryFn: () => cloudConnectionService.getConnections(orgId!),
    enabled: Boolean(orgId),
  });

  const selectedConnectionId = useMemo(() => {
    if (connections.length === 0) return '';
    if (paramConnectionId && connections.some((c) => c.id === paramConnectionId)) {
      return paramConnectionId;
    }
    return connections[0].id;
  }, [connections, paramConnectionId]);

  useEffect(() => {
    if (
      Boolean(orgId) &&
      connsFetched &&
      !connsLoading &&
      paramConnectionId &&
      !connections.some((c) => c.id === paramConnectionId)
    ) {
      syncUrlSearchParams(setSearchParams, { cloudConnectionId: null });
    }
  }, [orgId, connsFetched, connsLoading, connections, paramConnectionId, setSearchParams]);

  useEffect(() => {
    setPage(0);
  }, [selectedConnectionId]);

  const activeConnection =
    connections.find((c) => c.id === selectedConnectionId) ?? null;

  const historyQuery = useQuery({
    queryKey: [
      'sync-history-page',
      orgId,
      selectedConnectionId,
      { page, size, sortBy, direction },
    ],
    queryFn: () =>
      cloudConnectionService.getSyncHistory(
        orgId!,
        selectedConnectionId,
        page,
        size,
        sortBy,
        direction,
      ),
    enabled: Boolean(orgId && selectedConnectionId),
  });

  const pageData = historyQuery.data;
  const serverRuns = pageData?.content ?? [];

  const visibleRuns = useMemo(() => {
    const q = searchRunId.trim().toLowerCase();
    return serverRuns.filter((run) => {
      const matchesStatus =
        statusFilter === 'ALL' || run.syncStatus.toUpperCase() === statusFilter;
      const matchesRunId = !q || run.syncRunId.toLowerCase().includes(q);
      return matchesStatus && matchesRunId;
    });
  }, [serverRuns, statusFilter, searchRunId]);

  function toggleSort(field: SyncSortField) {
    if (sortBy === field) {
      setDirection((prev) => (prev === 'asc' ? 'desc' : 'asc'));
    } else {
      setSortBy(field);
      setDirection('desc');
    }
    setPage(0);
  }

  const hasClientFilter = Boolean(statusFilter !== 'ALL' || searchRunId.trim());

  function clearFilters() {
    setStatusFilter('ALL');
    setSearchRunId('');
  }

  return (
    <motion.div
      initial={{ opacity: 0, y: 8 }}
      animate={{ opacity: 1, y: 0 }}
      transition={{ duration: 0.25, ease: [0.22, 1, 0.36, 1] }}
      className="max-w-7xl mx-auto space-y-6"
    >
      {/* Header */}
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4">
        <div>
          <h2 className="font-display text-2xl font-bold tracking-[-0.025em] text-ink">
            Cloud Sync History
          </h2>
          <p className="text-sm text-ink-secondary mt-0.5">
            Track cloud discovery and infrastructure inventory synchronization
          </p>
        </div>

        {orgId && selectedConnectionId && (
          <Button
            variant="secondary"
            size="sm"
            loading={historyQuery.isFetching}
            onClick={() => void historyQuery.refetch()}
            leftIcon={<RefreshCw className="w-3.5 h-3.5" />}
          >
            Refresh History
          </Button>
        )}
      </div>

      {/* Filters */}
      <Card>
        <CardContent className="p-4 space-y-3">
          <div className="grid grid-cols-1 md:grid-cols-2 gap-3">
            <Input
              value={searchRunId}
              onChange={(e) => setSearchRunId(e.target.value)}
              placeholder="Search current page by Sync Run ID..."
              leftIcon={<Search className="w-3.5 h-3.5" />}
              mono
            />

            <select
              aria-label="Select cloud connection"
              value={selectedConnectionId}
              onChange={(e) => {
                const nextId = e.target.value;
                setPage(0);
                syncUrlSearchParams(setSearchParams, { cloudConnectionId: nextId || null });
              }}
              disabled={connections.length === 0}
              className="h-9 rounded-lg bg-surface border border-border px-3 text-xs text-ink outline-none focus:border-accent disabled:bg-subtle"
            >
              {connections.length === 0 ? (
                <option value="">No cloud connections available</option>
              ) : (
                connections.map((conn) => (
                  <option key={conn.id} value={conn.id}>
                    {conn.connectionName} ({conn.region})
                  </option>
                ))
              )}
            </select>
          </div>

          <div className="flex flex-wrap items-center justify-between gap-3 pt-1">
            <div className="flex flex-wrap items-center gap-1.5">
              {SYNC_STATUS_FILTERS.map((status) => (
                <button
                  key={status}
                  type="button"
                  onClick={() => setStatusFilter(status)}
                  className={cn(
                    'px-3 py-1 rounded-lg border font-mono text-[11px] font-medium transition-colors cursor-pointer',
                    statusFilter === status
                      ? 'bg-accent text-white border-accent'
                      : 'bg-canvas text-ink-secondary border-border hover:text-ink',
                  )}
                >
                  {status}
                </button>
              ))}
              {hasClientFilter ? (
                <span className="text-[11px] text-ink-secondary ml-2">
                  Current page match: {visibleRuns.length} of {serverRuns.length} runs loaded
                  {pageData && pageData.totalPages > 1
                    ? ` (page ${pageData.page + 1} of ${pageData.totalPages})`
                    : ''}
                </span>
              ) : (
                <span className="text-[11px] text-ink-muted ml-2">
                  Status &amp; Run ID filters apply to the current server page only
                </span>
              )}
            </div>

            {hasClientFilter && (
              <Button
                variant="ghost"
                size="sm"
                onClick={clearFilters}
                leftIcon={<FilterX className="w-3.5 h-3.5" />}
              >
                Clear Filters
              </Button>
            )}
          </div>
        </CardContent>
      </Card>

      {/* States & Table */}
      {!orgId ? (
        <Card>
          <CardContent className="py-12 text-center space-y-2">
            <History className="w-7 h-7 text-ink-muted mx-auto" />
            <h3 className="font-display text-base font-semibold text-ink">
              No organization selected
            </h3>
            <p className="text-xs text-ink-secondary">
              Select an organization in the workspace header to inspect sync history.
            </p>
          </CardContent>
        </Card>
      ) : !connsLoading && connections.length === 0 ? (
        <Card>
          <CardContent className="py-12 text-center space-y-3">
            <CloudCog className="w-7 h-7 text-ink-muted mx-auto" />
            <h3 className="font-display text-base font-semibold text-ink">
              No cloud connections configured
            </h3>
            <p className="text-xs text-ink-secondary max-w-md mx-auto">
              Connect an AWS IAM role in Cloud Connections to start running and auditing discovery
              jobs.
            </p>
            <Link to="/app/connections">
              <Button leftIcon={<Plus className="w-4 h-4" />}>Go to Cloud Connections</Button>
            </Link>
          </CardContent>
        </Card>
      ) : historyQuery.isLoading ? (
        <Card>
          <CardContent className="p-4 space-y-3">
            <Skeleton className="h-10 w-full" />
            <Skeleton className="h-12 w-full" />
            <Skeleton className="h-12 w-full" />
          </CardContent>
        </Card>
      ) : historyQuery.isError ? (
        <Card>
          <CardContent className="py-10 text-center space-y-3">
            <AlertCircle className="w-6 h-6 text-danger mx-auto" />
            <div className="text-sm font-medium text-ink">Failed to load sync history</div>
            <p className="text-xs text-ink-secondary">
              {(historyQuery.error as unknown as NormalizedApiError | null)?.message ??
                'Unable to reach backend.'}
            </p>
            <Button
              variant="secondary"
              size="sm"
              onClick={() => void historyQuery.refetch()}
              leftIcon={<RefreshCw className="w-3.5 h-3.5" />}
            >
              Retry
            </Button>
          </CardContent>
        </Card>
      ) : !pageData || pageData.totalElements === 0 ? (
        <Card>
          <CardContent className="py-12 text-center space-y-3">
            <History className="w-7 h-7 text-ink-muted mx-auto" />
            <h3 className="font-display text-base font-semibold text-ink">
              No sync runs recorded yet
            </h3>
            <p className="text-xs text-ink-secondary max-w-md mx-auto">
              Trigger asynchronous resource discovery from Cloud Connections to record sync history.
            </p>
            <Link to="/app/connections">
              <Button size="sm">Open Cloud Connections</Button>
            </Link>
          </CardContent>
        </Card>
      ) : (
        <Card className="overflow-hidden">
          {visibleRuns.length === 0 ? (
            <div className="py-12 px-4 text-center space-y-3">
              <Search className="w-6 h-6 text-ink-muted mx-auto" />
              <h3 className="font-display text-base font-semibold text-ink">
                No sync runs on page {pageData.page + 1} match current filters
              </h3>
              <p className="text-xs text-ink-secondary max-w-md mx-auto">
                Filtering checks only the {serverRuns.length} runs loaded on this server page
                {pageData.totalPages > 1
                  ? ` (${pageData.totalElements.toLocaleString()} total across ${pageData.totalPages} pages). Use Previous/Next below to check other pages.`
                  : '.'}
              </p>
              <Button variant="secondary" size="sm" onClick={clearFilters}>
                Clear Page Filters
              </Button>
            </div>
          ) : (
            <div className="overflow-x-auto">
            <table className="w-full text-left border-collapse">
              <thead>
                <tr className="border-b border-border bg-canvas/70 font-mono text-[10.5px] uppercase tracking-wider text-ink-secondary">
                  <th className="py-3 px-4">Sync Run ID</th>
                  <th className="py-3 px-4">Cloud Connection</th>
                  <th className="py-3 px-4">
                    <button
                      type="button"
                      onClick={() => toggleSort('syncStatus')}
                      className="inline-flex items-center gap-1 hover:text-ink cursor-pointer"
                    >
                      <span>Status</span>
                      {sortBy === 'syncStatus' ? (
                        <ArrowDownUp className="w-3 h-3 text-accent" />
                      ) : (
                        <ArrowUpDown className="w-3 h-3 opacity-50" />
                      )}
                    </button>
                  </th>
                  <th className="py-3 px-4">
                    <button
                      type="button"
                      onClick={() => toggleSort('startedAt')}
                      className="inline-flex items-center gap-1 hover:text-ink cursor-pointer"
                    >
                      <span>Started At</span>
                      {sortBy === 'startedAt' ? (
                        <ArrowDownUp className="w-3 h-3 text-accent" />
                      ) : (
                        <ArrowUpDown className="w-3 h-3 opacity-50" />
                      )}
                    </button>
                  </th>
                  <th className="py-3 px-4">
                    <button
                      type="button"
                      onClick={() => toggleSort('completedAt')}
                      className="inline-flex items-center gap-1 hover:text-ink cursor-pointer"
                    >
                      <span>Completed At</span>
                      {sortBy === 'completedAt' ? (
                        <ArrowDownUp className="w-3 h-3 text-accent" />
                      ) : (
                        <ArrowUpDown className="w-3 h-3 opacity-50" />
                      )}
                    </button>
                  </th>
                  <th className="py-3 px-4 text-right">
                    <button
                      type="button"
                      onClick={() => toggleSort('discoveredCount')}
                      className="inline-flex items-center gap-1 hover:text-ink cursor-pointer"
                    >
                      <span>Discovered</span>
                      {sortBy === 'discoveredCount' ? (
                        <ArrowDownUp className="w-3 h-3 text-accent" />
                      ) : (
                        <ArrowUpDown className="w-3 h-3 opacity-50" />
                      )}
                    </button>
                  </th>
                  <th className="py-3 px-4 text-right">Created</th>
                  <th className="py-3 px-4 text-right">Updated</th>
                  <th className="py-3 px-4 text-right">Stale</th>
                  <th className="py-3 px-4">Duration</th>
                  <th className="py-3 px-4 text-right">Details</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-border text-xs">
                {visibleRuns.map((run: SyncHistoryItem) => (
                  <tr
                    key={run.syncRunId}
                    tabIndex={0}
                    onClick={() => setSelectedRunId(run.syncRunId)}
                    onKeyDown={(e: KeyboardEvent<HTMLTableRowElement>) => {
                      if (e.key === 'Enter' || e.key === ' ') {
                        e.preventDefault();
                        setSelectedRunId(run.syncRunId);
                      }
                    }}
                    className="hover:bg-canvas/70 focus:bg-accent-soft/50 focus:outline-none transition-colors cursor-pointer"
                  >
                    <td className="py-3 px-4 font-mono text-[11px] text-ink" title={run.syncRunId}>
                      {run.syncRunId.slice(0, 8)}...
                    </td>
                    <td className="py-3 px-4 font-medium text-ink">
                      {activeConnection?.connectionName ?? run.cloudConnectionId}
                    </td>
                    <td className="py-3 px-4">
                      <Badge variant={statusBadgeVariant(run.syncStatus)} dot>
                        {run.syncStatus}
                      </Badge>
                    </td>
                    <td className="py-3 px-4 font-mono text-[11px] text-ink-secondary">
                      {formatDateTime(run.startedAt)}
                    </td>
                    <td className="py-3 px-4 font-mono text-[11px] text-ink-secondary">
                      {formatDateTime(run.completedAt)}
                    </td>
                    <td className="py-3 px-4 text-right font-mono tabular-nums text-ink">
                      {run.discoveredCount}
                    </td>
                    <td className="py-3 px-4 text-right font-mono tabular-nums text-ink-secondary">
                      {run.createdCount}
                    </td>
                    <td className="py-3 px-4 text-right font-mono tabular-nums text-ink-secondary">
                      {run.updatedCount}
                    </td>
                    <td className="py-3 px-4 text-right font-mono tabular-nums text-ink-secondary">
                      {run.staleCount}
                    </td>
                    <td className="py-3 px-4 font-mono text-[11px] text-ink-secondary">
                      {formatDuration(run.startedAt, run.completedAt, run.syncStatus)}
                    </td>
                    <td
                      className="py-3 px-4 text-right"
                      onClick={(e) => e.stopPropagation()}
                    >
                      <Button
                        variant="secondary"
                        size="sm"
                        onClick={() => setSelectedRunId(run.syncRunId)}
                        leftIcon={<Eye className="w-3.5 h-3.5" />}
                      >
                        Inspect
                      </Button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
            </div>
          )}

          {pageData && (
            <div className="px-4 py-3 border-t border-border bg-canvas/50 flex flex-wrap items-center justify-between gap-3 text-xs text-ink-secondary">
              <div className="flex items-center gap-3">
                <span className="font-mono text-[11px] tabular-nums">
                  Page {pageData.page + 1} of {Math.max(1, pageData.totalPages)} ·{' '}
                  {pageData.totalElements.toLocaleString()} total runs
                </span>
                <select
                  aria-label="Page size"
                  value={size}
                  onChange={(e) => {
                    setSize(Number(e.target.value));
                    setPage(0);
                  }}
                  className="h-7 rounded-md bg-surface border border-border px-2 font-mono text-[11px] text-ink outline-none"
                >
                  {PAGE_SIZE_OPTIONS.map((opt) => (
                    <option key={opt} value={opt}>
                      {opt} / page
                    </option>
                  ))}
                </select>
              </div>

              <div className="flex items-center gap-1.5">
                <Button
                  variant="secondary"
                  size="sm"
                  disabled={!pageData.hasPrevious}
                  onClick={() => setPage((p) => Math.max(0, p - 1))}
                  leftIcon={<ChevronLeft className="w-3.5 h-3.5" />}
                >
                  Previous
                </Button>
                <Button
                  variant="secondary"
                  size="sm"
                  disabled={!pageData.hasNext}
                  onClick={() => setPage((p) => p + 1)}
                  rightIcon={<ChevronRight className="w-3.5 h-3.5" />}
                >
                  Next
                </Button>
              </div>
            </div>
          )}
        </Card>
      )}

      {orgId && (
        <SyncRunDetailsDrawer
          open={Boolean(selectedRunId)}
          organizationId={orgId}
          connectionId={selectedConnectionId || null}
          connectionName={activeConnection?.connectionName ?? ''}
          syncRunId={selectedRunId}
          onClose={() => setSelectedRunId(null)}
        />
      )}
    </motion.div>
  );
}
