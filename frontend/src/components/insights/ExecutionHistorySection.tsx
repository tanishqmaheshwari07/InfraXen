import { useEffect, useState } from 'react';
import {
  Activity,
  AlertCircle,
  ArrowUpDown,
  Clock,
  Info,
  RefreshCw,
  ShieldCheck,
} from 'lucide-react';
import { Badge, Button, Modal, Skeleton, type BadgeVariant } from '@/components/ui';
import {
  useExecution,
  useReconcileExecution,
  useRequestExecutions,
} from '@/hooks/useActions';
import type { NormalizedApiError } from '@/lib/apiClient';
import type {
  ExecutionSortField,
  InfrastructureActionExecutionResponse,
  InfrastructureActionExecutionStatus,
  InfrastructureActionRequestResponse,
} from '@/types/actions';

interface ExecutionHistorySectionProps {
  organizationId: string | null;
  persistedRequest: InfrastructureActionRequestResponse;
  canManageCloud: boolean;
  orgRoleLoading: boolean;
  formatDateTime: (iso: string | null | undefined) => string;
}

const EXECUTION_SORT_OPTIONS: { value: ExecutionSortField; label: string }[] = [
  { value: 'createdAt', label: 'Created At' },
  { value: 'updatedAt', label: 'Updated At' },
  { value: 'queuedAt', label: 'Queued At' },
  { value: 'startedAt', label: 'Started At' },
  { value: 'completedAt', label: 'Completed At' },
  { value: 'executionStatus', label: 'Status' },
  { value: 'actionType', label: 'Action Type' },
];

function executionStatusVariant(status: InfrastructureActionExecutionStatus): BadgeVariant {
  switch (status) {
    case 'SUCCEEDED':
      return 'success';
    case 'FAILED':
    case 'TIMED_OUT':
      return 'danger';
    case 'UNKNOWN':
      return 'warning';
    case 'QUEUED':
    case 'RUNNING':
      return 'accent';
    case 'CANCELLED':
    default:
      return 'neutral';
  }
}

