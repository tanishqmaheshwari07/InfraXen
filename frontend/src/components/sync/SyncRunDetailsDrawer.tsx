import { useQuery } from '@tanstack/react-query';
import { AnimatePresence, motion } from 'framer-motion';
import { AlertCircle, RefreshCw, X } from 'lucide-react';
import { Badge, Button, Skeleton, type BadgeVariant } from '@/components/ui';
import { useDialogFocusTrap } from '@/hooks/useDialogFocusTrap';
import type { NormalizedApiError } from '@/lib/apiClient';
import { cloudConnectionService } from '@/services/cloudConnectionService';

interface SyncRunDetailsDrawerProps {
  open: boolean;
  organizationId: string;
  connectionId: string | null;
  connectionName: string;
  syncRunId: string | null;
  onClose: () => void;
}

function statusVariant(status: string): BadgeVariant {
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
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return '—';
  return d.toLocaleString(undefined, {
    month: 'short',
    day: 'numeric',
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
  });
}

export function formatDuration(
  startedAt: string,
  completedAt: string | null,
  syncStatus?: string,
): string {
  if (!completedAt) {
    const normalized = syncStatus?.toUpperCase();
    return normalized === 'QUEUED' || normalized === 'IN_PROGRESS' ? 'In progress' : '—';
  }
  const startMs = new Date(startedAt).getTime();
  const endMs = new Date(completedAt).getTime();
  if (Number.isNaN(startMs) || Number.isNaN(endMs) || endMs < startMs) return '—';
  const diffSec = Math.round((endMs - startMs) / 1000);
  if (diffSec < 60) return `${diffSec}s`;
  const mins = Math.floor(diffSec / 60);
  const secs = diffSec % 60;
  return `${mins}m ${secs}s`;
}

