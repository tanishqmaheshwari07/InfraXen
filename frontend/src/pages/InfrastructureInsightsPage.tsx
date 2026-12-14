import { useCallback, useEffect, useMemo, useRef, useState, type KeyboardEvent } from 'react';
import { useQuery } from '@tanstack/react-query';
import { motion } from 'framer-motion';
import {
  AlertCircle,
  ArrowDown,
  ArrowUp,
  ArrowUpDown,
  CheckCircle2,
  ChevronLeft,
  ChevronRight,
  FilterX,
  Lightbulb,
  Lock,
  RefreshCw,
} from 'lucide-react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { InsightFindingDrawer } from '@/components/insights/InsightFindingDrawer';
import { InfrastructureHealthOverview } from '@/components/insights/InfrastructureHealthOverview';
import { InfrastructureHealthTrends } from '@/components/insights/InfrastructureHealthTrends';
import { InfrastructureRiskOverview } from '@/components/insights/InfrastructureRiskOverview';
import {
  Badge,
  Button,
  Card,
  CardContent,
  Input,
  Skeleton,
  type BadgeVariant,
} from '@/components/ui';
import { useFindings, useFindingsSummary } from '@/hooks/useFindings';
import { useHealthOverview, useHealthTrends } from '@/hooks/useHealthOverview';
import type { HealthTrendRange } from '@/types/health';
import { useRiskScore } from '@/hooks/useRiskScore';
import { useIsDesktopLg } from '@/hooks/useMediaQuery';
import { useOrganizationRole } from '@/hooks/useOrganizationRole';
import type { NormalizedApiError } from '@/lib/apiClient';
import { cn } from '@/lib/cn';
import { parseAllowedStringParam } from '@/lib/filterParams';
import { cloudConnectionService } from '@/services/cloudConnectionService';
import { dashboardService, type CloudConnectionSummary } from '@/services/dashboardService';
import { useAuthStore } from '@/stores/authStore';
import { useUiStore } from '@/stores/uiStore';
import {
  CLOUD_FINDING_RULE_IDS,
  CLOUD_FINDING_TYPE_LABELS,
  CLOUD_FINDING_TYPES,
  type CloudFindingSeverity,
  type CloudFindingSortField,
  type CloudFindingStatus,
} from '@/types/findings';

const SEVERITY_ORDER: CloudFindingSeverity[] = ['CRITICAL', 'HIGH', 'MEDIUM', 'LOW', 'INFO'];
const STATUS_OPTIONS: CloudFindingStatus[] = ['OPEN', 'ACKNOWLEDGED', 'RESOLVED'];

const SEVERITY_LABELS: Record<CloudFindingSeverity, string> = {
  CRITICAL: 'Critical',
  HIGH: 'High',
  MEDIUM: 'Medium',
  LOW: 'Low',
  INFO: 'Info',
};

const STATUS_LABELS: Record<CloudFindingStatus, string> = {
  OPEN: 'Open',
  ACKNOWLEDGED: 'Acknowledged',
  RESOLVED: 'Resolved',
};

const FINDING_TYPE_LABELS = CLOUD_FINDING_TYPE_LABELS;

const PAGE_SIZE_OPTIONS = [10, 20, 50, 100] as const;

const SORT_FIELD_OPTIONS: Array<{ value: CloudFindingSortField; label: string }> = [
  { value: 'lastDetectedAt', label: 'Last Detected' },
  { value: 'firstDetectedAt', label: 'First Detected' },
  { value: 'lastEvaluatedAt', label: 'Last Evaluated' },
  { value: 'severity', label: 'Severity' },
  { value: 'status', label: 'Status' },
  { value: 'createdAt', label: 'Created' },
  { value: 'updatedAt', label: 'Updated' },
];

const DEFAULT_PAGE = 0;
const DEFAULT_SIZE = 20;
const DEFAULT_SORT_BY: CloudFindingSortField = 'lastDetectedAt';
const DEFAULT_DIRECTION: 'asc' | 'desc' = 'desc';

const UUID_REGEX = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const RULE_ID_REGEX = /^[A-Za-z0-9_]+$/;

function parsePageParam(raw: string | null): number {
  if (!raw) return DEFAULT_PAGE;
  const parsed = Number.parseInt(raw, 10);
  return Number.isFinite(parsed) && parsed >= 0 ? parsed : DEFAULT_PAGE;
}

function parseSizeParam(raw: string | null): number {
  if (!raw) return DEFAULT_SIZE;
  const parsed = Number.parseInt(raw, 10);
  return (PAGE_SIZE_OPTIONS as readonly number[]).includes(parsed) ? parsed : DEFAULT_SIZE;
}

function parseSortByParam(raw: string | null): CloudFindingSortField {
  if (!raw) return DEFAULT_SORT_BY;
  const trimmed = raw.trim();
  const match = SORT_FIELD_OPTIONS.find((opt) => opt.value === trimmed);
  return match ? match.value : DEFAULT_SORT_BY;
}

function parseDirectionParam(raw: string | null): 'asc' | 'desc' {
  if (!raw) return DEFAULT_DIRECTION;
  const normalized = raw.trim().toLowerCase();
  return normalized === 'asc' || normalized === 'desc' ? normalized : DEFAULT_DIRECTION;
}

