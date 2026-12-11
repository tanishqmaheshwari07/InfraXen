import { useQueries, useQuery } from '@tanstack/react-query';
import { motion } from 'framer-motion';
import {
  Activity,
  AlertCircle,
  ArrowRight,
  Boxes,
  CheckCircle2,
  Clock,
  CloudCog,
  Globe,
  Layers,
  Network,
  Plus,
  RefreshCw,
  Trash2,
} from 'lucide-react';
import { Link } from 'react-router-dom';
import { ConsoleCliPanel } from '@/components/ide/ConsoleCliPanel';
import { Badge, Button, Card, CardContent, CardDescription, CardHeader, CardTitle, Skeleton, type BadgeVariant } from '@/components/ui';
import { useOrganizationRole } from '@/hooks/useOrganizationRole';
import { useOrganizationSyncStatuses } from '@/hooks/useOrganizationSyncStatuses';
import type { NormalizedApiError } from '@/lib/apiClient';
import { cn } from '@/lib/cn';
import { dashboardService } from '@/services/dashboardService';
import { useAuthStore } from '@/stores/authStore';

function statusBadgeVariant(status: string): BadgeVariant {
  switch (status.toUpperCase()) {
    case 'ACTIVE':
    case 'SUCCESS':
      return 'success';
    case 'IN_PROGRESS':
    case 'QUEUED':
    case 'PENDING':
    case 'STALE':
      return 'warning';
    case 'FAILED':
    case 'ERROR':
    case 'DELETED':
      return 'danger';
    default:
      return 'neutral';
  }
}

function formatTimestamp(iso: string | null | undefined): string {
  if (!iso) return 'Never';
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return 'Never';
  return date.toLocaleString(undefined, {
    month: 'short',
    day: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  });
}