export function SyncRunDetailsDrawer({
  open,
  organizationId,
  connectionId,
  connectionName,
  syncRunId,
  onClose,
}: SyncRunDetailsDrawerProps) {
  const drawerRef = useDialogFocusTrap(open, onClose);

  const {
    data: run,
    isLoading,
    isError,
    error,
    refetch,
  } = useQuery({
    queryKey: ['sync-run-detail', organizationId, connectionId, syncRunId],
    queryFn: () =>
      cloudConnectionService.getSyncRunDetails(organizationId, connectionId!, syncRunId!),
    enabled: open && Boolean(organizationId && connectionId && syncRunId),
  });

  return (
    <AnimatePresence>
      {open && (
        <div className="fixed inset-0 z-50 flex justify-end">
          <motion.div
            initial={{ opacity: 0 }}
            animate={{ opacity: 1 }}
            exit={{ opacity: 0 }}
            transition={{ duration: 0.16 }}
            onClick={onClose}
            aria-hidden="true"
            className="fixed inset-0 bg-slate-900/25 backdrop-blur-[2px]"
          />

          <motion.aside
            ref={drawerRef}
            role="dialog"
            aria-modal="true"
            aria-label="Sync run details"
            tabIndex={-1}
            initial={{ x: '100%' }}
            animate={{ x: 0 }}
            exit={{ x: '100%' }}
            transition={{ duration: 0.24, ease: [0.22, 1, 0.36, 1] }}
            className="relative z-10 w-full max-w-lg bg-surface border-l border-border float-card h-full flex flex-col outline-none"
          >
            <div className="px-5 py-4 border-b border-border flex items-start justify-between gap-4">
              <div className="min-w-0">
                <div className="font-mono text-[10.5px] uppercase tracking-wider text-ink-secondary">
                  Cloud Sync Run Details
                </div>
                <h2 className="font-display text-base font-bold text-ink truncate mt-0.5">
                  {connectionName || 'Cloud Connection'}
                </h2>
              </div>
              <button
                type="button"
                onClick={onClose}
                aria-label="Close sync run drawer"
                className="w-8 h-8 rounded-lg text-ink-secondary hover:text-ink hover:bg-subtle flex items-center justify-center transition-colors cursor-pointer"
              >
                <X className="w-4 h-4" />
              </button>
            </div>

            <div className="flex-1 overflow-y-auto custom-scroll p-5 space-y-5">
              {isLoading ? (
                <div className="space-y-3">
                  <Skeleton className="h-20 w-full" />
                  <Skeleton className="h-28 w-full" />
                </div>
              ) : isError ? (
                <div className="rounded-xl bg-danger-bg border border-danger-border p-4 space-y-3">
                  <div className="flex items-center gap-2 text-xs text-danger">
                    <AlertCircle className="w-4 h-4 shrink-0" />
                    <span>
                      {(error as unknown as NormalizedApiError | null)?.message ??
                        'Unable to load sync run details.'}
                    </span>
                  </div>
                  <Button
                    variant="secondary"
                    size="sm"
                    onClick={() => void refetch()}
                    leftIcon={<RefreshCw className="w-3.5 h-3.5" />}
                  >
                    Retry
                  </Button>
                </div>
              ) : run ? (
                <>
                  <div className="rounded-xl bg-canvas border border-border p-4 space-y-2.5">
                    <div className="flex items-center justify-between gap-2">
                      <span className="text-xs font-semibold text-ink">Sync Status</span>
                      <Badge variant={statusVariant(run.syncStatus)} dot>
                        {run.syncStatus}
                      </Badge>
                    </div>
                    <div className="font-mono text-[11px] text-ink-secondary break-all">
                      Run ID: {run.syncRunId}
                    </div>
                    <div className="font-mono text-[11px] text-ink-secondary break-all">
                      Connection ID: {run.cloudConnectionId}
                    </div>
                  </div>

                  <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
                    <div className="rounded-lg bg-canvas border border-border p-3">
                      <div className="text-[10.5px] text-ink-secondary">Started At</div>
                      <div className="font-mono text-xs text-ink mt-0.5">
                        {formatDateTime(run.startedAt)}
                      </div>
                    </div>
                    <div className="rounded-lg bg-canvas border border-border p-3">
                      <div className="text-[10.5px] text-ink-secondary">Completed At</div>
                      <div className="font-mono text-xs text-ink mt-0.5">
                        {formatDateTime(run.completedAt)}
                      </div>
                    </div>
                    <div className="rounded-lg bg-canvas border border-border p-3">
                      <div className="text-[10.5px] text-ink-secondary">Duration</div>
                      <div className="font-mono text-xs font-semibold text-ink mt-0.5">
                        {formatDuration(run.startedAt, run.completedAt, run.syncStatus)}
                      </div>
                    </div>
                    <div className="rounded-lg bg-canvas border border-border p-3">
                      <div className="text-[10.5px] text-ink-secondary">Initiated By User ID</div>
                      <div className="font-mono text-[11px] text-ink mt-0.5 truncate">
                        {run.initiatedByUserId ?? 'System / Scheduler'}
                      </div>
                    </div>
                  </div>

                  <div className="space-y-2">
                    <div className="text-xs font-semibold text-ink">Resource Sync Counts</div>
                    <div className="grid grid-cols-2 sm:grid-cols-4 gap-2.5">
                      {[
                        ['Discovered', run.discoveredCount],
                        ['Created', run.createdCount],
                        ['Updated', run.updatedCount],
                        ['Stale', run.staleCount],
                      ].map(([label, val]) => (
                        <div key={String(label)} className="rounded-lg bg-canvas border border-border p-3">
                          <div className="text-[10.5px] text-ink-secondary">{label}</div>
                          <div className="font-mono text-lg font-semibold text-ink tabular-nums mt-0.5">
                            {val}
                          </div>
                        </div>
                      ))}
                    </div>
                  </div>

                  {run.errorSummary && (
                    <div className="rounded-xl bg-danger-bg border border-danger-border p-4 space-y-1">
                      <div className="text-xs font-semibold text-danger">Error Summary</div>
                      <p className="text-xs text-danger leading-relaxed">{run.errorSummary}</p>
                    </div>
                  )}
                </>
              ) : null}
            </div>
          </motion.aside>
        </div>
      )}
    </AnimatePresence>
  );
}
