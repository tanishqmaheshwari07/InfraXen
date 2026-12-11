import { useEffect, useMemo, useState, type KeyboardEvent } from 'react';
import { useQuery } from '@tanstack/react-query';
import { motion } from 'framer-motion';
import {
  AlertCircle,
  ArrowDownUp,
  ArrowUpDown,
  CheckCircle2,
  CloudCog,
  Eye,
  FilterX,
  Plus,
  RefreshCw,
  Search,
  ShieldCheck,
} from 'lucide-react';
import { Link, useSearchParams } from 'react-router-dom';
import { FindingDetailsDrawer } from '@/components/validation/FindingDetailsDrawer';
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
import { parseEnumParam, syncUrlSearchParams } from '@/lib/filterParams';
import { cloudConnectionService } from '@/services/cloudConnectionService';
import { dashboardService, type GraphNodeSummary } from '@/services/dashboardService';
import type { LifecycleStatus } from '@/services/inventoryService';
import { topologyService } from '@/services/topologyService';
import {
  validationService,
  type GraphValidationFinding,
} from '@/services/validationService';
import { useAuthStore } from '@/stores/authStore';
import { usePreferencesStore } from '@/stores/preferencesStore';

const LIFECYCLE_OPTIONS: LifecycleStatus[] = ['ACTIVE', 'STALE', 'DELETED'];
const FINDING_TYPES = [
  'DUPLICATE_RELATIONSHIP',
  'DANGLING_RELATIONSHIP',
  'INVALID_RELATIONSHIP_TYPE',
  'INACTIVE_ENDPOINT',
  'ORPHAN_RESOURCE',
] as const;

function severityBadgeVariant(severity: string): BadgeVariant {
  switch (severity.toUpperCase()) {
    case 'ERROR':
      return 'danger';
    case 'WARNING':
      return 'warning';
    case 'INFO':
      return 'accent';
    default:
      return 'neutral';
  }
}

function severityRank(severity: string): number {
  switch (severity.toUpperCase()) {
    case 'ERROR':
      return 0;
    case 'WARNING':
      return 1;
    case 'INFO':
      return 2;
    default:
      return 3;
  }
}

