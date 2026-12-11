import { useEffect, useMemo, useRef, useState } from 'react';
import { useMutation, useQueries, useQuery, useQueryClient } from '@tanstack/react-query';
import { motion } from 'framer-motion';
import {
  AlertCircle,
  CheckCircle2,
  CloudCog,
  Eye,
  Lock,
  Plus,
  Radar,
  RefreshCw,
  Search,
  ShieldCheck,
} from 'lucide-react';
import { ConnectCloudModal } from '@/components/connections/ConnectCloudModal';
import { ConnectionDetailsModal } from '@/components/connections/ConnectionDetailsModal';
import {
  Badge,
  Button,
  Card,
  CardContent,
  Input,
  Modal,
  Skeleton,
  type BadgeVariant,
} from '@/components/ui';
import { useOrganizationRole } from '@/hooks/useOrganizationRole';
import type { NormalizedApiError } from '@/lib/apiClient';
import { cn } from '@/lib/cn';
import {
  cloudConnectionService,
  type AsyncCloudDiscoveryResult,
} from '@/services/cloudConnectionService';
import {
  dashboardService,
  type CloudConnectionSummary,
  type SyncStatusSummary,
} from '@/services/dashboardService';
import { useAuthStore } from '@/stores/authStore';

const STATUS_FILTERS = ['ALL', 'ACTIVE', 'PENDING', 'ERROR', 'DISCONNECTED'] as const;

function connectionBadgeVariant(status: string): BadgeVariant {
  switch (status.toUpperCase()) {
    case 'ACTIVE':
    case 'SUCCESS':
      return 'success';
    case 'PENDING':
    case 'QUEUED':
    case 'IN_PROGRESS':
      return 'warning';
    case 'ERROR':
    case 'FAILED':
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
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  });
}

