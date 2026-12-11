import { useEffect, useRef, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  AlertCircle,
  Boxes,
  CheckCircle2,
  ChevronLeft,
  ChevronRight,
  History,
  Radar,
  RefreshCw,
  ShieldCheck,
} from 'lucide-react';
import { Link } from 'react-router-dom';
import { Badge, Button, Modal, Skeleton, type BadgeVariant } from '@/components/ui';
import { useOrganizationRole } from '@/hooks/useOrganizationRole';
import type { NormalizedApiError } from '@/lib/apiClient';
import {
  cloudConnectionService,
  type AsyncCloudDiscoveryResult,
} from '@/services/cloudConnectionService';
import type { CloudConnectionSummary } from '@/services/dashboardService';

interface ConnectionDetailsModalProps {
  open: boolean;
  organizationId: string;
  connection: CloudConnectionSummary | null;
  onClose: () => void;
}

function statusVariant(status: string): BadgeVariant {
  switch (status.toUpperCase()) {
    case 'ACTIVE':
    case 'SUCCESS':
      return 'success';
    case 'QUEUED':
    case 'IN_PROGRESS':
    case 'PENDING':
      return 'warning';
    case 'FAILED':
    case 'ERROR':
      return 'danger';
    default:
      return 'neutral';
  }
}

function formatDate(iso: string | null | undefined): string {
  if (!iso) return '—';
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return '—';
  return d.toLocaleString(undefined, {
    month: 'short',
    day: 'numeric',
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  });
}