export function GraphValidationPage() {
  const { activeOrganizationId } = useAuthStore();
  const defaultLifecycleFilter = usePreferencesStore((s) => s.defaultLifecycleFilter);
  const [searchParams, setSearchParams] = useSearchParams();

  const rawConnParam = searchParams.get('cloudConnectionId') ?? '';
  const rawLifecycleParam = searchParams.get('lifecycleStatus');
  const lifecycleStatus = parseEnumParam(
    rawLifecycleParam,
    LIFECYCLE_OPTIONS,
    defaultLifecycleFilter,
  );

  const [searchQuery, setSearchQuery] = useState('');
  const [severityFilter, setSeverityFilter] = useState('');
  const [findingTypeFilter, setFindingTypeFilter] = useState('');
  const [sortField, setSortField] = useState<'severity' | 'findingType'>('severity');
  const [sortDirection, setSortDirection] = useState<'asc' | 'desc'>('asc');
  const [selectedFinding, setSelectedFinding] = useState<GraphValidationFinding | null>(null);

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

  const connectionId =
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
    if (
      rawLifecycleParam &&
      !(LIFECYCLE_OPTIONS as readonly string[]).includes(rawLifecycleParam.trim().toUpperCase())
    ) {
      syncUrlSearchParams(setSearchParams, { lifecycleStatus: null });
    }
  }, [rawLifecycleParam, setSearchParams]);

  const validationQuery = useQuery({
    queryKey: ['graph-validation', orgId, connectionId || 'ALL', lifecycleStatus],
    queryFn: () =>
      validationService.validateGraph(orgId!, {
        cloudConnectionId: connectionId || undefined,
        lifecycleStatus,
      }),
    enabled: Boolean(orgId) && (!rawConnParam || (connsFetched && !connsLoading)),
  });

  // Optional node lookup so UUIDs resolve to friendly names & lifecycle status when available
  const graphLookupQuery = useQuery({
    queryKey: ['resource-graph', orgId, connectionId || 'ALL', lifecycleStatus],
    queryFn: () =>
      topologyService.getResourceGraph(orgId!, {
        cloudConnectionId: connectionId || undefined,
        lifecycleStatus,
        limit: 500,
      }),
    enabled: Boolean(orgId) && (!rawConnParam || (connsFetched && !connsLoading)),
  });

  const nodesById = useMemo(() => {
    const map = new Map<string, GraphNodeSummary>();
    (graphLookupQuery.data?.nodes ?? []).forEach((n) => map.set(n.id, n));
    return map;
  }, [graphLookupQuery.data?.nodes]);

  const data = validationQuery.data;

  const filteredFindings = useMemo(() => {
    const items = data?.findings ?? [];
    const q = searchQuery.trim().toLowerCase();

    const filtered = items.filter((finding) => {
      if (severityFilter && finding.severity.toUpperCase() !== severityFilter) {
        return false;
      }
      if (findingTypeFilter && finding.findingType !== findingTypeFilter) {
        return false;
      }
      if (q) {
        const srcName = finding.sourceResourceId
          ? (nodesById.get(finding.sourceResourceId)?.label ?? '').toLowerCase()
          : '';
        const tgtName = finding.targetResourceId
          ? (nodesById.get(finding.targetResourceId)?.label ?? '').toLowerCase()
          : '';
        const matches =
          finding.findingType.toLowerCase().includes(q) ||
          finding.message.toLowerCase().includes(q) ||
          (finding.sourceResourceId ?? '').toLowerCase().includes(q) ||
          (finding.targetResourceId ?? '').toLowerCase().includes(q) ||
          srcName.includes(q) ||
          tgtName.includes(q);
        if (!matches) return false;
      }
      return true;
    });

    return [...filtered].sort((a, b) => {
      const cmp =
        sortField === 'severity'
          ? severityRank(a.severity) - severityRank(b.severity)
          : a.findingType.localeCompare(b.findingType);
      return sortDirection === 'asc' ? cmp : -cmp;
    });
  }, [
    data?.findings,
    searchQuery,
    severityFilter,
    findingTypeFilter,
    sortField,
    sortDirection,
    nodesById,
  ]);

  const hasActiveFilters = Boolean(searchQuery.trim() || severityFilter || findingTypeFilter);

  function clearFilters() {
    setSearchQuery('');
    setSeverityFilter('');
    setFindingTypeFilter('');
  }

  function toggleSort(field: 'severity' | 'findingType') {
    if (sortField === field) {
      setSortDirection((prev) => (prev === 'asc' ? 'desc' : 'asc'));
    } else {
      setSortField(field);
      setSortDirection('asc');
    }
  }

  const lastValidatedText = validationQuery.dataUpdatedAt
    ? new Date(validationQuery.dataUpdatedAt).toLocaleString(undefined, {
        month: 'short',
        day: 'numeric',
        hour: '2-digit',
        minute: '2-digit',
        second: '2-digit',
      })
    : 'Not validated yet';

  const summaryCards = [
    { label: 'Total Findings', value: data?.totalFindings },
    { label: 'Errors', value: data?.countsBySeverity?.ERROR ?? (data ? 0 : undefined) },
    { label: 'Warnings', value: data?.countsBySeverity?.WARNING ?? (data ? 0 : undefined) },
    {
      label: 'Duplicate Relationships',
      value: data?.countsByFindingType?.DUPLICATE_RELATIONSHIP ?? (data ? 0 : undefined),
    },
    {
      label: 'Dangling Relationships',
      value: data?.countsByFindingType?.DANGLING_RELATIONSHIP ?? (data ? 0 : undefined),
    },
    {
      label: 'Invalid Relationship Types',
      value: data?.countsByFindingType?.INVALID_RELATIONSHIP_TYPE ?? (data ? 0 : undefined),
    },
    {
      label: 'Inactive Endpoints',
      value: data?.countsByFindingType?.INACTIVE_ENDPOINT ?? (data ? 0 : undefined),
    },
    {
      label: 'Orphan Resources',
      value: data?.countsByFindingType?.ORPHAN_RESOURCE ?? (data ? 0 : undefined),
    },
  ];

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
            Infrastructure Graph Validation
          </h2>
          <p className="text-sm text-ink-secondary mt-0.5">
            Identify relationship integrity issues and infrastructure anomalies
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-3">
          <span className="font-mono text-[11px] text-ink-secondary">
            Last validated: {lastValidatedText}
          </span>
          {orgId && (
            <Button
              size="sm"
              loading={validationQuery.isFetching}
              onClick={() => void validationQuery.refetch()}
              leftIcon={<RefreshCw className="w-3.5 h-3.5" />}
            >
              Validate Graph
            </Button>
          )}
        </div>
      </div>

      {/* Controls */}
      <Card>
        <CardContent className="p-4 space-y-3">
          <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-4 gap-3">
            <Input
              value={searchQuery}
              onChange={(e) => setSearchQuery(e.target.value)}
              placeholder="Search finding, resource ID, or message..."
              leftIcon={<Search className="w-3.5 h-3.5" />}
            />

            <select
              aria-label="Filter by cloud connection"
              value={connectionId}
              onChange={(e) =>
                syncUrlSearchParams(setSearchParams, { cloudConnectionId: e.target.value || null })
              }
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
              aria-label="Filter by finding type"
              value={findingTypeFilter}
              onChange={(e) => setFindingTypeFilter(e.target.value)}
              className="h-9 rounded-lg bg-surface border border-border px-3 font-mono text-xs text-ink outline-none focus:border-accent"
            >
              <option value="">All Finding Types</option>
              {FINDING_TYPES.map((type) => (
                <option key={type} value={type}>
                  {type}
                </option>
              ))}
            </select>

            <select
              aria-label="Filter by severity"
              value={severityFilter}
              onChange={(e) => setSeverityFilter(e.target.value)}
              className="h-9 rounded-lg bg-surface border border-border px-3 font-mono text-xs text-ink outline-none focus:border-accent"
            >
              <option value="">All Severities</option>
              <option value="ERROR">ERROR</option>
              <option value="WARNING">WARNING</option>
              <option value="INFO">INFO</option>
            </select>
          </div>

          <div className="flex flex-wrap items-center justify-between gap-3 pt-1">
            <div className="flex flex-wrap items-center gap-1.5">
              <span className="text-xs text-ink-secondary mr-1">Lifecycle Scope:</span>
              {LIFECYCLE_OPTIONS.map((status) => (
                <button
                  key={status}
                  type="button"
                  onClick={() => syncUrlSearchParams(setSearchParams, { lifecycleStatus: status })}
                  className={cn(
                    'px-3 py-1 rounded-lg border font-mono text-[11px] font-medium transition-colors cursor-pointer',
                    lifecycleStatus === status
                      ? 'bg-accent text-white border-accent'
                      : 'bg-canvas text-ink-secondary border-border hover:text-ink',
                  )}
                >
                  {status}
                </button>
              ))}
              {data && (
                <span className="font-mono text-[11px] text-ink-secondary ml-2">
                  Evaluated {data.totalNodesEvaluated} nodes · {data.totalRelationshipsEvaluated}{' '}
                  relationships
                </span>
              )}
            </div>

            {hasActiveFilters && (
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

      {/* Summary Cards */}
      <div className="grid grid-cols-2 sm:grid-cols-4 gap-4">
        {summaryCards.map((card) => (
          <Card key={card.label}>
            <CardContent className="p-4">
              <div className="text-xs text-ink-secondary">{card.label}</div>
              {orgId && validationQuery.isLoading ? (
                <Skeleton className="h-7 w-14 mt-2" />
              ) : (
                <div className="font-mono text-2xl font-semibold text-ink tabular-nums mt-1">
                  {orgId && card.value !== undefined ? card.value.toLocaleString() : '—'}
                </div>
              )}
            </CardContent>
          </Card>
        ))}
      </div>

      {/* States & Findings Table */}
      {!orgId ? (
        <Card>
          <CardContent className="py-12 text-center space-y-2">
            <ShieldCheck className="w-7 h-7 text-ink-muted mx-auto" />
            <h3 className="font-display text-base font-semibold text-ink">
              No organization selected
            </h3>
            <p className="text-xs text-ink-secondary">
              Select or create an organization in the top header to run graph integrity checks.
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
              Connect an AWS account and run discovery before validating infrastructure graph
              relationships.
            </p>
            <Link to="/app/connections">
              <Button leftIcon={<Plus className="w-4 h-4" />}>Go to Cloud Connections</Button>
            </Link>
          </CardContent>
        </Card>
      ) : validationQuery.isLoading ? (
        <Card>
          <CardContent className="p-4 space-y-3">
            <Skeleton className="h-10 w-full" />
            <Skeleton className="h-12 w-full" />
            <Skeleton className="h-12 w-full" />
          </CardContent>
        </Card>
      ) : validationQuery.isError ? (
        <Card>
          <CardContent className="py-10 text-center space-y-3">
            <AlertCircle className="w-6 h-6 text-danger mx-auto" />
            <div className="text-sm font-medium text-ink">Graph validation request failed</div>
            <p className="text-xs text-ink-secondary">
              {(validationQuery.error as unknown as NormalizedApiError | null)?.message ??
                'Unable to reach backend.'}
            </p>
            <Button
              variant="secondary"
              size="sm"
              onClick={() => void validationQuery.refetch()}
              leftIcon={<RefreshCw className="w-3.5 h-3.5" />}
            >
              Retry
            </Button>
          </CardContent>
        </Card>
      ) : !data ? (
        <Card>
          <CardContent className="py-12 text-center space-y-3">
            <ShieldCheck className="w-7 h-7 text-ink-muted mx-auto" />
            <h3 className="font-display text-base font-semibold text-ink">
              Graph not yet validated
            </h3>
            <p className="text-xs text-ink-secondary">
              Click Validate Graph to inspect infrastructure relationships for integrity issues.
            </p>
          </CardContent>
        </Card>
      ) : data.totalNodesEvaluated === 0 && data.totalRelationshipsEvaluated === 0 ? (
        <Card>
          <CardContent className="py-12 text-center space-y-3">
            <ShieldCheck className="w-7 h-7 text-ink-muted mx-auto" />
            <h3 className="font-display text-base font-semibold text-ink">
              Empty {lifecycleStatus} graph
            </h3>
            <p className="text-xs text-ink-secondary max-w-md mx-auto">
              There are zero {lifecycleStatus} nodes and zero relationships to validate. Trigger AWS
              discovery from Cloud Connections or switch lifecycle scope.
            </p>
            <Link to="/app/connections">
              <Button size="sm">Open Cloud Connections</Button>
            </Link>
          </CardContent>
        </Card>
      ) : data.totalFindings === 0 ? (
        <Card>
          <CardContent className="py-12 text-center space-y-2.5">
            <div className="w-10 h-10 rounded-full bg-success-bg border border-success-border text-success flex items-center justify-center mx-auto">
              <CheckCircle2 className="w-5 h-5" />
            </div>
            <h3 className="font-display text-base font-semibold text-ink">
              Graph validation passed with zero findings
            </h3>
            <p className="text-xs text-ink-secondary max-w-md mx-auto">
              Evaluated {data.totalNodesEvaluated} {data.lifecycleStatus} nodes and{' '}
              {data.totalRelationshipsEvaluated} relationships with no orphan, dangling, duplicate,
              inactive, or invalid edges detected.
            </p>
          </CardContent>
        </Card>
      ) : filteredFindings.length === 0 ? (
        <Card>
          <CardContent className="py-10 text-center space-y-3">
            <FilterX className="w-6 h-6 text-ink-muted mx-auto" />
            <div className="text-sm font-medium text-ink">No findings match your filters</div>
            <Button variant="secondary" size="sm" onClick={clearFilters}>
              Clear Filters
            </Button>
          </CardContent>
        </Card>
      ) : (
        <Card className="overflow-hidden">
          <div className="overflow-x-auto">
            <table className="w-full text-left border-collapse">
              <thead>
                <tr className="border-b border-border bg-canvas/70 font-mono text-[10.5px] uppercase tracking-wider text-ink-secondary">
                  <th className="py-3 px-4">
                    <button
                      type="button"
                      onClick={() => toggleSort('findingType')}
                      className="inline-flex items-center gap-1 hover:text-ink cursor-pointer"
                    >
                      <span>Finding Type</span>
                      {sortField === 'findingType' ? (
                        <ArrowDownUp className="w-3 h-3 text-accent" />
                      ) : (
                        <ArrowUpDown className="w-3 h-3 opacity-50" />
                      )}
                    </button>
                  </th>
                  <th className="py-3 px-4">
                    <button
                      type="button"
                      onClick={() => toggleSort('severity')}
                      className="inline-flex items-center gap-1 hover:text-ink cursor-pointer"
                    >
                      <span>Severity</span>
                      {sortField === 'severity' ? (
                        <ArrowDownUp className="w-3 h-3 text-accent" />
                      ) : (
                        <ArrowUpDown className="w-3 h-3 opacity-50" />
                      )}
                    </button>
                  </th>
                  <th className="py-3 px-4">Resource</th>
                  <th className="py-3 px-4">Related Resource</th>
                  <th className="py-3 px-4">Description</th>
                  <th className="py-3 px-4">Lifecycle</th>
                  <th className="py-3 px-4 text-right">Details</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-border text-xs">
                {filteredFindings.map((finding, idx) => {
                  const srcNode = finding.sourceResourceId
                    ? nodesById.get(finding.sourceResourceId)
                    : undefined;
                  const tgtNode = finding.targetResourceId
                    ? nodesById.get(finding.targetResourceId)
                    : undefined;

                  return (
                    <tr
                      key={`${finding.findingType}-${finding.sourceResourceId}-${finding.targetResourceId}-${idx}`}
                      tabIndex={0}
                      onClick={() => setSelectedFinding(finding)}
                      onKeyDown={(e: KeyboardEvent<HTMLTableRowElement>) => {
                        if (e.key === 'Enter' || e.key === ' ') {
                          e.preventDefault();
                          setSelectedFinding(finding);
                        }
                      }}
                      className="hover:bg-canvas/70 focus:bg-accent-soft/50 focus:outline-none transition-colors cursor-pointer"
                    >
                      <td className="py-3 px-4">
                        <Badge variant="neutral">{finding.findingType}</Badge>
                      </td>
                      <td className="py-3 px-4">
                        <Badge variant={severityBadgeVariant(finding.severity)} dot>
                          {finding.severity}
                        </Badge>
                      </td>
                      <td className="py-3 px-4 font-mono text-[11px] text-ink">
                        {srcNode ? srcNode.label : finding.sourceResourceId ?? '—'}
                      </td>
                      <td className="py-3 px-4 font-mono text-[11px] text-ink-secondary">
                        {tgtNode ? tgtNode.label : finding.targetResourceId ?? '—'}
                      </td>
                      <td className="py-3 px-4 text-ink-secondary max-w-xs truncate">
                        {finding.message}
                      </td>
                      <td className="py-3 px-4">
                        <Badge variant="neutral">{srcNode?.lifecycleStatus ?? data.lifecycleStatus}</Badge>
                      </td>
                      <td
                        className="py-3 px-4 text-right"
                        onClick={(e) => e.stopPropagation()}
                      >
                        <Button
                          variant="secondary"
                          size="sm"
                          onClick={() => setSelectedFinding(finding)}
                          leftIcon={<Eye className="w-3.5 h-3.5" />}
                        >
                          Inspect
                        </Button>
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        </Card>
      )}

      <FindingDetailsDrawer
        open={Boolean(selectedFinding)}
        finding={selectedFinding}
        nodesById={nodesById}
        onClose={() => setSelectedFinding(null)}
      />
    </motion.div>
  );
}