function parseUuidParam(raw: string | null): string {
  if (!raw) return '';
  const trimmed = raw.trim();
  return UUID_REGEX.test(trimmed) ? trimmed : '';
}

function parseRuleIdParam(raw: string | null): string {
  if (!raw) return '';
  const trimmed = raw.trim().toUpperCase();
  return trimmed.length <= 100 && RULE_ID_REGEX.test(trimmed) ? trimmed : '';
}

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

function formatFindingType(type: string): string {
  return type
    .toLowerCase()
    .split('_')
    .filter(Boolean)
    .map((part) => part.charAt(0).toUpperCase() + part.slice(1))
    .join(' ');
}

export function InfrastructureInsightsPage() {
  const { activeOrganizationId } = useAuthStore();
  const selectResource = useUiStore((s) => s.selectResource);
  const isDesktopLg = useIsDesktopLg();
  const navigate = useNavigate();
  const [searchParams, setSearchParams] = useSearchParams();
  const [selectedFindingId, setSelectedFindingId] = useState<string | null>(null);

  const committedSearchStr = searchParams.toString();
  const latestSearchParamsRef = useRef(new URLSearchParams(committedSearchStr));
  const pendingTargetRef = useRef<string | null>(null);

  useEffect(() => {
    if (pendingTargetRef.current === null || committedSearchStr === pendingTargetRef.current) {
      pendingTargetRef.current = null;
      latestSearchParamsRef.current = new URLSearchParams(committedSearchStr);
    }
  }, [committedSearchStr]);

  const applySearchParams = useCallback(
    (updates: Record<string, string | null | undefined>) => {
      const next = new URLSearchParams(latestSearchParamsRef.current);
      for (const [key, value] of Object.entries(updates)) {
        const clean = value?.trim();
        if (clean) {
          next.set(key, clean);
        } else {
          next.delete(key);
        }
      }
      const nextStr = next.toString();
      if (nextStr !== latestSearchParamsRef.current.toString()) {
        latestSearchParamsRef.current = next;
        pendingTargetRef.current = nextStr;
        setSearchParams(next, { replace: true });
      }
    },
    [setSearchParams],
  );

  const page = parsePageParam(searchParams.get('page'));
  const size = parseSizeParam(searchParams.get('size'));
  const sortBy = parseSortByParam(searchParams.get('sortBy'));
  const direction = parseDirectionParam(searchParams.get('direction'));

  const rawSeverityParam = searchParams.get('severity');
  const rawStatusParam = searchParams.get('status');
  const rawFindingTypeParam = searchParams.get('findingType');
  const rawConnParam = searchParams.get('cloudConnectionId') ?? '';
  const rawResourceIdParam = searchParams.get('resourceId');
  const rawRuleIdParam = searchParams.get('ruleId');

  const severityFilter = parseAllowedStringParam(
    rawSeverityParam,
    SEVERITY_ORDER,
  ) as CloudFindingSeverity | '';
  const statusFilter = parseAllowedStringParam(
    rawStatusParam,
    STATUS_OPTIONS,
  ) as CloudFindingStatus | '';
  const findingTypeFilter = parseAllowedStringParam(rawFindingTypeParam, CLOUD_FINDING_TYPES);
  const resourceIdFilter = parseUuidParam(rawResourceIdParam);
  const ruleIdFilter = parseRuleIdParam(rawRuleIdParam);

  const [resourceIdInput, setResourceIdInput] = useState(resourceIdFilter);
  const [ruleIdInput, setRuleIdInput] = useState(ruleIdFilter);

  useEffect(() => {
    setResourceIdInput(resourceIdFilter);
  }, [resourceIdFilter]);

  useEffect(() => {
    setRuleIdInput(ruleIdFilter);
  }, [ruleIdFilter]);

  const { data: organizations = [] } = useQuery({
    queryKey: ['organizations'],
    queryFn: dashboardService.getOrganizations,
  });

  const activeOrg = organizations.find((o) => o.id === activeOrganizationId) ?? null;
  const orgId = activeOrg?.id ?? null;
  const { role, canManageCloud, isMemberOnly } = useOrganizationRole(orgId);

  const {
    data: connections = [],
    isLoading: connsLoading,
    isError: connsError,
    isFetched: connsFetched,
    refetch: refetchConnections,
  } = useQuery({
    queryKey: ['cloud-connections', orgId],
    queryFn: () => cloudConnectionService.getConnections(orgId!),
    enabled: Boolean(orgId),
  });

  const connectionsById = useMemo(() => {
    const map = new Map<string, CloudConnectionSummary>();
    connections.forEach((c) => map.set(c.id, c));
    return map;
  }, [connections]);

  const connectionFilter =
    !rawConnParam ||
    !orgId ||
    !connsFetched ||
    connsLoading ||
    connsError ||
    connections.some((c) => c.id === rawConnParam)
      ? rawConnParam
      : '';

  useEffect(() => {
    if (
      Boolean(orgId) &&
      connsFetched &&
      !connsLoading &&
      !connsError &&
      rawConnParam &&
      !connections.some((c) => c.id === rawConnParam)
    ) {
      applySearchParams({ cloudConnectionId: null, page: null });
    }
  }, [orgId, connsFetched, connsLoading, connsError, connections, rawConnParam, applySearchParams]);

  useEffect(() => {
    const invalidSeverity = Boolean(rawSeverityParam) && !severityFilter;
    const invalidStatus = Boolean(rawStatusParam) && !statusFilter;
    const invalidFindingType = Boolean(rawFindingTypeParam) && !findingTypeFilter;
    const invalidResourceId = Boolean(rawResourceIdParam) && !resourceIdFilter;
    const invalidRuleId = Boolean(rawRuleIdParam) && !ruleIdFilter;

    if (
      invalidSeverity ||
      invalidStatus ||
      invalidFindingType ||
      invalidResourceId ||
      invalidRuleId
    ) {
      applySearchParams({
        ...(invalidSeverity ? { severity: null } : {}),
        ...(invalidStatus ? { status: null } : {}),
        ...(invalidFindingType ? { findingType: null } : {}),
        ...(invalidResourceId ? { resourceId: null } : {}),
        ...(invalidRuleId ? { ruleId: null } : {}),
      });
    }
  }, [
    rawSeverityParam,
    rawStatusParam,
    rawFindingTypeParam,
    rawResourceIdParam,
    rawRuleIdParam,
    severityFilter,
    statusFilter,
    findingTypeFilter,
    resourceIdFilter,
    ruleIdFilter,
    applySearchParams,
  ]);

  const [trendRange, setTrendRange] = useState<HealthTrendRange>('30d');
  const prevOrgIdRef = useRef<string | null>(orgId);
  useEffect(() => {
    const prev = prevOrgIdRef.current;
    prevOrgIdRef.current = orgId;
    if (prev && orgId && prev !== orgId) {
      setSelectedFindingId(null);
      setResourceIdInput('');
      setRuleIdInput('');
      setTrendRange('30d');
      applySearchParams({
        page: null,
        size: null,
        sortBy: null,
        direction: null,
        severity: null,
        status: null,
        findingType: null,
        cloudConnectionId: null,
        resourceId: null,
        ruleId: null,
      });
    }
  }, [orgId, applySearchParams]);

  const connectionsReadyForParam = !rawConnParam || (connsFetched && !connsLoading && !connsError);

  const healthQuery = useHealthOverview(
    orgId,
    connectionFilter || null,
    connectionsReadyForParam,
  );

  const healthTrendsQuery = useHealthTrends(
    orgId,
    connectionFilter || null,
    trendRange,
    connectionsReadyForParam,
  );

  const summaryQuery = useFindingsSummary(
    orgId,
    connectionFilter || null,
    connectionsReadyForParam,
  );

  const riskScoreQuery = useRiskScore(
    orgId,
    connectionFilter || null,
    connectionsReadyForParam,
  );

  const findingsQuery = useFindings(
    orgId,
    {
      cloudConnectionId: connectionFilter || undefined,
      resourceId: resourceIdFilter || undefined,
      severity: severityFilter || undefined,
      status: statusFilter || undefined,
      findingType: findingTypeFilter || undefined,
      ruleId: ruleIdFilter || undefined,
      page,
      size,
      sortBy,
      direction,
    },
    connectionsReadyForParam,
  );

  const summary = summaryQuery.data;
  const pageData = findingsQuery.data;
  const findings = pageData?.content ?? [];
  const isWaitingForConnections = Boolean(orgId) && !connectionsReadyForParam && !connsError;
  const isHealthLoading = healthQuery.isLoading || isWaitingForConnections;
  const isHealthTrendsLoading = healthTrendsQuery.isLoading || isWaitingForConnections;
  const isRiskLoading = riskScoreQuery.isLoading || isWaitingForConnections;
  const isSummaryLoading = summaryQuery.isLoading || isWaitingForConnections;
  const isFindingsLoading = findingsQuery.isLoading || isWaitingForConnections;
  const isRefreshing =
    healthQuery.isFetching ||
    healthTrendsQuery.isFetching ||
    riskScoreQuery.isFetching ||
    summaryQuery.isFetching ||
    findingsQuery.isFetching;
  const isPaginatingOrSorting = findingsQuery.isFetching && !isFindingsLoading;

  const trimmedResourceInput = resourceIdInput.trim();
  const resourceInputInvalid =
    Boolean(trimmedResourceInput) && !UUID_REGEX.test(trimmedResourceInput);

  const trimmedRuleInput = ruleIdInput.trim();
  const ruleInputInvalid =
    Boolean(trimmedRuleInput) &&
    (trimmedRuleInput.length > 100 || !RULE_ID_REGEX.test(trimmedRuleInput));

  const activeFilterCount = [
    severityFilter,
    statusFilter,
    findingTypeFilter,
    connectionFilter,
    resourceIdFilter,
    ruleIdFilter,
  ].filter(Boolean).length;

  const hasActiveFilters =
    activeFilterCount > 0 || Boolean(trimmedResourceInput) || Boolean(trimmedRuleInput);

  function handleRefreshAll() {
    void healthQuery.refetch();
    void healthTrendsQuery.refetch();
    void riskScoreQuery.refetch();
    void summaryQuery.refetch();
    void findingsQuery.refetch();
  }

  function handleFilterChange(updates: Record<string, string | null | undefined>) {
    applySearchParams({
      ...updates,
      page: null,
    });
  }

  function handleResourceIdInputChange(value: string) {
    setResourceIdInput(value);
    const trimmed = value.trim();
    if (!trimmed) {
      if (resourceIdFilter) {
        handleFilterChange({ resourceId: null });
      }
      return;
    }
    if (UUID_REGEX.test(trimmed)) {
      handleFilterChange({ resourceId: trimmed });
    }
  }

  function handleRuleIdInputChange(value: string) {
    setRuleIdInput(value);
    const trimmed = value.trim();
    if (!trimmed) {
      if (ruleIdFilter) {
        handleFilterChange({ ruleId: null });
      }
      return;
    }
    if (trimmed.length <= 100 && RULE_ID_REGEX.test(trimmed)) {
      handleFilterChange({ ruleId: trimmed.toUpperCase() });
    }
  }

  function handleViewResource(resourceId: string, cloudConnectionId: string) {
    selectResource(resourceId, isDesktopLg);
    setSelectedFindingId(null);
    navigate(
      `/app/resources?cloudConnectionId=${encodeURIComponent(cloudConnectionId)}&resourceId=${encodeURIComponent(resourceId)}`,
    );
  }

  function clearAllFilters() {
    setResourceIdInput('');
    setRuleIdInput('');
    applySearchParams({
      severity: null,
      status: null,
      findingType: null,
      cloudConnectionId: null,
      resourceId: null,
      ruleId: null,
      page: null,
    });
  }

  function setPage(nextPage: number) {
    const safePage = Math.max(0, nextPage);
    applySearchParams({
      page: safePage === DEFAULT_PAGE ? null : String(safePage),
    });
  }

  function handleSizeChange(nextSize: number) {
    applySearchParams({
      page: null,
      size: nextSize === DEFAULT_SIZE ? null : String(nextSize),
    });
  }

  function handleSortFieldChange(nextSortBy: CloudFindingSortField) {
    applySearchParams({
      page: null,
      sortBy: nextSortBy === DEFAULT_SORT_BY ? null : nextSortBy,
    });
  }

  function handleDirectionToggle() {
    const nextDirection = direction === 'asc' ? 'desc' : 'asc';
    applySearchParams({
      page: null,
      direction: nextDirection === DEFAULT_DIRECTION ? null : nextDirection,
    });
  }

  function toggleColumnSort(field: CloudFindingSortField) {
    if (sortBy === field) {
      const nextDirection = direction === 'asc' ? 'desc' : 'asc';
      applySearchParams({
        page: null,
        direction: nextDirection === DEFAULT_DIRECTION ? null : nextDirection,
      });
    } else {
      applySearchParams({
        page: null,
        sortBy: field === DEFAULT_SORT_BY ? null : field,
        direction: null,
      });
    }
  }

  function renderSortIcon(field: CloudFindingSortField) {
    if (sortBy !== field) {
      return <ArrowUpDown className="w-3 h-3 opacity-50" />;
    }
    return direction === 'asc' ? (
      <ArrowUp className="w-3 h-3 text-accent" />
    ) : (
      <ArrowDown className="w-3 h-3 text-accent" />
    );
  }

  function getAriaSort(field: CloudFindingSortField): 'ascending' | 'descending' | 'none' {
    if (sortBy !== field) return 'none';
    return direction === 'asc' ? 'ascending' : 'descending';
  }

  const summaryCards = [
    { label: 'Total Findings', value: summary?.totalFindings },
    { label: 'Open Findings', value: summary?.countsByStatus?.OPEN ?? (summary ? 0 : undefined) },
    {
      label: 'Acknowledged Findings',
      value: summary?.countsByStatus?.ACKNOWLEDGED ?? (summary ? 0 : undefined),
    },
    {
      label: 'Resolved Findings',
      value: summary?.countsByStatus?.RESOLVED ?? (summary ? 0 : undefined),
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
            Infrastructure Insights
          </h2>
          <p className="text-sm text-ink-secondary mt-0.5">
            Deterministic observations across discovered cloud inventory, topology, and sync health
          </p>
        </div>

        {orgId && (
          <Button
            size="sm"
            variant="secondary"
            loading={isRefreshing}
            onClick={handleRefreshAll}
            leftIcon={<RefreshCw className="w-3.5 h-3.5" />}
          >
            Refresh
          </Button>
        )}
      </div>

      {!orgId ? (
        <Card>
          <CardContent className="p-8 text-center space-y-2">
            <Lightbulb className="w-6 h-6 text-ink-muted mx-auto" />
            <div className="text-sm font-medium text-ink">No organization selected</div>
            <p className="text-xs text-ink-secondary">
              Select an organization in the workspace header to inspect infrastructure insights.
            </p>
          </CardContent>
        </Card>
      ) : (
        <>
          {isMemberOnly && (
            <div
              role="status"
              className="rounded-xl bg-surface border border-hairline px-4 py-3 text-xs text-ink-body flex items-center gap-2.5 surface-card"
            >
              <Lock className="w-3.5 h-3.5 text-ink-muted shrink-0" />
              <span>
                Signed in with <span className="font-mono font-semibold text-ink">{role}</span>{' '}
                read-only access. Inspecting findings is allowed; acknowledging, resolving, or
                reopening findings requires{' '}
                <span className="font-mono font-semibold text-ink">ADMIN</span> or{' '}
                <span className="font-mono font-semibold text-ink">OWNER</span> role.
              </span>
            </div>
          )}

          {/* Infrastructure Health Overview */}
          <InfrastructureHealthOverview
            data={healthQuery.data}
            isLoading={isHealthLoading}
            isError={healthQuery.isError}
            error={healthQuery.error}
            isConnectionScoped={Boolean(connectionFilter)}
            selectedConnectionName={
              connectionFilter ? (connectionsById.get(connectionFilter)?.connectionName ?? null) : null
            }
            onRetry={() => void healthQuery.refetch()}
            onFilterFindings={({ status, severity }) =>
              handleFilterChange({
                ...(status !== undefined ? { status } : {}),
                ...(severity !== undefined ? { severity } : {}),
              })
            }
          />

          {/* Infrastructure Health Trends */}
          <InfrastructureHealthTrends
            data={healthTrendsQuery.data}
            isLoading={isHealthTrendsLoading}
            isError={healthTrendsQuery.isError}
            error={healthTrendsQuery.error}
            range={trendRange}
            onRangeChange={setTrendRange}
            onRetry={() => void healthTrendsQuery.refetch()}
            isConnectionScoped={Boolean(connectionFilter)}
            selectedConnectionName={
              connectionFilter ? (connectionsById.get(connectionFilter)?.connectionName ?? null) : null
            }
          />

          {/* Infrastructure Risk Overview */}
          <InfrastructureRiskOverview
            data={riskScoreQuery.data}
            isLoading={isRiskLoading}
            isError={riskScoreQuery.isError}
            error={riskScoreQuery.error}
            isConnectionScoped={Boolean(connectionFilter)}
            selectedConnectionName={
              connectionFilter ? (connectionsById.get(connectionFilter)?.connectionName ?? null) : null
            }
            onRetry={() => void riskScoreQuery.refetch()}
            onSelectFinding={(findingId) => setSelectedFindingId(findingId)}
            onSelectConnection={(connId) => handleFilterChange({ cloudConnectionId: connId })}
          />

          {/* Summary Cards & Severity Breakdown */}
          {isSummaryLoading ? (
            <div className="space-y-3" aria-label="Loading findings summary">
              <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-4">
                {Array.from({ length: 4 }).map((_, i) => (
                  <Card key={i}>
                    <CardContent className="p-4 space-y-2">
                      <Skeleton className="h-3.5 w-28" />
                      <Skeleton className="h-7 w-14" />
                    </CardContent>
                  </Card>
                ))}
              </div>
              <Card>
                <CardContent className="p-4 flex flex-wrap gap-3">
                  {Array.from({ length: 5 }).map((_, i) => (
                    <Skeleton key={i} className="h-6 w-20" />
                  ))}
                </CardContent>
              </Card>
            </div>
          ) : summaryQuery.isError ? (
            <Card>
              <CardContent className="p-5 flex flex-col sm:flex-row sm:items-center justify-between gap-4">
                <div className="flex items-start gap-2.5 text-sm text-danger">
                  <AlertCircle className="w-4 h-4 shrink-0 mt-0.5" />
                  <div>
                    <div className="font-medium">Unable to load findings summary</div>
                    <div className="text-xs text-ink-secondary mt-0.5">
                      {(summaryQuery.error as unknown as NormalizedApiError | null)?.message ??
                        'An unexpected error occurred while fetching summary counts.'}
                    </div>
                  </div>
                </div>
                <Button
                  size="sm"
                  variant="secondary"
                  onClick={() => void summaryQuery.refetch()}
                  leftIcon={<RefreshCw className="w-3.5 h-3.5" />}
                >
                  Retry Summary
                </Button>
              </CardContent>
            </Card>
          ) : (
            <div className="space-y-3">
              <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-4">
                {summaryCards.map((item) => (
                  <Card key={item.label}>
                    <CardContent className="p-4">
                      <div className="font-mono text-[11px] uppercase tracking-wider text-ink-secondary">
                        {item.label}
                      </div>
                      <div className="font-display text-2xl font-bold text-ink mt-1">
                        {item.value ?? 0}
                      </div>
                    </CardContent>
                  </Card>
                ))}
              </div>

              <Card>
                <CardContent className="px-4 py-3 flex flex-wrap items-center justify-between gap-3">
                  <span className="font-mono text-[11px] uppercase tracking-wider text-ink-secondary">
                    Severity Breakdown
                  </span>
                  <div className="flex flex-wrap items-center gap-2.5">
                    {SEVERITY_ORDER.map((sev) => (
                      <div
                        key={sev}
                        className="inline-flex items-center gap-1.5 px-2.5 py-1 rounded-md bg-canvas border border-hairline"
                      >
                        <Badge variant={severityBadgeVariant(sev)} dot>
                          {SEVERITY_LABELS[sev]}
                        </Badge>
                        <span className="font-mono text-xs font-semibold text-ink">
                          {summary?.countsBySeverity?.[sev] ?? 0}
                        </span>
                      </div>
                    ))}
                  </div>
                </CardContent>
              </Card>
            </div>
          )}

          {/* Filter Toolbar */}
          <Card>
            <CardContent className="p-4 space-y-3">
              <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-6 gap-3">
                <select
                  aria-label="Filter by severity"
                  value={severityFilter}
                  onChange={(e) =>
                    handleFilterChange({ severity: e.target.value || null })
                  }
                  className="h-9 rounded-lg bg-surface border border-border px-3 text-xs text-ink outline-none focus:border-accent"
                >
                  <option value="">All Severities</option>
                  {SEVERITY_ORDER.map((sev) => (
                    <option key={sev} value={sev}>
                      {SEVERITY_LABELS[sev]} ({sev})
                    </option>
                  ))}
                </select>

                <select
                  aria-label="Filter by status"
                  value={statusFilter}
                  onChange={(e) =>
                    handleFilterChange({ status: e.target.value || null })
                  }
                  className="h-9 rounded-lg bg-surface border border-border px-3 text-xs text-ink outline-none focus:border-accent"
                >
                  <option value="">All Statuses</option>
                  {STATUS_OPTIONS.map((status) => (
                    <option key={status} value={status}>
                      {STATUS_LABELS[status]}
                    </option>
                  ))}
                </select>

                <select
                  aria-label="Filter by finding type"
                  value={findingTypeFilter}
                  onChange={(e) =>
                    handleFilterChange({ findingType: e.target.value || null })
                  }
                  className="h-9 rounded-lg bg-surface border border-border px-3 text-xs text-ink outline-none focus:border-accent"
                >
                  <option value="">All Finding Types</option>
                  {CLOUD_FINDING_TYPES.map((type) => (
                    <option key={type} value={type}>
                      {FINDING_TYPE_LABELS[type]}
                    </option>
                  ))}
                </select>

                <select
                  aria-label="Filter by cloud connection"
                  value={connectionFilter}
                  disabled={connsLoading}
                  onChange={(e) =>
                    handleFilterChange({ cloudConnectionId: e.target.value || null })
                  }
                  className="h-9 rounded-lg bg-surface border border-border px-3 text-xs text-ink outline-none focus:border-accent disabled:opacity-60"
                >
                  <option value="">
                    {connsLoading ? 'Loading connections...' : 'All Connections'}
                  </option>
                  {connections.map((conn) => (
                    <option key={conn.id} value={conn.id}>
                      {conn.connectionName} ({conn.provider} · {conn.region})
                    </option>
                  ))}
                </select>

                <Input
                  aria-label="Filter by resource ID"
                  value={resourceIdInput}
                  onChange={(e) => handleResourceIdInputChange(e.target.value)}
                  placeholder="Resource UUID..."
                  error={resourceInputInvalid ? 'Enter a valid resource UUID' : undefined}
                />

                <Input
                  aria-label="Filter by rule ID"
                  list="finding-rule-id-options"
                  value={ruleIdInput}
                  onChange={(e) => handleRuleIdInputChange(e.target.value)}
                  placeholder="Rule ID (e.g. EC2_PUBLIC_...)"
                  error={
                    ruleInputInvalid
                      ? 'Use letters, numbers, and underscores only'
                      : undefined
                  }
                />
                <datalist id="finding-rule-id-options">
                  {CLOUD_FINDING_RULE_IDS.map((rule) => (
                    <option key={rule} value={rule} />
                  ))}
                </datalist>
              </div>

              {connsError && (
                <div className="flex items-center justify-between gap-3 rounded-lg border border-border bg-canvas px-3 py-2 text-xs text-danger">
                  <span>Unable to load organization cloud connections.</span>
                  <Button
                    size="sm"
                    variant="secondary"
                    onClick={() => void refetchConnections()}
                  >
                    Retry Connections
                  </Button>
                </div>
              )}

              <div className="flex flex-wrap items-center justify-between gap-2 pt-0.5">
                <div className="flex flex-wrap items-center gap-2 text-xs text-ink-secondary">
                  {activeFilterCount > 0 ? (
                    <Badge variant="accent">
                      {activeFilterCount} active {activeFilterCount === 1 ? 'filter' : 'filters'}
                    </Badge>
                  ) : (
                    <span>Showing all findings for active organization</span>
                  )}
                </div>

                {hasActiveFilters && (
                  <Button
                    size="sm"
                    variant="ghost"
                    onClick={clearAllFilters}
                    leftIcon={<FilterX className="w-3.5 h-3.5" />}
                  >
                    Clear Filters
                  </Button>
                )}
              </div>
            </CardContent>
          </Card>

          {/* Findings Table with Server-Side Pagination & Sorting */}
          <Card>
            <div className="px-5 py-3.5 border-b border-border flex flex-col sm:flex-row sm:items-center justify-between gap-3">
              <div>
                <h3 className="font-display text-sm font-semibold text-ink">
                  Recent Findings
                </h3>
                <p className="text-xs text-ink-secondary">
                  Latest persisted findings evaluated from synced cloud resources
                </p>
              </div>

              <div className="flex flex-wrap items-center gap-2.5">
                {isPaginatingOrSorting && (
                  <span
                    aria-live="polite"
                    className="inline-flex items-center gap-1.5 font-mono text-[11px] text-accent"
                  >
                    <RefreshCw className="w-3 h-3 animate-spin" />
                    Updating...
                  </span>
                )}

                <div className="flex items-center gap-1.5">
                  <label
                    htmlFor="findings-sort-by"
                    className="font-mono text-[11px] text-ink-secondary"
                  >
                    Sort:
                  </label>
                  <select
                    id="findings-sort-by"
                    aria-label="Sort findings by"
                    value={sortBy}
                    onChange={(e) =>
                      handleSortFieldChange(e.target.value as CloudFindingSortField)
                    }
                    className="h-7 rounded-md bg-surface border border-border px-2 font-mono text-[11px] text-ink outline-none focus:border-accent"
                  >
                    {SORT_FIELD_OPTIONS.map((opt) => (
                      <option key={opt.value} value={opt.value}>
                        {opt.label}
                      </option>
                    ))}
                  </select>

                  <Button
                    size="sm"
                    variant="secondary"
                    onClick={handleDirectionToggle}
                    aria-label={`Sort direction: ${direction === 'asc' ? 'ascending' : 'descending'}`}
                    title={
                      direction === 'asc'
                        ? 'Ascending (click to switch)'
                        : 'Descending (click to switch)'
                    }
                    className="h-7 px-2 font-mono text-[11px]"
                    leftIcon={
                      direction === 'asc' ? (
                        <ArrowUp className="w-3 h-3" />
                      ) : (
                        <ArrowDown className="w-3 h-3" />
                      )
                    }
                  >
                    {direction.toUpperCase()}
                  </Button>
                </div>

                {pageData && (
                  <span className="font-mono text-[11px] text-ink-secondary tabular-nums">
                    Showing {findings.length} of {pageData.totalElements.toLocaleString()}
                  </span>
                )}
              </div>
            </div>

            {isFindingsLoading ? (
              <CardContent className="p-5 space-y-3" aria-label="Loading findings list">
                {Array.from({ length: 4 }).map((_, i) => (
                  <div key={i} className="flex items-center justify-between gap-4 py-1.5">
                    <Skeleton className="h-4 w-64" />
                    <div className="flex items-center gap-3">
                      <Skeleton className="h-5 w-16" />
                      <Skeleton className="h-5 w-24" />
                      <Skeleton className="h-5 w-16" />
                    </div>
                  </div>
                ))}
              </CardContent>
            ) : findingsQuery.isError ? (
              <CardContent className="p-6 flex flex-col sm:flex-row sm:items-center justify-between gap-4">
                <div className="flex items-start gap-2.5 text-sm text-danger">
                  <AlertCircle className="w-4 h-4 shrink-0 mt-0.5" />
                  <div>
                    <div className="font-medium">Unable to load findings list</div>
                    <div className="text-xs text-ink-secondary mt-0.5">
                      {(findingsQuery.error as unknown as NormalizedApiError | null)?.message ??
                        'An unexpected error occurred while fetching infrastructure findings.'}
                    </div>
                  </div>
                </div>
                <Button
                  size="sm"
                  variant="secondary"
                  onClick={() => void findingsQuery.refetch()}
                  leftIcon={<RefreshCw className="w-3.5 h-3.5" />}
                >
                  Retry Findings
                </Button>
              </CardContent>
            ) : findings.length === 0 ? (
              activeFilterCount > 0 ? (
                <CardContent className="p-10 text-center space-y-3">
                  <FilterX className="w-6 h-6 text-ink-muted mx-auto" />
                  <div className="text-sm font-semibold text-ink">
                    No findings match the active filters
                  </div>
                  <p className="text-xs text-ink-secondary max-w-md mx-auto">
                    Adjust or clear your severity, status, finding type, connection, resource, or
                    rule filters to view other findings.
                  </p>
                  <Button
                    size="sm"
                    variant="secondary"
                    onClick={clearAllFilters}
                    leftIcon={<FilterX className="w-3.5 h-3.5" />}
                  >
                    Clear Filters
                  </Button>
                </CardContent>
              ) : (
                <CardContent className="p-10 text-center space-y-2">
                  <CheckCircle2 className="w-6 h-6 text-success mx-auto" />
                  <div className="text-sm font-semibold text-ink">No findings recorded</div>
                  <p className="text-xs text-ink-secondary max-w-md mx-auto">
                    No infrastructure observations have been detected for this organization. Run a
                    cloud discovery sync to evaluate updated inventory.
                  </p>
                </CardContent>
              )
            ) : (
              <div
                className={cn(
                  'overflow-x-auto transition-opacity duration-150',
                  isPaginatingOrSorting && 'opacity-70',
                )}
              >
                <table className="w-full text-left border-collapse">
                  <thead>
                    <tr className="border-b border-border bg-canvas/60 font-mono text-[10.5px] uppercase tracking-wider text-ink-secondary">
                      <th className="py-2.5 px-5 font-medium">Finding</th>
                      <th className="py-2.5 px-4 font-medium" aria-sort={getAriaSort('severity')}>
                        <button
                          type="button"
                          onClick={() => toggleColumnSort('severity')}
                          aria-label="Sort by severity"
                          className="inline-flex items-center gap-1 hover:text-ink cursor-pointer"
                        >
                          <span>Severity</span>
                          {renderSortIcon('severity')}
                        </button>
                      </th>
                      <th className="py-2.5 px-4 font-medium">Finding Type</th>
                      <th className="py-2.5 px-4 font-medium" aria-sort={getAriaSort('status')}>
                        <button
                          type="button"
                          onClick={() => toggleColumnSort('status')}
                          aria-label="Sort by status"
                          className="inline-flex items-center gap-1 hover:text-ink cursor-pointer"
                        >
                          <span>Status</span>
                          {renderSortIcon('status')}
                        </button>
                      </th>
                      <th
                        className="py-2.5 px-5 font-medium text-right"
                        aria-sort={getAriaSort('lastDetectedAt')}
                      >
                        <button
                          type="button"
                          onClick={() => toggleColumnSort('lastDetectedAt')}
                          aria-label="Sort by last detected"
                          className="inline-flex items-center justify-end gap-1 hover:text-ink cursor-pointer ml-auto"
                        >
                          <span>Last Detected</span>
                          {renderSortIcon('lastDetectedAt')}
                        </button>
                      </th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-border text-xs">
                    {findings.map((finding) => {
                      const isSelected = selectedFindingId === finding.id;
                      return (
                        <tr
                          key={finding.id}
                          tabIndex={0}
                          aria-label={`Inspect finding ${finding.title}`}
                          aria-selected={isSelected}
                          onClick={() => setSelectedFindingId(finding.id)}
                          onKeyDown={(e: KeyboardEvent<HTMLTableRowElement>) => {
                            if (e.key === 'Enter' || e.key === ' ') {
                              e.preventDefault();
                              setSelectedFindingId(finding.id);
                            }
                          }}
                          className={cn(
                            'hover:bg-canvas/70 focus:bg-accent-soft/50 focus:outline-none transition-colors cursor-pointer',
                            isSelected && 'bg-accent-soft/40',
                          )}
                        >
                          <td className="py-3 px-5 font-medium text-ink max-w-md">
                            <div className="truncate" title={finding.title}>
                              {finding.title}
                            </div>
                          </td>
                          <td className="py-3 px-4 whitespace-nowrap">
                            <Badge variant={severityBadgeVariant(finding.severity)} dot>
                              {finding.severity}
                            </Badge>
                          </td>
                          <td className="py-3 px-4 whitespace-nowrap text-ink-secondary">
                            {formatFindingType(finding.findingType)}
                          </td>
                          <td className="py-3 px-4 whitespace-nowrap">
                            <Badge variant={statusBadgeVariant(finding.status)}>
                              {finding.status}
                            </Badge>
                          </td>
                          <td className="py-3 px-5 whitespace-nowrap text-right font-mono text-[11px] text-ink-secondary">
                            {formatDateTime(finding.lastDetectedAt)}
                          </td>
                        </tr>
                      );
                    })}
                  </tbody>
                </table>
              </div>
            )}

            {pageData && (
              <div className="px-4 py-3 border-t border-border bg-canvas/50 flex flex-wrap items-center justify-between gap-3 text-xs text-ink-secondary">
                <div className="flex flex-wrap items-center gap-3">
                  <span className="font-mono text-[11px] tabular-nums">
                    Page {pageData.page + 1} of {Math.max(1, pageData.totalPages)} ·{' '}
                    {pageData.totalElements.toLocaleString()} total findings
                  </span>
                  <select
                    aria-label="Page size"
                    value={size}
                    onChange={(e) => handleSizeChange(Number(e.target.value))}
                    className="h-7 rounded-md bg-surface border border-border px-2 font-mono text-[11px] text-ink outline-none focus:border-accent"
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
                    aria-label="Previous page"
                    disabled={!pageData.hasPrevious || findingsQuery.isFetching}
                    onClick={() => setPage(page - 1)}
                    leftIcon={<ChevronLeft className="w-3.5 h-3.5" />}
                  >
                    Previous
                  </Button>
                  <Button
                    variant="secondary"
                    size="sm"
                    aria-label="Next page"
                    disabled={!pageData.hasNext || findingsQuery.isFetching}
                    onClick={() => setPage(page + 1)}
                    rightIcon={<ChevronRight className="w-3.5 h-3.5" />}
                  >
                    Next
                  </Button>
                </div>
              </div>
            )}
          </Card>
        </>
      )}

      <InsightFindingDrawer
        open={Boolean(selectedFindingId)}
        organizationId={orgId}
        organizationName={activeOrg?.name ?? null}
        findingId={selectedFindingId}
        connectionsById={connectionsById}
        canManageFindings={canManageCloud}
        isMemberOnly={isMemberOnly}
        onClose={() => setSelectedFindingId(null)}
        onViewResource={handleViewResource}
      />
    </motion.div>
  );
}