export function ConnectionDetailsModal({
  open,
  organizationId,
  connection,
  onClose,
}: ConnectionDetailsModalProps) {
  const queryClient = useQueryClient();
  const [historyPage, setHistoryPage] = useState(0);
  const [queuedAck, setQueuedAck] = useState<AsyncCloudDiscoveryResult | null>(null);
  const [actionError, setActionError] = useState<string | null>(null);
  const prevSyncStatusRef = useRef<string | undefined>(undefined);

  const connectionId = connection?.id ?? null;

  useEffect(() => {
    setHistoryPage(0);
    setQueuedAck(null);
    setActionError(null);
    prevSyncStatusRef.current = undefined;
  }, [connectionId, open]);

  const {
    data: syncStatus,
    isLoading: syncLoading,
    refetch: refetchSyncStatus,
  } = useQuery({
    queryKey: ['sync-status', organizationId, connectionId],
    queryFn: () => cloudConnectionService.getSyncStatus(organizationId, connectionId!),
    enabled: open && Boolean(organizationId && connectionId),
    refetchInterval: (query) => {
      const current = query.state.data?.syncStatus;
      return current === 'QUEUED' || current === 'IN_PROGRESS' ? 2500 : false;
    },
  });

  const {
    data: historyPageData,
    isLoading: historyLoading,
    isError: historyError,
    refetch: refetchHistory,
  } = useQuery({
    queryKey: ['sync-history', organizationId, connectionId, historyPage],
    queryFn: () =>
      cloudConnectionService.getSyncHistory(organizationId, connectionId!, historyPage, 5),
    enabled: open && Boolean(organizationId && connectionId),
  });

  useEffect(() => {
    const current = syncStatus?.syncStatus;
    const prev = prevSyncStatusRef.current;
    prevSyncStatusRef.current = current;
    if (
      (prev === 'QUEUED' || prev === 'IN_PROGRESS') &&
      (current === 'SUCCESS' || current === 'FAILED')
    ) {
      void queryClient.invalidateQueries({
        queryKey: ['sync-history', organizationId, connectionId],
      });
      void queryClient.invalidateQueries({ queryKey: ['sync-history-page', organizationId] });
      void queryClient.invalidateQueries({ queryKey: ['inventory-count', organizationId] });
      void queryClient.invalidateQueries({ queryKey: ['cloud-inventory', organizationId] });
      void queryClient.invalidateQueries({ queryKey: ['resource-graph-summary', organizationId] });
      void queryClient.invalidateQueries({ queryKey: ['resource-graph', organizationId] });
      void queryClient.invalidateQueries({ queryKey: ['graph-validation', organizationId] });
    }
  }, [syncStatus?.syncStatus, organizationId, connectionId, queryClient]);

  const verifyMutation = useMutation({
    mutationFn: () => cloudConnectionService.verifyConnection(organizationId, connectionId!),
    onSuccess: () => {
      setActionError(null);
      void queryClient.invalidateQueries({ queryKey: ['cloud-connections', organizationId] });
    },
    onError: (err: NormalizedApiError) => setActionError(err.message),
  });

  const discoverMutation = useMutation({
    mutationFn: () => cloudConnectionService.discoverResources(organizationId, connectionId!),
    onSuccess: (ack) => {
      setQueuedAck(ack);
      setActionError(null);
      void refetchSyncStatus();
      void refetchHistory();
    },
    onError: (err: NormalizedApiError) => setActionError(err.message),
  });

  const { canManageCloud } = useOrganizationRole(organizationId);

  if (!connection) return null;

  const isRunning =
    syncStatus?.syncStatus === 'QUEUED' || syncStatus?.syncStatus === 'IN_PROGRESS';
  const runs = historyPageData?.content ?? [];

  return (
    <Modal
      open={open}
      onClose={onClose}
      title={connection.connectionName}
      description={`${connection.provider} · ${connection.region}`}
      maxWidthClass="max-w-2xl"
      footer={
        <div className="w-full flex flex-wrap items-center justify-between gap-2">
          <div className="flex flex-wrap items-center gap-2">
            <Link
              to={`/app/resources?cloudConnectionId=${encodeURIComponent(connection.id)}`}
              onClick={onClose}
            >
              <Button variant="secondary" size="sm" leftIcon={<Boxes className="w-3.5 h-3.5" />}>
                View Inventory
              </Button>
            </Link>
            <Link
              to={`/app/sync-history?cloudConnectionId=${encodeURIComponent(connection.id)}`}
              onClick={onClose}
            >
              <Button variant="ghost" size="sm" leftIcon={<History className="w-3.5 h-3.5" />}>
                View Sync History
              </Button>
            </Link>
          </div>
          <div className="flex items-center gap-2">
            {connection.status !== 'ACTIVE' && (
              <Button
                variant="secondary"
                size="sm"
                disabled={!canManageCloud}
                title={
                  !canManageCloud
                    ? 'OWNER or ADMIN role required to verify AWS trust policy'
                    : undefined
                }
                loading={verifyMutation.isPending}
                onClick={() => verifyMutation.mutate()}
                leftIcon={<ShieldCheck className="w-3.5 h-3.5" />}
              >
                Verify Role
              </Button>
            )}
            <Button
              size="sm"
              disabled={!canManageCloud || connection.status !== 'ACTIVE' || isRunning}
              title={
                !canManageCloud
                  ? 'OWNER or ADMIN role required to run AWS discovery'
                  : undefined
              }
              loading={discoverMutation.isPending}
              onClick={() => discoverMutation.mutate()}
              leftIcon={<Radar className="w-3.5 h-3.5" />}
            >
              {syncStatus?.syncStatus === 'FAILED' ? 'Retry Discovery' : 'Discover Resources'}
            </Button>
          </div>
        </div>
      }
    >
      <div className="space-y-5 max-h-[68vh] overflow-y-auto custom-scroll pr-1">
        {actionError && (
          <div
            role="alert"
            className="rounded-lg bg-danger-bg border border-danger-border px-3.5 py-2.5 text-xs text-danger flex items-start gap-2"
          >
            <AlertCircle className="w-4 h-4 shrink-0 mt-0.5" />
            <span>{actionError}</span>
          </div>
        )}

        {queuedAck && (
          <div className="rounded-lg bg-accent-soft border border-blue-200 px-3.5 py-2.5 text-xs text-ink flex items-start gap-2.5">
            <CheckCircle2 className="w-4 h-4 text-accent shrink-0 mt-0.5" />
            <div>
              <div className="font-semibold">{queuedAck.message}</div>
              <div className="font-mono text-[10.5px] text-ink-secondary mt-0.5">
                Job ID: {queuedAck.jobId} · Status: {syncStatus?.syncStatus ?? queuedAck.status}
              </div>
            </div>
          </div>
        )}

        {/* Metadata Grid */}
        <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
          <div className="rounded-lg bg-canvas border border-border p-3 space-y-1">
            <div className="text-[11px] text-ink-secondary">Connection Status</div>
            <div className="flex items-center justify-between">
              <Badge variant={statusVariant(connection.status)} dot>
                {connection.status}
              </Badge>
              <span className="font-mono text-[10.5px] text-ink-secondary">
                {connection.accountId ? `Account ${connection.accountId}` : 'Unverified account'}
              </span>
            </div>
          </div>

          <div className="rounded-lg bg-canvas border border-border p-3 space-y-1">
            <div className="text-[11px] text-ink-secondary">Current Sync Status</div>
            {syncLoading ? (
              <Skeleton className="h-5 w-28" />
            ) : (
              <div className="flex items-center justify-between gap-2">
                <Badge variant={statusVariant(syncStatus?.syncStatus ?? 'NEVER_SYNCED')} dot>
                  {syncStatus?.syncStatus ?? 'NEVER_SYNCED'}
                </Badge>
                <span className="font-mono text-[10.5px] text-ink-secondary">
                  Last OK: {formatDate(syncStatus?.lastSuccessfulSyncAt)}
                </span>
              </div>
            )}
          </div>
        </div>

        <div className="rounded-lg bg-canvas border border-border p-3 space-y-1.5 font-mono text-[11px]">
          <div className="text-ink-secondary">
            Role ARN: <span className="text-ink break-all">{connection.roleArn}</span>
          </div>
          <div className="flex flex-wrap gap-x-6 gap-y-1 text-ink-secondary">
            <span>Created: {formatDate(connection.createdAt)}</span>
            <span>Last Verified: {formatDate(connection.lastVerifiedAt)}</span>
          </div>
        </div>

        {syncStatus?.syncError && (
          <div className="rounded-lg bg-danger-bg border border-danger-border px-3.5 py-2.5 text-xs text-danger">
            Sync error: {syncStatus.syncError}
          </div>
        )}

        {/* Sync History Summary */}
        <div className="space-y-2.5">
          <div className="flex items-center justify-between">
            <h4 className="font-display text-xs font-semibold uppercase tracking-wider text-ink-secondary">
              Sync History
            </h4>
            <button
              type="button"
              onClick={() => void refetchHistory()}
              className="text-xs text-ink-secondary hover:text-ink inline-flex items-center gap-1 cursor-pointer"
            >
              <RefreshCw className="w-3 h-3" />
              <span>Refresh</span>
            </button>
          </div>

          {historyLoading ? (
            <div className="space-y-2">
              <Skeleton className="h-14 w-full" />
              <Skeleton className="h-14 w-full" />
            </div>
          ) : historyError ? (
            <div className="rounded-lg bg-danger-bg border border-danger-border p-3 text-xs text-danger">
              Unable to load sync history.
            </div>
          ) : runs.length === 0 ? (
            <div className="rounded-lg bg-canvas border border-border p-5 text-center text-xs text-ink-secondary">
              No sync runs recorded yet for this connection.
            </div>
          ) : (
            <div className="space-y-2">
              {runs.map((run) => (
                <div
                  key={run.syncRunId}
                  className="rounded-lg bg-canvas border border-border p-3 space-y-1.5"
                >
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <span className="font-mono text-[10.5px] text-ink-secondary truncate">
                      Run {run.syncRunId}
                    </span>
                    <Badge variant={statusVariant(run.syncStatus)} dot>
                      {run.syncStatus}
                    </Badge>
                  </div>
                  <div className="font-mono text-[10.5px] text-ink-secondary flex flex-wrap gap-x-4 gap-y-1">
                    <span>Started: {formatDate(run.startedAt)}</span>
                    <span>Completed: {formatDate(run.completedAt)}</span>
                  </div>
                  <div className="font-mono text-[10.5px] text-ink flex flex-wrap gap-x-4 gap-y-1">
                    <span>discovered: {run.discoveredCount}</span>
                    <span>created: {run.createdCount}</span>
                    <span>updated: {run.updatedCount}</span>
                    <span>stale: {run.staleCount}</span>
                  </div>
                  {run.errorSummary && (
                    <div className="text-[11px] text-danger">{run.errorSummary}</div>
                  )}
                </div>
              ))}

              {historyPageData && historyPageData.totalPages > 1 && (
                <div className="flex items-center justify-between pt-1 text-xs text-ink-secondary">
                  <span className="font-mono text-[11px]">
                    Page {historyPageData.page + 1} of {historyPageData.totalPages}
                  </span>
                  <div className="flex items-center gap-1.5">
                    <Button
                      variant="secondary"
                      size="sm"
                      disabled={!historyPageData.hasPrevious}
                      onClick={() => setHistoryPage((p) => Math.max(0, p - 1))}
                      leftIcon={<ChevronLeft className="w-3.5 h-3.5" />}
                    >
                      Prev
                    </Button>
                    <Button
                      variant="secondary"
                      size="sm"
                      disabled={!historyPageData.hasNext}
                      onClick={() => setHistoryPage((p) => p + 1)}
                      rightIcon={<ChevronRight className="w-3.5 h-3.5" />}
                    >
                      Next
                    </Button>
                  </div>
                </div>
              )}
            </div>
          )}
        </div>
      </div>
    </Modal>
  );
}