export function ExecutionHistorySection({
  organizationId,
  persistedRequest,
  canManageCloud,
  orgRoleLoading,
  formatDateTime,
}: ExecutionHistorySectionProps) {
  const [execPage, setExecPage] = useState(0);
  const [sortBy, setSortBy] = useState<ExecutionSortField>('createdAt');
  const [direction, setDirection] = useState<'asc' | 'desc'>('desc');
  const [selectedExecutionId, setSelectedExecutionId] = useState<string | null>(null);
  const [confirmReconcileExecution, setConfirmReconcileExecution] =
    useState<InfrastructureActionExecutionResponse | null>(null);
  const [reconcileError, setReconcileError] = useState<string | null>(null);

  useEffect(() => {
    setExecPage(0);
    setSelectedExecutionId(null);
    setConfirmReconcileExecution(null);
    setReconcileError(null);
  }, [organizationId, persistedRequest.requestId]);

  const executionsQuery = useRequestExecutions(
    organizationId,
    persistedRequest.requestId,
    { page: execPage, size: 10, sortBy, direction },
    Boolean(organizationId && persistedRequest.requestId),
  );

  const rawExecutions = executionsQuery.data?.content ?? [];
  const isContextMatched =
    rawExecutions.length > 0 &&
    rawExecutions.every(
      (item) =>
        item.organizationId === organizationId &&
        item.actionRequestId === persistedRequest.requestId,
    );
  const isStalePlaceholder = executionsQuery.isPlaceholderData && !isContextMatched;
  const executions = isStalePlaceholder ? [] : rawExecutions;
  const effectiveSelectedId =
    !executionsQuery.isPlaceholderData &&
    isContextMatched &&
    selectedExecutionId &&
    executions.some((item) => item.executionId === selectedExecutionId)
      ? selectedExecutionId
      : !executionsQuery.isPlaceholderData && isContextMatched
        ? (executions[0]?.executionId ?? null)
        : null;

  const executionDetailQuery = useExecution(
    organizationId,
    effectiveSelectedId,
    Boolean(
      organizationId &&
        effectiveSelectedId &&
        !executionsQuery.isPlaceholderData &&
        isContextMatched,
    ),
  );

  const reconcileMutation = useReconcileExecution();

  const displayedExecution =
    executionDetailQuery.data ??
    executions.find((item) => item.executionId === effectiveSelectedId) ??
    null;

  const isPollingActive =
    executions.some((e) => e.executionStatus === 'QUEUED' || e.executionStatus === 'RUNNING') ||
    displayedExecution?.executionStatus === 'QUEUED' ||
    displayedExecution?.executionStatus === 'RUNNING';

  async function handleConfirmReconcile() {
    if (!organizationId || !confirmReconcileExecution) {
      return;
    }
    setReconcileError(null);
    try {
      const updated = await reconcileMutation.mutateAsync({
        organizationId,
        executionId: confirmReconcileExecution.executionId,
      });
      setSelectedExecutionId(updated.executionId);
      setConfirmReconcileExecution(null);
      await Promise.all([executionsQuery.refetch(), executionDetailQuery.refetch()]);
    } catch (err) {
      const apiErr = err as NormalizedApiError | null;
      if (apiErr?.status === 403) {
        setReconcileError('Forbidden: ADMIN or OWNER role is required to reconcile executions.');
      } else if (apiErr?.status === 404) {
        setReconcileError('Execution record was not found in the active organization.');
      } else if (apiErr?.status === 409) {
        setReconcileError(
          apiErr.message || 'Only UNKNOWN executions can be reconciled.',
        );
      } else {
        setReconcileError(apiErr?.message ?? 'Unable to reconcile execution outcome.');
      }
    }
  }

  return (
    <div className="space-y-3 pt-2 border-t border-border" aria-label="Execution Monitoring">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-1.5 font-mono text-[10.5px] uppercase tracking-wider text-ink-secondary">
          <Activity className="w-3.5 h-3.5 text-accent" />
          <span>Execution History &amp; Status</span>
          {isPollingActive && (
            <Badge variant="accent">Auto-refreshing</Badge>
          )}
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <label htmlFor="execution-sort-select" className="sr-only">
            Sort executions by
          </label>
          <select
            id="execution-sort-select"
            aria-label="Sort executions by"
            value={sortBy}
            onChange={(e) => {
              setSortBy(e.target.value as ExecutionSortField);
              setExecPage(0);
            }}
            className="rounded-lg border border-border bg-canvas px-2 py-1 text-[11px] text-ink"
          >
            {EXECUTION_SORT_OPTIONS.map((opt) => (
              <option key={opt.value} value={opt.value}>
                {opt.label}
              </option>
            ))}
          </select>
          <Button
            size="sm"
            variant="secondary"
            aria-label="Toggle execution sort direction"
            onClick={() => {
              setDirection((d) => (d === 'desc' ? 'asc' : 'desc'));
              setExecPage(0);
            }}
            leftIcon={<ArrowUpDown className="w-3 h-3" />}
          >
            {direction.toUpperCase()}
          </Button>
          <Button
            size="sm"
            variant="secondary"
            aria-label="Refresh execution history"
            onClick={() => {
              void executionsQuery.refetch();
              if (effectiveSelectedId) {
                void executionDetailQuery.refetch();
              }
            }}
            leftIcon={<RefreshCw className="w-3 h-3" />}
          >
            Refresh
          </Button>
        </div>
      </div>

      {/* Explicit safety guardrail: execution initiation stays unavailable while disabled */}
      {!persistedRequest.executionSupported && (
        <div
          role="note"
          className="rounded-lg border border-border bg-surface px-3 py-2 flex items-start gap-2 text-[11px] text-ink-secondary"
        >
          <Info className="w-3.5 h-3.5 text-accent shrink-0 mt-0.5" />
          <span>
            Execution initiation is unavailable because server-side execution is disabled (
            <span className="font-mono text-ink">executionSupported: false</span>). Monitoring and{' '}
            <span className="font-mono text-ink">UNKNOWN</span> outcome reconciliation remain available.
          </span>
        </div>
      )}

      {executionsQuery.isLoading || isStalePlaceholder ? (
        <Skeleton className="h-20 w-full" />
      ) : executionsQuery.isError ? (
        <div className="rounded-lg border border-danger/30 bg-danger/5 px-3 py-2 text-danger flex items-center justify-between gap-2 text-xs">
          <span className="flex items-center gap-1.5">
            <AlertCircle className="w-3.5 h-3.5 shrink-0" />
            {(executionsQuery.error as unknown as NormalizedApiError | null)?.message ??
              'Unable to load execution history.'}
          </span>
          <Button
            size="sm"
            variant="secondary"
            onClick={() => void executionsQuery.refetch()}
            leftIcon={<RefreshCw className="w-3 h-3" />}
          >
            Retry
          </Button>
        </div>
      ) : executions.length === 0 ? (
        <div className="rounded-lg border border-border bg-canvas px-3 py-2.5 text-[11px] text-ink-secondary">
          No execution attempts recorded for this action request.
        </div>
      ) : (
        <div className="space-y-2.5">
          {executionsQuery.data && (
            <div className="text-[11px] text-ink-secondary font-mono">
              Page {(executionsQuery.data.page ?? 0) + 1} of{' '}
              {Math.max(1, executionsQuery.data.totalPages ?? 1)} ·{' '}
              {executionsQuery.data.totalElements} execution
              {executionsQuery.data.totalElements === 1 ? '' : 's'}
            </div>
          )}

          <div className="space-y-1.5">
            {executions.map((item) => {
              const isSelected = item.executionId === effectiveSelectedId;
              return (
                <button
                  key={item.executionId}
                  type="button"
                  onClick={() => setSelectedExecutionId(item.executionId)}
                  className={`w-full text-left rounded-lg border px-3 py-2 space-y-1 text-[11px] transition-colors ${
                    isSelected
                      ? 'border-accent bg-accent/5'
                      : 'border-border bg-canvas hover:border-accent/40'
                  }`}
                >
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <span className="font-mono font-semibold text-ink">
                      {item.executionId}
                    </span>
                    <div className="flex items-center gap-1.5">
                      <Badge variant={executionStatusVariant(item.executionStatus)}>
                        {item.executionStatus}
                      </Badge>
                      <Badge variant="neutral">Attempt #{item.attemptCount}</Badge>
                    </div>
                  </div>
                  <div className="flex flex-wrap items-center justify-between gap-2 text-ink-secondary">
                    <span>
                      <span className="font-mono text-ink">{item.actionType}</span>
                      {' · '}Target:{' '}
                      <span className="font-mono text-ink">{item.targetExternalResourceId}</span>
                    </span>
                    <span className="inline-flex items-center gap-1">
                      <Clock className="w-3 h-3" />
                      Queued: {formatDateTime(item.queuedAt)}
                    </span>
                  </div>
                  {item.failureMessage && (
                    <div className="text-danger truncate">
                      {item.failureCode ? `${item.failureCode}: ` : ''}
                      {item.failureMessage}
                    </div>
                  )}
                </button>
              );
            })}
          </div>

          {(executionsQuery.data?.totalPages ?? 0) > 1 && (
            <div className="flex items-center justify-end gap-2">
              <Button
                size="sm"
                variant="secondary"
                aria-label="Previous executions page"
                disabled={!executionsQuery.data?.hasPrevious}
                onClick={() => setExecPage((p) => Math.max(0, p - 1))}
              >
                Previous
              </Button>
              <Button
                size="sm"
                variant="secondary"
                aria-label="Next executions page"
                disabled={!executionsQuery.data?.hasNext}
                onClick={() => setExecPage((p) => p + 1)}
              >
                Next
              </Button>
            </div>
          )}

          {/* Selected Execution Detail */}
          {executionDetailQuery.isError && !executionDetailQuery.data ? (
            <div className="rounded-lg border border-danger/30 bg-danger/5 px-3 py-2 text-danger flex items-center justify-between gap-2 text-xs">
              <span>
                {(executionDetailQuery.error as unknown as NormalizedApiError | null)?.message ??
                  'Unable to load execution details.'}
              </span>
              <Button
                size="sm"
                variant="secondary"
                onClick={() => void executionDetailQuery.refetch()}
              >
                Retry
              </Button>
            </div>
          ) : displayedExecution ? (
            <div
              className="rounded-lg border border-border bg-canvas p-3 space-y-2 text-[11px]"
              aria-label="Selected Execution Details"
            >
              <div className="flex flex-wrap items-center justify-between gap-2">
                <span className="font-mono font-semibold text-ink">
                  Execution Detail: {displayedExecution.executionId}
                </span>
                <Badge variant={executionStatusVariant(displayedExecution.executionStatus)}>
                  {displayedExecution.executionStatus}
                </Badge>
              </div>

              <div className="grid grid-cols-1 sm:grid-cols-2 gap-1.5 text-ink-secondary">
                <div>
                  Action: <span className="font-mono text-ink">{displayedExecution.actionType}</span>
                </div>
                <div>
                  Target:{' '}
                  <span className="font-mono text-ink">
                    {displayedExecution.targetExternalResourceId} ({displayedExecution.targetResourceType})
                  </span>
                </div>
                <div>
                  Idempotency Key:{' '}
                  <span className="font-mono text-ink">{displayedExecution.idempotencyKey}</span>
                </div>
                <div>
                  Triggered By:{' '}
                  <span className="font-mono text-ink">{displayedExecution.triggeredByUserId}</span>
                </div>
                <div>
                  Queued: <span className="text-ink">{formatDateTime(displayedExecution.queuedAt)}</span>
                </div>
                <div>
                  Started:{' '}
                  <span className="text-ink">
                    {displayedExecution.startedAt ? formatDateTime(displayedExecution.startedAt) : 'Not started'}
                  </span>
                </div>
                <div>
                  Completed:{' '}
                  <span className="text-ink">
                    {displayedExecution.completedAt
                      ? formatDateTime(displayedExecution.completedAt)
                      : 'In progress / Pending'}
                  </span>
                </div>
                {displayedExecution.verificationStatus && (
                  <div>
                    Verification:{' '}
                    <span className="font-mono text-ink">{displayedExecution.verificationStatus}</span>
                  </div>
                )}
                {displayedExecution.failureCode && (
                  <div>
                    Failure Code:{' '}
                    <span className="font-mono text-danger">{displayedExecution.failureCode}</span>
                  </div>
                )}
                {displayedExecution.failureMessage && (
                  <div className="sm:col-span-2 text-danger">
                    Failure Message: {displayedExecution.failureMessage}
                  </div>
                )}
              </div>

              {displayedExecution.executionStatus === 'UNKNOWN' && (
                <div className="pt-2 border-t border-border space-y-2">
                  {orgRoleLoading ? (
                    <div className="text-ink-secondary">Checking organization permissions...</div>
                  ) : !canManageCloud ? (
                    <div className="rounded-md border border-border bg-surface px-2.5 py-1.5 text-ink-secondary">
                      Read-only: ADMIN or OWNER role is required to reconcile UNKNOWN executions.
                    </div>
                  ) : (
                    <div className="flex flex-wrap items-center justify-between gap-2">
                      <span className="text-warning">
                        Outcome is UNKNOWN. Verify the actual resource state via read-only AWS reconciliation.
                      </span>
                      <Button
                        size="sm"
                        variant="primary"
                        onClick={() => {
                          setReconcileError(null);
                          setConfirmReconcileExecution(displayedExecution);
                        }}
                        leftIcon={<ShieldCheck className="w-3.5 h-3.5" />}
                      >
                        Reconcile Outcome
                      </Button>
                    </div>
                  )}
                </div>
              )}
            </div>
          ) : null}
        </div>
      )}

      {/* Confirm UNKNOWN Execution Reconciliation Modal */}
      <Modal
        open={confirmReconcileExecution !== null}
        onClose={() => {
          if (!reconcileMutation.isPending) {
            setConfirmReconcileExecution(null);
          }
        }}
        title="Confirm Execution Outcome Reconciliation"
      >
        <div className="space-y-3 text-xs text-ink-secondary">
          <p>
            Reconciliation checks the current outcome of{' '}
            <span className="font-mono text-ink">
              {confirmReconcileExecution?.executionId}
            </span>{' '}
            using server-side read-only AWS verification. No AWS mutations are performed and no
            client-supplied evidence is accepted.
          </p>
          {reconcileError && (
            <div role="alert" className="rounded-md border border-danger/30 bg-danger/5 px-3 py-2 text-danger">
              {reconcileError}
            </div>
          )}
          <div className="flex justify-end gap-2 pt-2">
            <Button
              size="sm"
              variant="secondary"
              disabled={reconcileMutation.isPending}
              onClick={() => setConfirmReconcileExecution(null)}
            >
              Cancel
            </Button>
            <Button
              size="sm"
              variant="primary"
              loading={reconcileMutation.isPending}
              onClick={() => void handleConfirmReconcile()}
            >
              Confirm Reconcile
            </Button>
          </div>
        </div>
      </Modal>
    </div>
  );
}
