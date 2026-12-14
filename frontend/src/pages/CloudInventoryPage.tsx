import { useEffect, useMemo, useState, type KeyboardEvent } from 'react';
import { useQueries, useQuery } from '@tanstack/react-query';
import { motion } from 'framer-motion';
import {
  AlertCircle,
  ArrowDownUp,
  ArrowUpDown,
  Boxes,
  CheckCircle2,
  ChevronLeft,
  ChevronRight,
  Clock,
  CloudCog,
  Eye,
  FilterX,
  Plus,
  RefreshCw,
  Search,
  Trash2,
} from 'lucide-react';
import { Link, useSearchParams } from 'react-router-dom';
import {
  Badge,
  Button,
  Card,
  CardContent,
  Input,
  Skeleton,
  type BadgeVariant,
} from '@/components/ui';
import { useIsDesktopLg } from '@/hooks/useMediaQuery';
import type { NormalizedApiError } from '@/lib/apiClient';
import { cn } from '@/lib/cn';
import {
  parseAllowedStringParam,
  parseEnumParam,
  syncUrlSearchParams,
} from '@/lib/filterParams';
import { cloudConnectionService } from '@/services/cloudConnectionService';
import { dashboardService } from '@/services/dashboardService';
import {
  inventoryService,
  SUPPORTED_RESOURCE_TYPES,
  type CloudResourceItem,
  type InventorySortField,
  type LifecycleStatus,
} from '@/services/inventoryService';
import { useAuthStore } from '@/stores/authStore';
import { usePreferencesStore } from '@/stores/preferencesStore';
import { useUiStore } from '@/stores/uiStore';

const UUID_REGEX = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

const LIFECYCLE_OPTIONS: Array<'ALL' | LifecycleStatus> = ['ALL', 'ACTIVE', 'STALE', 'DELETED'];
const PAGE_SIZE_OPTIONS = [10, 20, 50] as const;
const DEFAULT_REGIONS = ['ap-south-1', 'us-east-1', 'us-west-2', 'eu-west-1', 'global'];