export function ConsoleOverviewPage() {
  const { user, activeOrganizationId } = useAuthStore();

  const {
    data: organizations = [],
    isLoading: orgsLoading,
    isError: orgsError,
    refetch: refetchOrgs,
  } = useQuery({
    queryKey: ['organizations'],
    queryFn: dashboardService.getOrganizations,
  });

  const activeOrg = organizations.find((o) => o.id === activeOrganizationId) ?? null;
  const orgId = activeOrg?.id ?? null;
  const { canManageCloud } = useOrganizationRole(orgId);

  const {
    data: connections = [],
    isLoading: connsLoading,
    isError: connsError,
    error: connsErrorObj,
    refetch: refetchConns,
  } = useQuery({
    queryKey: ['cloud-connections', orgId],
    queryFn: () => dashboardService.getCloudConnections(orgId!),
    enabled: Boolean(orgId),
  });

  const connsForbidden =
    connsError && (connsErrorObj as unknown as NormalizedApiError | null)?.status === 403;

  const [totalQuery, activeQuery, staleQuery, deletedQuery, graphQuery] = useQueries({
    queries: [
      {
        queryKey: ['inventory-count', orgId, 'ALL'],
        queryFn: () => dashboardService.getInventoryCount(orgId!),
        enabled: Boolean(orgId),
      },
      {
        queryKey: ['inventory-count', orgId, 'ACTIVE'],
        queryFn: () => dashboardService.getInventoryCount(orgId!, 'ACTIVE'),
        enabled: Boolean(orgId),
      },
      {
        queryKey: ['inventory-count', orgId, 'STALE'],
        queryFn: () => dashboardService.getInventoryCount(orgId!, 'STALE'),
        enabled: Boolean(orgId),
      },
      {
        queryKey: ['inventory-count', orgId, 'DELETED'],
        queryFn: () => dashboardService.getInventoryCount(orgId!, 'DELETED'),
        enabled: Boolean(orgId),
      },
      {
        queryKey: ['resource-graph-summary', orgId],
        queryFn: () => dashboardService.getResourceGraph(orgId!, 50),
        enabled: Boolean(orgId),
      },
    ],
  });

  const {
    entries: syncEntries,
    activeSyncs,
    failedSyncs,
    latestSuccessfulSync,
    isLoadingAny: syncStatusLoading,
    errorCount: syncStatusErrorCount,
    refetchAll: refetchAllSyncStatuses,
  } = useOrganizationSyncStatuses(orgId, connections);

  const historyConnections = connections.slice(0, 8);
  const syncHistoryQueries = useQueries({
    queries: historyConnections.map((conn) => ({
      queryKey: ['sync-history', orgId, conn.id] as const,
      queryFn: () => dashboardService.getSyncHistory(orgId!, conn.id, 3),
      enabled: Boolean(orgId),
      retry: false,
    })),
  });

  const syncHistoryLoading = syncHistoryQueries.some((q) => q.isLoading);
  const syncHistoryErrorCount = syncHistoryQueries.filter((q) => q.isError).length;

  function refetchAllSyncHistory() {
    syncHistoryQueries.forEach((q) => {
      void q.refetch();
    });
  }

  const syncByConnId = new Map(syncEntries.map((e) => [e.connection.id, e.sync]));
  const connById = new Map(connections.map((c) => [c.id, c]));

  const mergedRecentRuns = historyConnections
    .flatMap((_, idx) => syncHistoryQueries[idx]?.data?.content ?? [])
    .sort((a, b) => new Date(b.startedAt).getTime() - new Date(a.startedAt).getTime())
    .slice(0, 6);

  const isLoadingMetrics =
    orgsLoading ||
    (Boolean(orgId) &&
      (connsLoading ||
        totalQuery.isLoading ||
        activeQuery.isLoading ||
        staleQuery.isLoading ||
        deletedQuery.isLoading));

  const hasMetricError =
    orgsError ||
    (connsError && !connsForbidden) ||
    totalQuery.isError ||
    activeQuery.isError ||
    staleQuery.isError ||
    deletedQuery.isError;

  function retryAllMetrics() {
    void refetchOrgs();
    if (orgId) {
      void refetchConns();
      void totalQuery.refetch();
      void activeQuery.refetch();
      void staleQuery.refetch();
      void deletedQuery.refetch();
      void graphQuery.refetch();
    }
  }

  const metricCards = [
    {
      label: 'Cloud Connections',
      value: orgId ? connections.length : null,
      icon: CloudCog,
      tone: 'text-accent bg-accent-soft border-blue-200/70',
    },
    {
      label: 'Total Resources',
      value: orgId ? (totalQuery.data ?? 0) : null,
      icon: Boxes,
      tone: 'text-ink bg-subtle border-border',
    },
    {
      label: 'Active Resources',
      value: orgId ? (activeQuery.data ?? 0) : null,
      icon: CheckCircle2,
      tone: 'text-success bg-success-bg border-success-border',
    },
    {
      label: 'Stale Resources',
      value: orgId ? (staleQuery.data ?? 0) : null,
      icon: Clock,
      tone: 'text-warning bg-warning-bg border-warning-border',
    },
    {
      label: 'Deleted Resources',
      value: orgId ? (deletedQuery.data ?? 0) : null,
      icon: Trash2,
      tone: 'text-danger bg-danger-bg border-danger-border',
    },
  ];

  const uniqueProviders = Array.from(new Set(connections.map((c) => c.provider)));
  const uniqueRegions = Array.from(new Set(connections.map((c) => c.region)));
  const resourceTypeEntries = Object.entries(graphQuery.data?.countsByResourceType ?? {}).sort(
    (a, b) => b[1] - a[1],
  );
  const hasRealGraph = Boolean(graphQuery.data && graphQuery.data.nodeCount > 0);

  const onboardingSteps = [
    {
      step: '1',
      title: 'Create or select organization',
      done: Boolean(activeOrg),
      to: '/app/settings',
    },
    {
      step: '2',
      title: 'Connect AWS',
      done: connections.length > 0,
      to: '/app/connections',
    },
    {
      step: '3',
      title: 'Discover infrastructure',
      done: (totalQuery.data ?? 0) > 0,
      to: '/app/connections',
    },
    {
      step: '4',
      title: 'Explore topology',
      done: hasRealGraph,
      to: '/app/topology',
    },
  ];

  return (
    <motion.div
      initial={{ opacity: 0, y: 8 }}
      animate={{ opacity: 1, y: 0 }}
      transition={{ duration: 0.25, ease: [0.22, 1, 0.36, 1] }}
      className="max-w-7xl mx-auto space-y-6"
    >
      {/* 1. WELCOME SECTION */}
      <Card>
        <CardContent className="p-6 flex flex-col md:flex-row md:items-center justify-between gap-4">
          <div className="space-y-1.5">
            <div className="flex flex-wrap items-center gap-2">
              <Badge variant="accent">
                {activeOrg ? activeOrg.name : 'No Organization Selected'}
              </Badge>
              {activeOrg && (
                <span className="font-mono text-[11px] text-ink-muted">/{activeOrg.slug}</span>
              )}
            </div>
            <h2 className="font-display text-2xl font-bold tracking-[-0.025em] text-ink">
              Welcome back, {user?.name ?? 'Engineer'}
            </h2>
            <p className="text-sm text-ink-secondary max-w-2xl">
              Monitor connected cloud accounts, track discovered resource lifecycles, and inspect
              infrastructure topology across your organization.
            </p>
          </div>

          <div className="flex flex-wrap items-center gap-2.5 shrink-0">
            <Link to="/app/topology">
              <Button variant="secondary" leftIcon={<Network className="w-4 h-4" />}>
                Topology
              </Button>
            </Link>
            <Link to="/app/connections">
              {canManageCloud ? (
                <Button leftIcon={<Plus className="w-4 h-4" />}>Connect Cloud</Button>
              ) : (
                <Button variant="secondary" leftIcon={<CloudCog className="w-4 h-4" />}>
                  View Connections
                </Button>
              )}
            </Link>
          </div>
        </CardContent>
      </Card>

      {/* 2. METRIC CARDS */}
      {hasMetricError && (
        <div className="rounded-xl bg-danger-bg border border-danger-border px-4 py-3 flex items-center justify-between gap-3">
          <div className="flex items-center gap-2 text-xs text-danger">
            <AlertCircle className="w-4 h-4 shrink-0" />
            <span>Unable to load organization metrics from the backend.</span>
          </div>
          <Button
            variant="secondary"
            size="sm"
            onClick={retryAllMetrics}
            leftIcon={<RefreshCw className="w-3.5 h-3.5" />}
          >
            Retry
          </Button>
        </div>
      )}

      <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-5 gap-4">
        {metricCards.map((metric) => {
          const Icon = metric.icon;
          return (
            <Card key={metric.label}>
              <CardContent className="p-4 space-y-3">
                <div className="flex items-center justify-between">
                  <span className="text-xs font-medium text-ink-secondary">{metric.label}</span>
                  <div
                    className={cn(
                      'w-8 h-8 rounded-lg border flex items-center justify-center',
                      metric.tone,
                    )}
                  >
                    <Icon className="w-4 h-4" />
                  </div>
                </div>
                {isLoadingMetrics ? (
                  <Skeleton className="h-8 w-20" />
                ) : (
                  <div className="font-mono text-2xl font-semibold text-ink tabular-nums">
                    {metric.value !== null ? metric.value.toLocaleString() : '—'}
                  </div>
                )}
              </CardContent>
            </Card>
          );
        })}
      </div>

      {/* 3 & 4. CLOUD INFRASTRUCTURE OVERVIEW + RECENT SYNC ACTIVITY */}
      <div className="grid grid-cols-1 lg:grid-cols-12 gap-5">
        {/* Cloud Infrastructure Overview */}
        <Card className="lg:col-span-6">
          <CardHeader>
            <div>
              <CardTitle>Cloud Infrastructure Overview</CardTitle>
              <CardDescription>
                Connected providers, regions, and active resource distribution.
              </CardDescription>
            </div>
            <Link to="/app/resources">
              <Button variant="ghost" size="sm" rightIcon={<ArrowRight className="w-3.5 h-3.5" />}>
                Inventory
              </Button>
            </Link>
          </CardHeader>
          <CardContent className="space-y-5">
            {!orgId ? (
              <div className="rounded-lg bg-canvas border border-border p-5 text-center space-y-2">
                <p className="text-xs font-medium text-ink">No active organization</p>
                <p className="text-xs text-ink-secondary">
                  Create or select an organization to view cloud provider and resource distribution.
                </p>
              </div>
            ) : connsLoading || graphQuery.isLoading ? (
              <div className="space-y-3">
                <Skeleton className="h-10 w-full" />
                <Skeleton className="h-24 w-full" />
              </div>
            ) : (
              <>
                <div className="grid grid-cols-1 sm:grid-cols-3 gap-3">
                  <div className="rounded-lg bg-canvas border border-border p-3">
                    <div className="text-[11px] text-ink-secondary">Providers</div>
                    <div className="font-mono text-xs font-semibold text-ink mt-1">
                      {uniqueProviders.length > 0 ? uniqueProviders.join(', ') : 'None'}
                    </div>
                  </div>
                  <div className="rounded-lg bg-canvas border border-border p-3">
                    <div className="text-[11px] text-ink-secondary flex items-center gap-1">
                      <Globe className="w-3 h-3" /> Regions
                    </div>
                    <div className="font-mono text-xs font-semibold text-ink mt-1 truncate">
                      {uniqueRegions.length > 0 ? uniqueRegions.join(', ') : 'None'}
                    </div>
                  </div>
                  <div className="rounded-lg bg-canvas border border-border p-3">
                    <div className="text-[11px] text-ink-secondary">Active Connections</div>
                    <div className="font-mono text-xs font-semibold text-ink mt-1">
                      {connections.filter((c) => c.status === 'ACTIVE').length} / {connections.length}
                    </div>
                  </div>
                </div>

                {connections.length > 0 && (
                  <div className="space-y-2">
                    <div className="flex items-center justify-between gap-2">
                      <div className="text-xs font-semibold text-ink">
                        Connected Accounts ({connections.length})
                      </div>
                      <Link
                        to="/app/connections"
                        className="font-mono text-[10.5px] text-workspace hover:underline"
                      >
                        Manage all &rarr;
                      </Link>
                    </div>
                    <div className="space-y-1.5 max-h-52 overflow-y-auto custom-scroll pr-0.5">
                      {connections.map((conn) => {
                        const connSync = syncByConnId.get(conn.id);
                        return (
                          <div
                            key={conn.id}
                            className="rounded-lg bg-canvas border border-border px-3 py-2 flex flex-wrap items-center justify-between gap-2"
                          >
                            <div className="min-w-0">
                              <div className="flex items-center gap-2">
                                <span className="text-xs font-medium text-ink truncate">
                                  {conn.connectionName}
                                </span>
                                <Badge variant={statusBadgeVariant(conn.status)} dot>
                                  {conn.status}
                                </Badge>
                                {connSync && (
                                  <Badge variant={statusBadgeVariant(connSync.syncStatus)}>
                                    {connSync.syncStatus}
                                  </Badge>
                                )}
                              </div>
                              <div className="font-mono text-[10.5px] text-ink-secondary mt-0.5">
                                {conn.provider} · {conn.region}
                                {connSync?.lastSuccessfulSyncAt
                                  ? ` · Synced ${formatTimestamp(connSync.lastSuccessfulSyncAt)}`
                                  : ''}
                              </div>
                            </div>
                            <div className="flex items-center gap-2 font-mono text-[10.5px] shrink-0">
                              <Link
                                to={`/app/resources?cloudConnectionId=${encodeURIComponent(conn.id)}`}
                                className="text-workspace hover:underline"
                              >
                                Inventory
                              </Link>
                              <span className="text-ink-muted">·</span>
                              <Link
                                to={`/app/sync-history?cloudConnectionId=${encodeURIComponent(conn.id)}`}
                                className="text-workspace hover:underline"
                              >
                                History
                              </Link>
                            </div>
                          </div>
                        );
                      })}
                    </div>
                  </div>
                )}

                <div className="space-y-2">
                  <div className="text-xs font-semibold text-ink flex items-center gap-1.5">
                    <Layers className="w-3.5 h-3.5 text-ink-secondary" />
                    <span>Resource Distribution (ACTIVE)</span>
                  </div>
                  {resourceTypeEntries.length > 0 ? (
                    <div className="flex flex-wrap gap-2">
                      {resourceTypeEntries.map(([type, count]) => (
                        <div
                          key={type}
                          className="px-2.5 py-1.5 rounded-lg bg-canvas border border-border font-mono text-[11px] flex items-center gap-2"
                        >
                          <span className="text-ink-secondary">{type}</span>
                          <span className="font-semibold text-ink tabular-nums">{count}</span>
                        </div>
                      ))}
                    </div>
                  ) : (
                    <p className="text-xs text-ink-secondary">
                      No active resources discovered yet.
                    </p>
                  )}
                </div>
              </>
            )}
          </CardContent>
        </Card>

        {/* Recent Sync Activity (Aggregated across all connections) */}
        <Card className="lg:col-span-6">
          <CardHeader>
            <div>
              <CardTitle>Multi-Connection Sync Activity</CardTitle>
              <CardDescription>
                Aggregated sync health and latest discovery runs across all {connections.length}{' '}
                connection{connections.length === 1 ? '' : 's'}.
              </CardDescription>
            </div>
            <Link to="/app/sync-history">
              <Button variant="ghost" size="sm" rightIcon={<ArrowRight className="w-3.5 h-3.5" />}>
                History
              </Button>
            </Link>
          </CardHeader>
          <CardContent className="space-y-4">
            {connections.length === 0 ? (
              <div className="rounded-lg bg-canvas border border-border p-6 text-center space-y-2">
                <Activity className="w-5 h-5 text-ink-muted mx-auto" />
                <p className="text-xs font-medium text-ink">No cloud connections configured</p>
                <p className="text-xs text-ink-secondary">
                  Connect an AWS IAM role to track asynchronous discovery runs and sync health.
                </p>
              </div>
            ) : syncStatusLoading && syncEntries.every((e) => !e.sync) ? (
              <div className="space-y-2.5">
                <Skeleton className="h-14 w-full" />
                <Skeleton className="h-12 w-full" />
                <Skeleton className="h-12 w-full" />
              </div>
            ) : (
              <>
                <div className="grid grid-cols-1 sm:grid-cols-3 gap-2.5">
                  <div className="rounded-lg bg-canvas border border-border p-3">
                    <div className="text-[11px] text-ink-secondary">Active Syncs</div>
                    <div className="font-mono text-sm font-semibold text-ink mt-1 tabular-nums">
                      {activeSyncs.length}
                      <span className="text-[10.5px] font-normal text-ink-muted ml-1">
                        / {connections.length}
                      </span>
                    </div>
                  </div>
                  <div className="rounded-lg bg-canvas border border-border p-3">
                    <div className="text-[11px] text-ink-secondary">Failed Connections</div>
                    <div
                      className={cn(
                        'font-mono text-sm font-semibold mt-1 tabular-nums',
                        failedSyncs.length > 0 ? 'text-danger' : 'text-ink',
                      )}
                    >
                      {failedSyncs.length}
                    </div>
                  </div>
                  <div className="rounded-lg bg-canvas border border-border p-3">
                    <div className="text-[11px] text-ink-secondary">Latest Sync</div>
                    <div className="font-mono text-[11px] font-semibold text-ink mt-1 truncate">
                      {latestSuccessfulSync
                        ? formatTimestamp(latestSuccessfulSync.timestamp)
                        : 'Never'}
                    </div>
                    {latestSuccessfulSync && (
                      <div className="font-mono text-[10px] text-ink-muted truncate">
                        {latestSuccessfulSync.connection.connectionName}
                      </div>
                    )}
                  </div>
                </div>

                {(syncStatusErrorCount > 0 || syncHistoryErrorCount > 0) && (
                  <div className="rounded-lg bg-warning-bg border border-warning-border px-3 py-2 flex items-center justify-between gap-2 text-xs text-warning">
                    <span>
                      Partial sync telemetry unavailable ({syncStatusErrorCount} status,{' '}
                      {syncHistoryErrorCount} history query errors).
                    </span>
                    <Button
                      variant="secondary"
                      size="sm"
                      onClick={() => {
                        refetchAllSyncStatuses();
                        refetchAllSyncHistory();
                      }}
                    >
                      Retry
                    </Button>
                  </div>
                )}

                {failedSyncs.length > 0 && (
                  <div className="space-y-1.5">
                    {failedSyncs.slice(0, 3).map(({ connection, sync }) => (
                      <Link
                        key={connection.id}
                        to={`/app/sync-history?cloudConnectionId=${encodeURIComponent(connection.id)}`}
                        className="block rounded-lg bg-danger-bg border border-danger-border px-3 py-2 text-xs text-danger hover:opacity-90 transition-opacity"
                      >
                        <span className="font-semibold">{connection.connectionName}:</span>{' '}
                        {sync?.syncError ?? 'Latest discovery failed'}
                      </Link>
                    ))}
                  </div>
                )}

                {connections.length > historyConnections.length && (
                  <div className="font-mono text-[10px] text-ink-muted">
                    Run feed aggregates latest {historyConnections.length} of{' '}
                    {connections.length} connections
                  </div>
                )}

                {syncHistoryLoading && mergedRecentRuns.length === 0 ? (
                  <div className="space-y-2">
                    <Skeleton className="h-12 w-full" />
                    <Skeleton className="h-12 w-full" />
                  </div>
                ) : mergedRecentRuns.length > 0 ? (
                  <div className="space-y-2">
                    {mergedRecentRuns.map((run) => {
                      const conn = connById.get(run.cloudConnectionId);
                      return (
                        <Link
                          key={run.syncRunId}
                          to={`/app/sync-history?cloudConnectionId=${encodeURIComponent(run.cloudConnectionId)}`}
                          className="block rounded-lg bg-canvas border border-border hover:border-border-strong px-3 py-2.5 space-y-1 transition-colors"
                        >
                          <div className="flex items-center justify-between gap-2">
                            <div className="flex items-center gap-2 min-w-0">
                              <span className="text-xs font-medium text-ink truncate">
                                {conn?.connectionName ?? run.cloudConnectionId}
                              </span>
                              <span className="font-mono text-[10.5px] text-ink-secondary shrink-0">
                                {formatTimestamp(run.startedAt)}
                              </span>
                            </div>
                            <Badge variant={statusBadgeVariant(run.syncStatus)} dot>
                              {run.syncStatus}
                            </Badge>
                          </div>
                          <div className="font-mono text-[10.5px] text-ink-secondary flex flex-wrap gap-3">
                            <span>discovered: {run.discoveredCount}</span>
                            <span>created: {run.createdCount}</span>
                            <span>updated: {run.updatedCount}</span>
                            <span>stale: {run.staleCount}</span>
                          </div>
                          {run.errorSummary && (
                            <div className="text-[11px] text-danger">{run.errorSummary}</div>
                          )}
                        </Link>
                      );
                    })}
                  </div>
                ) : (
                  <p className="text-xs text-ink-secondary text-center py-4">
                    No discovery runs recorded yet across connected accounts.
                  </p>
                )}
              </>
            )}
          </CardContent>
        </Card>
      </div>

      {/* 5 & 6. COMPACT TOPOLOGY PREVIEW + GETTING STARTED ONBOARDING */}
      <div className="grid grid-cols-1 lg:grid-cols-12 gap-5">
        {/* Compact Topology Preview */}
        <Card className="lg:col-span-7">
          <CardHeader>
            <div>
              <div className="flex items-center gap-2">
                <CardTitle>Topology Preview</CardTitle>
                <Badge variant={hasRealGraph ? 'success' : 'accent'}>
                  {hasRealGraph ? 'Live Graph' : 'Illustrative Preview'}
                </Badge>
              </div>
              <CardDescription>
                {hasRealGraph
                  ? `${graphQuery.data!.nodeCount} active nodes and ${graphQuery.data!.edgeCount} mapped edges.`
                  : 'Sample topology shown until cloud discovery populates your organization graph.'}
              </CardDescription>
            </div>
            <Link to="/app/topology">
              <Button variant="secondary" size="sm" rightIcon={<ArrowRight className="w-3.5 h-3.5" />}>
                Open Graph
              </Button>
            </Link>
          </CardHeader>
          <CardContent>
            {hasRealGraph ? (
              <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5">
                {graphQuery.data!.nodes.slice(0, 6).map((node) => (
                  <div
                    key={node.id}
                    className="rounded-lg bg-canvas border border-border px-3 py-2.5 flex items-center justify-between gap-2"
                  >
                    <div className="min-w-0">
                      <div className="font-mono text-[10px] text-ink-secondary">
                        {node.resourceType}
                      </div>
                      <div className="font-mono text-xs font-semibold text-ink truncate">
                        {node.label}
                      </div>
                    </div>
                    <Badge variant="success" dot>
                      {node.lifecycleStatus}
                    </Badge>
                  </div>
                ))}
              </div>
            ) : (
              <div className="rounded-xl dot-grid border border-border p-5 flex flex-wrap items-center justify-center gap-3">
                {['VPC', 'SUBNET', 'EC2_INSTANCE', 'SECURITY_GROUP', 'EBS_VOLUME'].map((type) => (
                  <div
                    key={type}
                    className="px-3 py-2 rounded-lg bg-surface border border-border surface-card font-mono text-[11px] text-ink flex items-center gap-2"
                  >
                    <span className="w-1.5 h-1.5 rounded-full bg-accent" />
                    <span>{type}</span>
                  </div>
                ))}
              </div>
            )}
          </CardContent>
        </Card>

        {/* Getting Started Onboarding */}
        <Card className="lg:col-span-5">
          <CardHeader>
            <div>
              <CardTitle>Getting Started</CardTitle>
              <CardDescription>
                Onboarding checklist for your cloud engineering workspace.
              </CardDescription>
            </div>
          </CardHeader>
          <CardContent className="space-y-2.5">
            {onboardingSteps.map((item) => (
              <Link
                key={item.step}
                to={item.to}
                className="flex items-center justify-between gap-3 rounded-lg bg-canvas border border-border hover:border-border-strong px-3.5 py-2.5 transition-colors"
              >
                <div className="flex items-center gap-3">
                  <span
                    className={cn(
                      'w-6 h-6 rounded-full font-mono text-[11px] font-semibold flex items-center justify-center border',
                      item.done
                        ? 'bg-success-bg text-success border-success-border'
                        : 'bg-surface text-ink-secondary border-border',
                    )}
                  >
                    {item.done ? '✓' : item.step}
                  </span>
                  <span className="text-xs font-medium text-ink">{item.title}</span>
                </div>
                <ArrowRight className="w-3.5 h-3.5 text-ink-muted" />
              </Link>
            ))}
          </CardContent>
        </Card>
      </div>
      {/* 7. CONSOLE CLI TERMINAL & DECLARATIVE SPEC PANEL */}
      <ConsoleCliPanel
        orgName={activeOrg?.name ?? null}
        orgSlug={activeOrg?.slug ?? null}
        connections={connections}
        totalCount={totalQuery.data}
        activeCount={activeQuery.data}
        staleCount={staleQuery.data}
        deletedCount={deletedQuery.data}
        syncStatuses={syncEntries}
        graphSummary={graphQuery.data}
      />
    </motion.div>
  );
}