export function CloudConnectionsPage() {
  const queryClient = useQueryClient();
  const { activeOrganizationId } = useAuthStore();

  const [searchQuery, setSearchQuery] = useState('');
  const [statusFilter, setStatusFilter] = useState<(typeof STATUS_FILTERS)[number]>('ALL');
  const [connectOpen, setConnectOpen] = useState(false);
  const [selectedConnection, setSelectedConnection] = useState<CloudConnectionSummary | null>(null);
  const [confirmDiscoverConn, setConfirmDiscoverConn] = useState<CloudConnectionSummary | null>(
    null,
  );
  const [feedbackBanner, setFeedbackBanner] = useState<{
    type: 'success' | 'error';
    message: string;
  } | null>(null);

  const { data: organizations = [] } = useQuery({
    queryKey: ['organizations'],
    queryFn: dashboardService.getOrganizations,
  });

  const activeOrg = organizations.find((o) => o.id === activeOrganizationId) ?? null;
  const orgId = activeOrg?.id ?? null;
  const { role, canManageCloud, isMemberOnly } = useOrganizationRole(orgId);

  const {
    data: connections = [],
    isLoading,
    isError,
    error,
    refetch,
  } = useQuery({
    queryKey: ['cloud-connections', orgId],
    queryFn: () => cloudConnectionService.getConnections(orgId!),
    enabled: Boolean(orgId),
  });

  const syncStatusQueries = useQueries({
    queries: connections.map((conn) => ({
      queryKey: ['sync-status', orgId, conn.id],
      queryFn: () => cloudConnectionService.getSyncStatus(orgId!, conn.id),
      enabled: Boolean(orgId),
      refetchInterval: (query: { state: { data?: { syncStatus?: string } } }) => {
        const s = query.state.data?.syncStatus;
        return s === 'QUEUED' || s === 'IN_PROGRESS' ? 2500 : false;
      },
    })),
  });

  const syncStatusByConnId = useMemo(() => {
    const map = new Map<string, (typeof syncStatusQueries)[number]['data']>();
    connections.forEach((conn, idx) => {
      map.set(conn.id, syncStatusQueries[idx]?.data);
    });
    return map;
  }, [connections, syncStatusQueries]);

  const anyActiveDiscovery = Array.from(syncStatusByConnId.values()).some(
    (s) => s?.syncStatus === 'QUEUED' || s?.syncStatus === 'IN_PROGRESS',
  );
  const prevAnyActiveRef = useRef(false);

  useEffect(() => {
    const wasActive = prevAnyActiveRef.current;
    prevAnyActiveRef.current = anyActiveDiscovery;
    if (wasActive && !anyActiveDiscovery && orgId) {
      void queryClient.invalidateQueries({ queryKey: ['inventory-count', orgId] });
      void queryClient.invalidateQueries({ queryKey: ['cloud-inventory', orgId] });
      void queryClient.invalidateQueries({ queryKey: ['resource-graph-summary', orgId] });
      void queryClient.invalidateQueries({ queryKey: ['resource-graph', orgId] });
      void queryClient.invalidateQueries({ queryKey: ['graph-validation', orgId] });
      void queryClient.invalidateQueries({ queryKey: ['sync-history', orgId] });
      void queryClient.invalidateQueries({ queryKey: ['sync-history-page', orgId] });
    }
  }, [anyActiveDiscovery, orgId, queryClient]);

  const verifyMutation = useMutation({
    mutationFn: (connectionId: string) =>
      cloudConnectionService.verifyConnection(orgId!, connectionId),
    onSuccess: (verified) => {
      setFeedbackBanner({
        type: 'success',
        message: `Verified ${verified.connectionName} via AWS STS (${verified.status}).`,
      });
      void queryClient.invalidateQueries({ queryKey: ['cloud-connections', orgId] });
    },
    onError: (err: NormalizedApiError) => {
      setFeedbackBanner({ type: 'error', message: err.message });
    },
  });

  const discoverMutation = useMutation({
    mutationFn: (connectionId: string) =>
      cloudConnectionService.discoverResources(orgId!, connectionId),
    onSuccess: (ack: AsyncCloudDiscoveryResult) => {
      setConfirmDiscoverConn(null);
      setFeedbackBanner({
        type: 'success',
        message: `${ack.message} (Job ${ack.jobId})`,
      });
      queryClient.setQueryData<SyncStatusSummary>(
        ['sync-status', orgId, ack.cloudConnectionId],
        (prev) => ({
          cloudConnectionId: ack.cloudConnectionId,
          syncStatus: ack.status || 'QUEUED',
          lastSyncAttemptAt: ack.submittedAt ?? prev?.lastSyncAttemptAt ?? null,
          lastSuccessfulSyncAt: prev?.lastSuccessfulSyncAt ?? null,
          syncError: null,
        }),
      );
      void queryClient.invalidateQueries({
        queryKey: ['sync-status', orgId, ack.cloudConnectionId],
      });
      void queryClient.invalidateQueries({
        queryKey: ['sync-history', orgId, ack.cloudConnectionId],
      });
    },
    onError: (err: NormalizedApiError) => {
      setConfirmDiscoverConn(null);
      setFeedbackBanner({ type: 'error', message: err.message });
    },
  });

  const filteredConnections = useMemo(() => {
    const q = searchQuery.trim().toLowerCase();
    return connections.filter((conn) => {
      const matchesStatus =
        statusFilter === 'ALL' || conn.status.toUpperCase() === statusFilter;
      const matchesQuery =
        !q ||
        conn.connectionName.toLowerCase().includes(q) ||
        conn.region.toLowerCase().includes(q) ||
        conn.roleArn.toLowerCase().includes(q) ||
        (conn.accountId ?? '').toLowerCase().includes(q);
      return matchesStatus && matchesQuery;
    });
  }, [connections, searchQuery, statusFilter]);

  const summary = useMemo(
    () => ({
      total: connections.length,
      active: connections.filter((c) => c.status === 'ACTIVE').length,
      pending: connections.filter((c) => c.status === 'PENDING').length,
      issues: connections.filter((c) => c.status === 'ERROR' || c.status === 'DISCONNECTED')
        .length,
    }),
    [connections],
  );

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
            Cloud Connections
          </h2>
          <p className="text-sm text-ink-secondary mt-0.5">
            Manage connected cloud providers and infrastructure discovery
          </p>
        </div>
        <div className="flex items-center gap-2.5">
          {orgId && (
            <Button
              variant="secondary"
              size="sm"
              onClick={() => void refetch()}
              leftIcon={<RefreshCw className="w-3.5 h-3.5" />}
            >
              Refresh
            </Button>
          )}
          <Button
            disabled={!orgId || !canManageCloud}
            title={
              !canManageCloud && orgId
                ? 'Requires ADMIN or OWNER role to connect AWS accounts'
                : undefined
            }
            onClick={() => setConnectOpen(true)}
            leftIcon={<Plus className="w-4 h-4" />}
          >
            Connect Cloud
          </Button>
        </div>
      </div>

      {orgId && isMemberOnly && (
        <div
          role="status"
          className="rounded-xl bg-surface border border-hairline px-4 py-3 text-xs text-ink-body flex items-center gap-2.5 surface-card"
        >
          <Lock className="w-3.5 h-3.5 text-ink-muted shrink-0" />
          <span>
            Signed in with <span className="font-mono font-semibold text-ink">{role}</span>{' '}
            read-only access. Connecting accounts, verifying IAM roles, and triggering discovery
            require <span className="font-mono font-semibold text-ink">ADMIN</span> or{' '}
            <span className="font-mono font-semibold text-ink">OWNER</span> role.
          </span>
        </div>
      )}

      {feedbackBanner && (
        <div
          role={feedbackBanner.type === 'error' ? 'alert' : 'status'}
          className={cn(
            'rounded-xl border px-4 py-3 text-xs flex items-center justify-between gap-3',
            feedbackBanner.type === 'success'
              ? 'bg-success-bg border-success-border text-success'
              : 'bg-danger-bg border-danger-border text-danger',
          )}
        >
          <div className="flex items-center gap-2">
            {feedbackBanner.type === 'success' ? (
              <CheckCircle2 className="w-4 h-4 shrink-0" />
            ) : (
              <AlertCircle className="w-4 h-4 shrink-0" />
            )}
            <span>{feedbackBanner.message}</span>
          </div>
          <button
            type="button"
            onClick={() => setFeedbackBanner(null)}
            className="underline cursor-pointer shrink-0"
          >
            Dismiss
          </button>
        </div>
      )}

      {/* Summary Strip */}
      <div className="grid grid-cols-2 lg:grid-cols-4 gap-4">
        {[
          { label: 'Total Connections', value: summary.total },
          { label: 'Active', value: summary.active },
          { label: 'Pending Verification', value: summary.pending },
          { label: 'Error / Disconnected', value: summary.issues },
        ].map((stat) => (
          <Card key={stat.label}>
            <CardContent className="p-4">
              <div className="text-xs text-ink-secondary">{stat.label}</div>
              {isLoading ? (
                <Skeleton className="h-7 w-14 mt-2" />
              ) : (
                <div className="font-mono text-2xl font-semibold text-ink tabular-nums mt-1">
                  {orgId ? stat.value : '—'}
                </div>
              )}
            </CardContent>
          </Card>
        ))}
      </div>

      {/* Search & Status Filter */}
      <Card>
        <CardContent className="p-4 flex flex-col md:flex-row md:items-center justify-between gap-3">
          <div className="w-full md:max-w-sm">
            <Input
              value={searchQuery}
              onChange={(e) => setSearchQuery(e.target.value)}
              placeholder="Filter by name, region, account ID, or ARN..."
              leftIcon={<Search className="w-3.5 h-3.5" />}
            />
          </div>
          <div className="flex flex-wrap items-center gap-1.5">
            {STATUS_FILTERS.map((status) => (
              <button
                key={status}
                type="button"
                onClick={() => setStatusFilter(status)}
                className={cn(
                  'px-3 py-1.5 rounded-lg font-mono text-[11px] font-medium border transition-colors cursor-pointer',
                  statusFilter === status
                    ? 'bg-accent text-white border-accent'
                    : 'bg-canvas text-ink-secondary border-border hover:text-ink',
                )}
              >
                {status}
              </button>
            ))}
          </div>
        </CardContent>
      </Card>

      {/* Main Content */}
      {!orgId ? (
        <Card>
          <CardContent className="py-12 text-center space-y-2">
            <CloudCog className="w-7 h-7 text-ink-muted mx-auto" />
            <h3 className="font-display text-base font-semibold text-ink">
              No organization selected
            </h3>
            <p className="text-xs text-ink-secondary max-w-md mx-auto">
              Select or create an organization in the workspace header before managing cloud
              connections.
            </p>
          </CardContent>
        </Card>
      ) : isLoading ? (
        <div className="space-y-3">
          <Skeleton className="h-28 w-full" />
          <Skeleton className="h-28 w-full" />
        </div>
      ) : isError ? (
        <Card>
          <CardContent className="py-10 text-center space-y-3">
            <AlertCircle
              className={cn(
                'w-6 h-6 mx-auto',
                (error as unknown as NormalizedApiError | null)?.status === 403
                  ? 'text-warning'
                  : 'text-danger',
              )}
            />
            <div className="text-sm font-medium text-ink">
              {(error as unknown as NormalizedApiError | null)?.status === 403
                ? 'Connection listing requires additional permissions'
                : 'Failed to load cloud connections'}
            </div>
            <p className="text-xs text-ink-secondary max-w-md mx-auto">
              {(error as unknown as NormalizedApiError | null)?.status === 403
                ? 'Your current organization role does not permit viewing cloud connections on this workspace.'
                : ((error as unknown as NormalizedApiError | null)?.message ??
                  'Unable to reach backend.')}
            </p>
            {(error as unknown as NormalizedApiError | null)?.status !== 403 && (
              <Button
                variant="secondary"
                size="sm"
                onClick={() => void refetch()}
                leftIcon={<RefreshCw className="w-3.5 h-3.5" />}
              >
                Retry
              </Button>
            )}
          </CardContent>
        </Card>
      ) : filteredConnections.length === 0 ? (
        <Card>
          <CardContent className="py-12 text-center space-y-3">
            <CloudCog className="w-7 h-7 text-ink-muted mx-auto" />
            <h3 className="font-display text-base font-semibold text-ink">
              {connections.length === 0 ? 'No cloud connections yet' : 'No matching connections'}
            </h3>
            <p className="text-xs text-ink-secondary max-w-md mx-auto">
              {connections.length === 0
                ? 'Connect an AWS account via read-only IAM Role assumption to start discovering resources.'
                : 'Try adjusting your search query or status filter.'}
            </p>
            {connections.length === 0 && canManageCloud && (
              <Button onClick={() => setConnectOpen(true)} leftIcon={<Plus className="w-4 h-4" />}>
                Connect Cloud
              </Button>
            )}
          </CardContent>
        </Card>
      ) : (
        <div className="space-y-3">
          {filteredConnections.map((conn) => {
            const sync = syncStatusByConnId.get(conn.id);
            const syncLabel = sync?.syncStatus ?? 'NEVER_SYNCED';
            const isSyncRunning = syncLabel === 'QUEUED' || syncLabel === 'IN_PROGRESS';

            return (
              <Card key={conn.id} className="hover:border-border-strong transition-colors">
                <CardContent className="p-5 flex flex-col lg:flex-row lg:items-center justify-between gap-4">
                  <div className="space-y-2 min-w-0">
                    <div className="flex flex-wrap items-center gap-2">
                      <h3 className="font-display text-base font-semibold text-ink">
                        {conn.connectionName}
                      </h3>
                      <Badge variant="neutral">{conn.provider}</Badge>
                      <Badge variant={connectionBadgeVariant(conn.status)} dot>
                        {conn.status}
                      </Badge>
                      <Badge variant={connectionBadgeVariant(syncLabel)} dot>
                        Sync: {syncLabel}
                      </Badge>
                    </div>

                    <div className="font-mono text-xs text-ink-secondary truncate" title={conn.roleArn}>
                      {conn.roleArn}
                    </div>

                    <div className="flex flex-wrap items-center gap-x-5 gap-y-1 font-mono text-[11px] text-ink-secondary">
                      <span>Region: {conn.region}</span>
                      <span>Org: {activeOrg?.name}</span>
                      <span>Account: {conn.accountId ?? 'Pending verification'}</span>
                      <span>Last Sync: {formatTimestamp(sync?.lastSuccessfulSyncAt)}</span>
                      <span>Created: {formatTimestamp(conn.createdAt)}</span>
                    </div>

                    {sync?.syncError && (
                      <div className="text-xs text-danger">Last error: {sync.syncError}</div>
                    )}
                  </div>

                  <div className="flex flex-wrap items-center gap-2 shrink-0">
                    {conn.status !== 'ACTIVE' && canManageCloud && (
                      <Button
                        variant="secondary"
                        size="sm"
                        loading={verifyMutation.isPending && verifyMutation.variables === conn.id}
                        disabled={verifyMutation.isPending}
                        onClick={() => verifyMutation.mutate(conn.id)}
                        leftIcon={<ShieldCheck className="w-3.5 h-3.5" />}
                      >
                        Verify
                      </Button>
                    )}

                    <Button
                      size="sm"
                      disabled={!canManageCloud || conn.status !== 'ACTIVE' || isSyncRunning}
                      loading={isSyncRunning}
                      title={
                        !canManageCloud
                          ? 'Requires ADMIN or OWNER role to trigger discovery'
                          : conn.status !== 'ACTIVE'
                            ? 'Verify connection first'
                            : undefined
                      }
                      onClick={() => setConfirmDiscoverConn(conn)}
                      leftIcon={<Radar className="w-3.5 h-3.5" />}
                    >
                      {isSyncRunning
                        ? syncLabel
                        : syncLabel === 'FAILED'
                          ? 'Retry Discovery'
                          : 'Discover Resources'}
                    </Button>

                    <Button
                      variant="secondary"
                      size="sm"
                      onClick={() => setSelectedConnection(conn)}
                      leftIcon={<Eye className="w-3.5 h-3.5" />}
                    >
                      Details
                    </Button>
                  </div>
                </CardContent>
              </Card>
            );
          })}
        </div>
      )}

      {orgId && (
        <ConnectCloudModal
          open={connectOpen}
          organizationId={orgId}
          onClose={() => setConnectOpen(false)}
        />
      )}

      {orgId && (
        <ConnectionDetailsModal
          open={Boolean(selectedConnection)}
          organizationId={orgId}
          connection={selectedConnection}
          onClose={() => setSelectedConnection(null)}
        />
      )}

      {/* Confirmation Modal for Resource Discovery */}
      <Modal
        open={Boolean(confirmDiscoverConn)}
        onClose={() => setConfirmDiscoverConn(null)}
        title="Trigger Asynchronous Discovery"
        description="Queue an AWS resource discovery job via RabbitMQ for this connection."
        maxWidthClass="max-w-md"
        footer={
          <>
            <Button variant="secondary" onClick={() => setConfirmDiscoverConn(null)}>
              Cancel
            </Button>
            <Button
              loading={discoverMutation.isPending}
              onClick={() => {
                if (confirmDiscoverConn) {
                  discoverMutation.mutate(confirmDiscoverConn.id);
                }
              }}
              leftIcon={<Radar className="w-4 h-4" />}
            >
              Start Discovery
            </Button>
          </>
        }
      >
        <p className="text-xs text-ink-secondary leading-relaxed">
          InfraXen will assume the read-only IAM role for{' '}
          <span className="font-semibold text-ink">{confirmDiscoverConn?.connectionName}</span> in{' '}
          <span className="font-mono text-ink">{confirmDiscoverConn?.region}</span> and update your
          PostgreSQL inventory and relationship graph in the background.
        </p>
      </Modal>
    </motion.div>
  );
}