function lifecycleBadgeVariant(status: string): BadgeVariant {
  switch (status.toUpperCase()) {
    case 'ACTIVE':
      return 'success';
    case 'STALE':
      return 'warning';
    case 'DELETED':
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

export function CloudInventoryPage() {
  const { activeOrganizationId } = useAuthStore();
  const defaultPageSize = usePreferencesStore((s) => s.defaultPageSize);
  const [searchParams, setSearchParams] = useSearchParams();

  const rawConnParam = searchParams.get('cloudConnectionId') ?? '';
  const rawTypeParam = searchParams.get('resourceType');
  const rawLifecycleParam = searchParams.get('lifecycleStatus');
  const rawResourceIdParam = searchParams.get('resourceId');
  const urlResourceId =
    rawResourceIdParam && UUID_REGEX.test(rawResourceIdParam.trim())
      ? rawResourceIdParam.trim()
      : '';

  const resourceTypeFilter = parseAllowedStringParam(rawTypeParam, SUPPORTED_RESOURCE_TYPES);
  const lifecycleFilter = parseEnumParam(rawLifecycleParam, LIFECYCLE_OPTIONS, 'ALL');

  const [searchQuery, setSearchQuery] = useState('');
  const [regionFilter, setRegionFilter] = useState('');
  const [page, setPage] = useState(0);
  const [size, setSize] = useState<number>(defaultPageSize);
  const [sortBy, setSortBy] = useState<InventorySortField>('discoveredAt');
  const [direction, setDirection] = useState<'asc' | 'desc'>('desc');
  const isDesktopLg = useIsDesktopLg();
  const { selectedInspectorResourceId, selectResource } = useUiStore();

  useEffect(() => {
    if (rawResourceIdParam && !urlResourceId) {
      syncUrlSearchParams(setSearchParams, { resourceId: null });
    }
  }, [rawResourceIdParam, urlResourceId, setSearchParams]);

  useEffect(() => {
    if (urlResourceId && urlResourceId !== selectedInspectorResourceId) {
      selectResource(urlResourceId, isDesktopLg);
    }
  }, [urlResourceId, selectedInspectorResourceId, selectResource, isDesktopLg]);

  function openResource(id: string) {
    selectResource(id, isDesktopLg);
  }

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

  const connectionFilter =
    !rawConnParam ||
    !orgId ||
    !connsFetched ||
    connsLoading ||
    connections.some((c) => c.id === rawConnParam)
      ? rawConnParam
      : '';

  useEffect(() => {
    if (
      Boolean(orgId) &&
      connsFetched &&
      !connsLoading &&
      rawConnParam &&
      !connections.some((c) => c.id === rawConnParam)
    ) {
      syncUrlSearchParams(setSearchParams, { cloudConnectionId: null });
    }
  }, [orgId, connsFetched, connsLoading, connections, rawConnParam, setSearchParams]);

  useEffect(() => {
    const invalidType =
      Boolean(rawTypeParam) &&
      !SUPPORTED_RESOURCE_TYPES.includes(
        rawTypeParam!.trim().toUpperCase() as (typeof SUPPORTED_RESOURCE_TYPES)[number],
      );
    const invalidLifecycle =
      Boolean(rawLifecycleParam) &&
      !(LIFECYCLE_OPTIONS as readonly string[]).includes(rawLifecycleParam!.trim().toUpperCase());
    if (invalidType || invalidLifecycle) {
      syncUrlSearchParams(setSearchParams, {
        ...(invalidType ? { resourceType: null } : {}),
        ...(invalidLifecycle ? { lifecycleStatus: null } : {}),
      });
    }
  }, [rawTypeParam, rawLifecycleParam, setSearchParams]);

  useEffect(() => {
    setPage(0);
  }, [connectionFilter, resourceTypeFilter, lifecycleFilter, regionFilter]);

  const regionOptions = useMemo(() => {
    const set = new Set<string>(DEFAULT_REGIONS);
    connections.forEach((c) => {
      if (c.region) set.add(c.region.toLowerCase());
    });
    return Array.from(set).sort();
  }, [connections]);

  const [totalCountQuery, activeCountQuery, staleCountQuery, deletedCountQuery, graphSummaryQuery] =
    useQueries({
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
          queryFn: () => dashboardService.getResourceGraph(orgId!, 500),
          enabled: Boolean(orgId),
        },
      ],
    });

  const inventoryQuery = useQuery({
    queryKey: [
      'cloud-inventory',
      orgId,
      {
        resourceTypeFilter,
        regionFilter,
        connectionFilter,
        lifecycleFilter,
        page,
        size,
        sortBy,
        direction,
      },
    ],
    queryFn: () =>
      inventoryService.getResources(orgId!, {
        resourceType: resourceTypeFilter || undefined,
        region: regionFilter || undefined,
        cloudConnectionId: connectionFilter || undefined,
        lifecycleStatus: lifecycleFilter === 'ALL' ? undefined : lifecycleFilter,
        page,
        size,
        sortBy,
        direction,
      }),
    enabled: Boolean(orgId) && (!rawConnParam || (connsFetched && !connsLoading)),
  });

  const pageData = inventoryQuery.data;
  const serverResources = pageData?.content ?? [];

  const visibleResources = useMemo(() => {
    const q = searchQuery.trim().toLowerCase();
    if (!q) return serverResources;
    return serverResources.filter((r) => {
      const name = (r.resourceName ?? '').toLowerCase();
      const extId = (r.externalResourceId ?? '').toLowerCase();
      return name.includes(q) || extId.includes(q);
    });
  }, [serverResources, searchQuery]);

  const distributionEntries = useMemo(
    () =>
      Object.entries(graphSummaryQuery.data?.countsByResourceType ?? {}).sort(
        (a, b) => b[1] - a[1],
      ),
    [graphSummaryQuery.data?.countsByResourceType],
  );

  const hasServerFilters = Boolean(
    resourceTypeFilter || lifecycleFilter !== 'ALL' || connectionFilter || regionFilter,
  );
  const hasActiveFilters = Boolean(searchQuery.trim() || hasServerFilters);

  function clearAllFilters() {
    setSearchQuery('');
    setRegionFilter('');
    setPage(0);
    syncUrlSearchParams(setSearchParams, {
      resourceType: null,
      lifecycleStatus: null,
      cloudConnectionId: null,
    });
  }

  function toggleSort(field: InventorySortField) {
    if (sortBy === field) {
      setDirection((prev) => (prev === 'asc' ? 'desc' : 'asc'));
    } else {
      setSortBy(field);
      setDirection('asc');
    }
    setPage(0);
  }

  function refreshAll() {
    void inventoryQuery.refetch();
    void totalCountQuery.refetch();
    void activeCountQuery.refetch();
    void staleCountQuery.refetch();
    void deletedCountQuery.refetch();
    void graphSummaryQuery.refetch();
  }

  function handleRowKeyDown(event: KeyboardEvent, resourceId: string) {
    if (event.key === 'Enter' || event.key === ' ') {
      event.preventDefault();
      openResource(resourceId);
    }
  }

  const totalResourcesCount = totalCountQuery.data ?? 0;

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
            Cloud Resource Inventory
          </h2>
          <p className="text-sm text-ink-secondary mt-0.5">
            Unified, PostgreSQL-backed visibility across discovered multi-region cloud assets
          </p>
        </div>

        <div className="flex items-center gap-2.5">
          {orgId && (
            <Button
              variant="secondary"
              size="sm"
              onClick={refreshAll}
              loading={inventoryQuery.isFetching}
              leftIcon={<RefreshCw className="w-3.5 h-3.5" />}
            >
              Refresh Inventory
            </Button>
          )}
          <Link to="/app/connections">
            <Button size="sm" leftIcon={<Plus className="w-3.5 h-3.5" />}>
              Manage Connections
            </Button>
          </Link>
        </div>
      </div>

      {/* Overview Metrics */}
      <div className="grid grid-cols-2 lg:grid-cols-4 gap-4">
        {[
          {
            label: 'Total Resources',
            value: totalCountQuery.data,
            loading: totalCountQuery.isLoading,
            icon: Boxes,
            tone: 'text-ink bg-subtle border-border',
          },
          {
            label: 'Active Resources',
            value: activeCountQuery.data,
            loading: activeCountQuery.isLoading,
            icon: CheckCircle2,
            tone: 'text-success bg-success-bg border-success-border',
          },
          {
            label: 'Stale Resources',
            value: staleCountQuery.data,
            loading: staleCountQuery.isLoading,
            icon: Clock,
            tone: 'text-warning bg-warning-bg border-warning-border',
          },
          {
            label: 'Deleted Resources',
            value: deletedCountQuery.data,
            loading: deletedCountQuery.isLoading,
            icon: Trash2,
            tone: 'text-danger bg-danger-bg border-danger-border',
          },
        ].map((card) => {
          const Icon = card.icon;
          return (
            <Card key={card.label}>
              <CardContent className="p-4 space-y-2.5">
                <div className="flex items-center justify-between">
                  <span className="text-xs font-medium text-ink-secondary">{card.label}</span>
                  <div
                    className={cn(
                      'w-8 h-8 rounded-lg border flex items-center justify-center',
                      card.tone,
                    )}
                  >
                    <Icon className="w-4 h-4" />
                  </div>
                </div>
                {orgId && card.loading ? (
                  <Skeleton className="h-7 w-16" />
                ) : (
                  <div className="font-mono text-2xl font-semibold text-ink tabular-nums">
                    {orgId && card.value !== undefined ? card.value.toLocaleString() : '—'}
                  </div>
                )}
              </CardContent>
            </Card>
          );
        })}
      </div>

      {/* Resource Type Distribution */}
      {orgId && distributionEntries.length > 0 && (
        <Card>
          <CardContent className="p-4 flex flex-wrap items-center gap-2">
            <span className="text-xs font-semibold text-ink mr-1">Active Type Distribution:</span>
            {distributionEntries.map(([type, count]) => {
              const active = resourceTypeFilter === type;
              return (
                <button
                  key={type}
                  type="button"
                  onClick={() => {
                    syncUrlSearchParams(setSearchParams, { resourceType: active ? null : type });
                    setPage(0);
                  }}
                  className={cn(
                    'px-2.5 py-1 rounded-lg border font-mono text-[11px] inline-flex items-center gap-1.5 transition-colors cursor-pointer',
                    active
                      ? 'bg-accent text-white border-accent'
                      : 'bg-canvas text-ink-secondary border-border hover:text-ink',
                  )}
                >
                  <span>{type}</span>
                  <span className={cn('font-semibold', active ? 'text-white' : 'text-ink')}>
                    {count}
                  </span>
                </button>
              );
            })}
          </CardContent>
        </Card>
      )}

      {/* Filter & Search Bar */}
      <Card>
        <CardContent className="p-4 space-y-3">
          <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-4 gap-3">
            <Input
              value={searchQuery}
              onChange={(e) => setSearchQuery(e.target.value)}
              placeholder="Search current page by name or ID..."
              leftIcon={<Search className="w-3.5 h-3.5" />}
            />

            <select
              aria-label="Filter by resource type"
              value={resourceTypeFilter}
              onChange={(e) => {
                syncUrlSearchParams(setSearchParams, { resourceType: e.target.value || null });
                setPage(0);
              }}
              className="h-9 rounded-lg bg-surface border border-border px-3 text-xs text-ink outline-none focus:border-accent"
            >
              <option value="">All Resource Types</option>
              {SUPPORTED_RESOURCE_TYPES.map((type) => (
                <option key={type} value={type}>
                  {type}
                </option>
              ))}
            </select>

            <select
              aria-label="Filter by cloud connection"
              value={connectionFilter}
              onChange={(e) => {
                syncUrlSearchParams(setSearchParams, {
                  cloudConnectionId: e.target.value || null,
                });
                setPage(0);
              }}
              className="h-9 rounded-lg bg-surface border border-border px-3 text-xs text-ink outline-none focus:border-accent"
            >
              <option value="">All Cloud Connections</option>
              {connections.map((conn) => (
                <option key={conn.id} value={conn.id}>
                  {conn.connectionName} ({conn.region})
                </option>
              ))}
            </select>

            <select
              aria-label="Filter by region"
              value={regionFilter}
              onChange={(e) => {
                setRegionFilter(e.target.value);
                setPage(0);
              }}
              className="h-9 rounded-lg bg-surface border border-border px-3 font-mono text-xs text-ink outline-none focus:border-accent"
            >
              <option value="">All Regions</option>
              {regionOptions.map((region) => (
                <option key={region} value={region}>
                  {region}
                </option>
              ))}
            </select>
          </div>

          <div className="flex flex-wrap items-center justify-between gap-3 pt-1">
            <div className="flex flex-wrap items-center gap-1.5">
              {LIFECYCLE_OPTIONS.map((status) => (
                <button
                  key={status}
                  type="button"
                  onClick={() => {
                    syncUrlSearchParams(setSearchParams, {
                      lifecycleStatus: status === 'ALL' ? null : status,
                    });
                    setPage(0);
                  }}
                  className={cn(
                    'px-3 py-1 rounded-lg border font-mono text-[11px] font-medium transition-colors cursor-pointer',
                    lifecycleFilter === status
                      ? 'bg-accent text-white border-accent'
                      : 'bg-canvas text-ink-secondary border-border hover:text-ink',
                  )}
                >
                  {status}
                </button>
              ))}
              {searchQuery.trim() ? (
                <span className="text-[11px] text-ink-secondary ml-2">
                  Current page match: {visibleResources.length} of {serverResources.length} loaded
                  {pageData && pageData.totalPages > 1
                    ? ` (page ${pageData.page + 1} of ${pageData.totalPages})`
                    : ''}
                </span>
              ) : (
                <span className="text-[11px] text-ink-muted ml-2">
                  Text search filters the current server page only
                </span>
              )}
            </div>

            {hasActiveFilters && (
              <Button
                variant="ghost"
                size="sm"
                onClick={clearAllFilters}
                leftIcon={<FilterX className="w-3.5 h-3.5" />}
              >
                Clear Filters
              </Button>
            )}
          </div>
        </CardContent>
      </Card>

      {/* Main Table / States */}
      {!orgId ? (
        <Card>
          <CardContent className="py-12 text-center space-y-2">
            <Boxes className="w-7 h-7 text-ink-muted mx-auto" />
            <h3 className="font-display text-base font-semibold text-ink">
              No organization selected
            </h3>
            <p className="text-xs text-ink-secondary max-w-md mx-auto">
              Select or create an organization in the workspace header to inspect cloud resources.
            </p>
          </CardContent>
        </Card>
      ) : !connsLoading && connections.length === 0 ? (
        <Card>
          <CardContent className="py-12 text-center space-y-3">
            <CloudCog className="w-7 h-7 text-ink-muted mx-auto" />
            <h3 className="font-display text-base font-semibold text-ink">
              Connect an AWS account first
            </h3>
            <p className="text-xs text-ink-secondary max-w-md mx-auto">
              You don&apos;t have any cloud connections yet. Connect and verify an AWS IAM role to
              start building your unified resource inventory.
            </p>
            <Link to="/app/connections">
              <Button leftIcon={<Plus className="w-4 h-4" />}>Go to Cloud Connections</Button>
            </Link>
          </CardContent>
        </Card>
      ) : inventoryQuery.isLoading ? (
        <Card>
          <CardContent className="p-4 space-y-3">
            <Skeleton className="h-10 w-full" />
            <Skeleton className="h-12 w-full" />
            <Skeleton className="h-12 w-full" />
            <Skeleton className="h-12 w-full" />
          </CardContent>
        </Card>
      ) : inventoryQuery.isError ? (
        <Card>
          <CardContent className="py-10 text-center space-y-3">
            <AlertCircle className="w-6 h-6 text-danger mx-auto" />
            <div className="text-sm font-medium text-ink">Failed to load cloud inventory</div>
            <p className="text-xs text-ink-secondary">
              {(inventoryQuery.error as unknown as NormalizedApiError | null)?.message ??
                'Unable to reach backend.'}
            </p>
            <Button
              variant="secondary"
              size="sm"
              onClick={() => void inventoryQuery.refetch()}
              leftIcon={<RefreshCw className="w-3.5 h-3.5" />}
            >
              Retry
            </Button>
          </CardContent>
        </Card>
      ) : !pageData || pageData.totalElements === 0 ? (
        <Card>
          <CardContent className="py-12 text-center space-y-3">
            <Boxes className="w-7 h-7 text-ink-muted mx-auto" />
            <h3 className="font-display text-base font-semibold text-ink">
              {totalResourcesCount === 0 && !hasServerFilters
                ? 'No cloud resources discovered yet'
                : 'No resources match your server filters'}
            </h3>
            <p className="text-xs text-ink-secondary max-w-md mx-auto">
              {totalResourcesCount === 0 && !hasServerFilters
                ? 'Run resource discovery from Cloud Connections to populate your AWS inventory.'
                : 'Try adjusting your resource type, connection, lifecycle status, or region filter.'}
            </p>
            {totalResourcesCount === 0 && !hasServerFilters ? (
              <Link to="/app/connections">
                <Button>Discover Cloud Resources</Button>
              </Link>
            ) : (
              <Button variant="secondary" size="sm" onClick={clearAllFilters}>
                Clear Filters
              </Button>
            )}
          </CardContent>
        </Card>
      ) : (
        <Card className="overflow-hidden">
          {visibleResources.length === 0 ? (
            <div className="py-12 px-4 text-center space-y-3">
              <Search className="w-6 h-6 text-ink-muted mx-auto" />
              <h3 className="font-display text-base font-semibold text-ink">
                No matches on page {pageData.page + 1} for &ldquo;{searchQuery.trim()}&rdquo;
              </h3>
              <p className="text-xs text-ink-secondary max-w-md mx-auto">
                Search checks only the {serverResources.length} items loaded on this server page
                {pageData.totalPages > 1
                  ? ` (${pageData.totalElements.toLocaleString()} total across ${pageData.totalPages} pages). Use Previous/Next below to check other pages.`
                  : '.'}
              </p>
              <Button variant="secondary" size="sm" onClick={() => setSearchQuery('')}>
                Clear Search
              </Button>
            </div>
          ) : (
            <>
              {/* Desktop Table */}
              <div className="hidden lg:block overflow-x-auto">
            <table className="w-full text-left border-collapse">
              <thead>
                <tr className="border-b border-border bg-canvas/70 font-mono text-[10.5px] uppercase tracking-wider text-ink-secondary">
                  {(
                    [
                      ['Resource Name', 'resourceName'],
                      ['Resource Type', 'resourceType'],
                    ] as Array<[string, InventorySortField]>
                  ).map(([label, field]) => (
                    <th key={field} className="py-3 px-4">
                      <button
                        type="button"
                        onClick={() => toggleSort(field)}
                        className="inline-flex items-center gap-1 hover:text-ink cursor-pointer"
                      >
                        <span>{label}</span>
                        {sortBy === field ? (
                          <ArrowDownUp className="w-3 h-3 text-accent" />
                        ) : (
                          <ArrowUpDown className="w-3 h-3 opacity-50" />
                        )}
                      </button>
                    </th>
                  ))}
                  <th className="py-3 px-4">Resource ID</th>
                  <th className="py-3 px-4">Provider</th>
                  <th className="py-3 px-4">
                    <button
                      type="button"
                      onClick={() => toggleSort('region')}
                      className="inline-flex items-center gap-1 hover:text-ink cursor-pointer"
                    >
                      <span>Region</span>
                      {sortBy === 'region' ? (
                        <ArrowDownUp className="w-3 h-3 text-accent" />
                      ) : (
                        <ArrowUpDown className="w-3 h-3 opacity-50" />
                      )}
                    </button>
                  </th>
                  <th className="py-3 px-4">
                    <button
                      type="button"
                      onClick={() => toggleSort('lifecycleStatus')}
                      className="inline-flex items-center gap-1 hover:text-ink cursor-pointer"
                    >
                      <span>Lifecycle</span>
                      {sortBy === 'lifecycleStatus' ? (
                        <ArrowDownUp className="w-3 h-3 text-accent" />
                      ) : (
                        <ArrowUpDown className="w-3 h-3 opacity-50" />
                      )}
                    </button>
                  </th>
                  <th className="py-3 px-4">
                    <button
                      type="button"
                      onClick={() => toggleSort('lastSeenAt')}
                      className="inline-flex items-center gap-1 hover:text-ink cursor-pointer"
                    >
                      <span>Last Seen</span>
                      {sortBy === 'lastSeenAt' ? (
                        <ArrowDownUp className="w-3 h-3 text-accent" />
                      ) : (
                        <ArrowUpDown className="w-3 h-3 opacity-50" />
                      )}
                    </button>
                  </th>
                  <th className="py-3 px-4 text-right">Actions</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-border text-xs">
                {visibleResources.map((res: CloudResourceItem) => (
                  <tr
                    key={res.id}
                    tabIndex={0}
                    onClick={() => openResource(res.id)}
                    onKeyDown={(e) => handleRowKeyDown(e, res.id)}
                    className={cn(
                      'hover:bg-canvas/70 focus-visible:bg-accent-soft/50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-workspace/40 transition-colors cursor-pointer',
                      selectedInspectorResourceId === res.id && 'bg-subtle/80',
                    )}
                  >
                    <td className="py-3 px-4 font-medium text-ink">
                      {res.resourceName || res.externalResourceId}
                    </td>
                    <td className="py-3 px-4">
                      <Badge variant="neutral">{res.resourceType}</Badge>
                    </td>
                    <td
                      className="py-3 px-4 font-mono text-[11px] text-ink-secondary max-w-[230px] truncate"
                      title={res.externalResourceId}
                    >
                      {res.externalResourceId}
                    </td>
                    <td className="py-3 px-4 font-mono text-[11px] text-ink-secondary">
                      {res.provider}
                    </td>
                    <td className="py-3 px-4 font-mono text-[11px] text-ink-secondary">
                      {res.region}
                    </td>
                    <td className="py-3 px-4">
                      <Badge variant={lifecycleBadgeVariant(res.lifecycleStatus)} dot>
                        {res.lifecycleStatus}
                      </Badge>
                    </td>
                    <td className="py-3 px-4 font-mono text-[11px] text-ink-secondary">
                      {formatDateTime(res.lastSeenAt)}
                    </td>
                    <td
                      className="py-3 px-4 text-right"
                      onClick={(e) => e.stopPropagation()}
                    >
                      <Button
                        variant="secondary"
                        size="sm"
                        onClick={() => openResource(res.id)}
                        leftIcon={<Eye className="w-3.5 h-3.5" />}
                      >
                        Details
                      </Button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>

          {/* Mobile Responsive Card List */}
          <div className="lg:hidden divide-y divide-border">
            {visibleResources.map((res) => (
              <div
                key={res.id}
                role="button"
                tabIndex={0}
                aria-label={`Inspect ${res.resourceName || res.externalResourceId} (${res.resourceType})`}
                onClick={() => openResource(res.id)}
                onKeyDown={(e) => handleRowKeyDown(e, res.id)}
                className="p-4 space-y-2 hover:bg-canvas/60 focus-visible:bg-accent-soft/50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-workspace/40 transition-colors cursor-pointer"
              >
                <div className="flex items-start justify-between gap-2">
                  <div className="min-w-0">
                    <div className="text-sm font-semibold text-ink truncate">
                      {res.resourceName || res.externalResourceId}
                    </div>
                    <div className="font-mono text-[11px] text-ink-secondary truncate">
                      {res.externalResourceId}
                    </div>
                  </div>
                  <Badge variant={lifecycleBadgeVariant(res.lifecycleStatus)} dot>
                    {res.lifecycleStatus}
                  </Badge>
                </div>
                <div className="flex flex-wrap items-center gap-2 font-mono text-[11px] text-ink-secondary">
                  <Badge variant="neutral">{res.resourceType}</Badge>
                  <span>{res.provider}</span>
                  <span>·</span>
                  <span>{res.region}</span>
                  <span>·</span>
                  <span>Seen: {formatDateTime(res.lastSeenAt)}</span>
                </div>
              </div>
            ))}
              </div>
            </>
          )}

          {/* Pagination Footer */}
          {pageData && (
            <div className="px-4 py-3 border-t border-border bg-canvas/50 flex flex-wrap items-center justify-between gap-3 text-xs text-ink-secondary">
              <div className="flex items-center gap-3">
                <span className="font-mono text-[11px] tabular-nums">
                  Page {pageData.page + 1} of {Math.max(1, pageData.totalPages)} ·{' '}
                  {pageData.totalElements.toLocaleString()} total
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

    </motion.div>
  );
}
