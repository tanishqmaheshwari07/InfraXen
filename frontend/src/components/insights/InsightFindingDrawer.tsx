import { useEffect, useState } from 'react';
import { AnimatePresence, motion } from 'framer-motion';
import {
  AlertCircle,
  CheckCircle2,
  ExternalLink,
  Lock,
  RefreshCw,
  RotateCcw,
  ShieldCheck,
  Wrench,
  X,
} from 'lucide-react';
import { Link } from 'react-router-dom';
import { EvidenceViewer } from '@/components/insights/EvidenceViewer';
import { RemediationWorkspace } from '@/components/insights/RemediationWorkspace';
import { Badge, Button, Modal, Skeleton, type BadgeVariant } from '@/components/ui';
import { useDialogFocusTrap } from '@/hooks/useDialogFocusTrap';
import { useFindingDetails, useUpdateFindingStatus } from '@/hooks/useFindings';
import type { NormalizedApiError } from '@/lib/apiClient';
import type { CloudConnectionSummary } from '@/services/dashboardService';
import { useToastStore } from '@/stores/toastStore';
import type { CloudFindingSeverity, CloudFindingStatus } from '@/types/findings';

interface InsightFindingDrawerProps {
  open: boolean;
  organizationId: string | null;
  organizationName: string | null;
  findingId: string | null;
  connectionsById: Map<string, CloudConnectionSummary>;
  canManageFindings?: boolean;
  isMemberOnly?: boolean;
  onClose: () => void;
  onViewResource: (resourceId: string, cloudConnectionId: string) => void;
}

function severityVariant(severity: CloudFindingSeverity): BadgeVariant {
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

function statusVariant(status: CloudFindingStatus): BadgeVariant {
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
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  });
}

function MetadataRow({
  label,
  value,
  mono = true,
}: {
  label: string;
  value: string;
  mono?: boolean;
}) {
  return (
    <div className="rounded-lg bg-canvas border border-border px-3 py-2 space-y-0.5">
      <div className="text-[10.5px] text-ink-secondary">{label}</div>
      <div
        className={
          mono ? 'font-mono text-[11.5px] text-ink break-all' : 'text-xs text-ink break-all'
        }
      >
        {value}
      </div>
    </div>
  );
}

export function InsightFindingDrawer({
  open,
  organizationId,
  organizationName,
  findingId,
  connectionsById,
  canManageFindings = false,
  isMemberOnly = false,
  onClose,
  onViewResource,
}: InsightFindingDrawerProps) {
  const [activeTab, setActiveTab] = useState<'overview' | 'remediation'>('overview');
  const [confirmResolveOpen, setConfirmResolveOpen] = useState(false);
  const [pendingStatus, setPendingStatus] = useState<CloudFindingStatus | null>(null);
  const [statusFeedback, setStatusFeedback] = useState<{
    type: 'success' | 'error';
    message: string;
  } | null>(null);

  const showToast = useToastStore((s) => s.showToast);
  const drawerRef = useDialogFocusTrap(
    open && Boolean(findingId) && !confirmResolveOpen,
    onClose,
  );
  const detailQuery = useFindingDetails(organizationId, findingId, open);
  const statusMutation = useUpdateFindingStatus(organizationId);
  const { reset: resetStatusMutation } = statusMutation;

  useEffect(() => {
    setActiveTab('overview');
    setConfirmResolveOpen(false);
    setPendingStatus(null);
    setStatusFeedback(null);
    resetStatusMutation();
  }, [findingId, organizationId, open, resetStatusMutation]);

  const finding = detailQuery.data;
  const connection = finding ? connectionsById.get(finding.cloudConnectionId) : undefined;
  const isMutating = statusMutation.isPending;

  async function executeStatusUpdate(targetStatus: CloudFindingStatus) {
    if (!finding || !canManageFindings || isMutating) return;
    setStatusFeedback(null);
    setPendingStatus(targetStatus);
    try {
      const updated = await statusMutation.mutateAsync({
        findingId: finding.id,
        status: targetStatus,
      });
      setConfirmResolveOpen(false);
      const message =
        updated.status === 'ACKNOWLEDGED'
          ? 'Finding acknowledged.'
          : updated.status === 'RESOLVED'
            ? 'Finding marked as resolved.'
            : 'Finding reopened.';
      setStatusFeedback({ type: 'success', message });
      showToast(message, 'success');
    } catch (err) {
      setConfirmResolveOpen(false);
      const message =
        (err as NormalizedApiError | null)?.message ?? 'Unable to update finding status.';
      setStatusFeedback({ type: 'error', message });
    } finally {
      setPendingStatus(null);
    }
  }

  return (
    <>
      <AnimatePresence>
        {open && findingId && (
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
              aria-label="Infrastructure finding details"
              tabIndex={-1}
              initial={{ x: '100%' }}
              animate={{ x: 0 }}
              exit={{ x: '100%' }}
              transition={{ duration: 0.24, ease: [0.22, 1, 0.36, 1] }}
              className="relative z-10 w-full max-w-xl bg-surface border-l border-border float-card h-full flex flex-col outline-none"
            >
              {/* Header */}
              <div className="px-5 py-4 border-b border-border flex items-start justify-between gap-4 shrink-0">
                <div className="space-y-1 min-w-0">
                  <div className="font-mono text-[10.5px] uppercase tracking-wider text-ink-secondary">
                    Infrastructure Finding
                  </div>
                  {finding ? (
                    <>
                      <h2 className="font-display text-base font-bold text-ink leading-snug">
                        {finding.title}
                      </h2>
                      <div className="flex flex-wrap items-center gap-2 pt-0.5">
                        <Badge variant={severityVariant(finding.severity)} dot>
                          {finding.severity}
                        </Badge>
                        <Badge variant={statusVariant(finding.status)}>
                          {finding.status}
                        </Badge>
                      </div>
                    </>
                  ) : (
                    <h2 className="font-display text-base font-bold text-ink">
                      Finding Details
                    </h2>
                  )}
                </div>

                <button
                  type="button"
                  onClick={onClose}
                  aria-label="Close finding details drawer"
                  className="w-8 h-8 rounded-lg text-ink-secondary hover:text-ink hover:bg-subtle flex items-center justify-center transition-colors cursor-pointer shrink-0"
                >
                  <X className="w-4 h-4" />
                </button>
              </div>

              {/* Body */}
              <div className="flex-1 overflow-y-auto custom-scroll p-5 space-y-5">
                {detailQuery.isLoading ? (
                  <div className="space-y-4" aria-label="Loading finding details">
                    <Skeleton className="h-20 w-full" />
                    <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
                      <Skeleton className="h-14 w-full" />
                      <Skeleton className="h-14 w-full" />
                      <Skeleton className="h-14 w-full" />
                      <Skeleton className="h-14 w-full" />
                    </div>
                    <Skeleton className="h-32 w-full" />
                  </div>
                ) : detailQuery.isError ? (
                  <div className="rounded-xl bg-canvas border border-border p-5 space-y-3">
                    <div className="flex items-start gap-2.5 text-sm text-danger">
                      <AlertCircle className="w-4 h-4 shrink-0 mt-0.5" />
                      <div>
                        <div className="font-medium">Unable to load finding details</div>
                        <p className="text-xs text-ink-secondary mt-0.5">
                          {(detailQuery.error as unknown as NormalizedApiError | null)?.message ??
                            'This finding could not be retrieved or may no longer be available.'}
                        </p>
                      </div>
                    </div>
                    <Button
                      size="sm"
                      variant="secondary"
                      onClick={() => void detailQuery.refetch()}
                      leftIcon={<RefreshCw className="w-3.5 h-3.5" />}
                    >
                      Retry Details
                    </Button>
                  </div>
                ) : finding ? (
                  <>
                    {/* Drawer View Tabs */}
                    <div
                      role="tablist"
                      aria-label="Finding detail views"
                      className="flex items-center gap-1 rounded-xl bg-canvas border border-border p-1"
                    >
                      <button
                        type="button"
                        role="tab"
                        aria-selected={activeTab === 'overview'}
                        onClick={() => setActiveTab('overview')}
                        className={`flex-1 rounded-lg px-3 py-1.5 text-xs font-medium transition-colors cursor-pointer ${
                          activeTab === 'overview'
                            ? 'bg-surface text-ink shadow-xs border border-border/80'
                            : 'text-ink-secondary hover:text-ink'
                        }`}
                      >
                        Overview &amp; Evidence
                      </button>
                      <button
                        type="button"
                        role="tab"
                        aria-selected={activeTab === 'remediation'}
                        onClick={() => setActiveTab('remediation')}
                        className={`flex-1 inline-flex items-center justify-center gap-1.5 rounded-lg px-3 py-1.5 text-xs font-medium transition-colors cursor-pointer ${
                          activeTab === 'remediation'
                            ? 'bg-surface text-ink shadow-xs border border-border/80'
                            : 'text-ink-secondary hover:text-ink'
                        }`}
                      >
                        <Wrench className="w-3.5 h-3.5" />
                        Remediation Workspace
                      </button>
                    </div>

                    {activeTab === 'remediation' ? (
                      <RemediationWorkspace
                        organizationId={organizationId}
                        finding={finding}
                        connection={connection}
                        enabled={open && activeTab === 'remediation'}
                        onViewResource={onViewResource}
                        onCloseDrawer={onClose}
                      />
                    ) : (
                      <>
                    {/* Role-Aware Status Actions */}
                    <div className="rounded-xl bg-canvas border border-border p-3.5 space-y-2.5">
                      <div className="flex flex-wrap items-center justify-between gap-2">
                        <span className="font-mono text-[10.5px] uppercase tracking-wider text-ink-secondary">
                          Status Actions
                        </span>
                        <div className="flex flex-wrap items-center gap-2">
                          <Button
                            size="sm"
                            variant="secondary"
                            onClick={() => setActiveTab('remediation')}
                            leftIcon={<Wrench className="w-3.5 h-3.5" />}
                          >
                            Open Remediation Workspace
                          </Button>
                          {finding.status === 'OPEN' && (
                            <>
                              <Button
                                size="sm"
                                variant="secondary"
                                disabled={!canManageFindings || isMutating}
                                loading={isMutating && pendingStatus === 'ACKNOWLEDGED'}
                                title={
                                  !canManageFindings
                                    ? 'Requires ADMIN or OWNER role to update finding status'
                                    : undefined
                                }
                                onClick={() => void executeStatusUpdate('ACKNOWLEDGED')}
                                leftIcon={<ShieldCheck className="w-3.5 h-3.5" />}
                              >
                                Acknowledge
                              </Button>
                              <Button
                                size="sm"
                                variant="primary"
                                disabled={!canManageFindings || isMutating}
                                loading={isMutating && pendingStatus === 'RESOLVED'}
                                title={
                                  !canManageFindings
                                    ? 'Requires ADMIN or OWNER role to update finding status'
                                    : undefined
                                }
                                onClick={() => setConfirmResolveOpen(true)}
                                leftIcon={<CheckCircle2 className="w-3.5 h-3.5" />}
                              >
                                Resolve
                              </Button>
                            </>
                          )}

                          {finding.status === 'ACKNOWLEDGED' && (
                            <>
                              <Button
                                size="sm"
                                variant="secondary"
                                disabled={!canManageFindings || isMutating}
                                loading={isMutating && pendingStatus === 'OPEN'}
                                title={
                                  !canManageFindings
                                    ? 'Requires ADMIN or OWNER role to update finding status'
                                    : undefined
                                }
                                onClick={() => void executeStatusUpdate('OPEN')}
                                leftIcon={<RotateCcw className="w-3.5 h-3.5" />}
                              >
                                Reopen
                              </Button>
                              <Button
                                size="sm"
                                variant="primary"
                                disabled={!canManageFindings || isMutating}
                                loading={isMutating && pendingStatus === 'RESOLVED'}
                                title={
                                  !canManageFindings
                                    ? 'Requires ADMIN or OWNER role to update finding status'
                                    : undefined
                                }
                                onClick={() => setConfirmResolveOpen(true)}
                                leftIcon={<CheckCircle2 className="w-3.5 h-3.5" />}
                              >
                                Resolve
                              </Button>
                            </>
                          )}

                          {finding.status === 'RESOLVED' && (
                            <Button
                              size="sm"
                              variant="secondary"
                              disabled={!canManageFindings || isMutating}
                              loading={isMutating && pendingStatus === 'OPEN'}
                              title={
                                !canManageFindings
                                  ? 'Requires ADMIN or OWNER role to update finding status'
                                  : undefined
                              }
                              onClick={() => void executeStatusUpdate('OPEN')}
                              leftIcon={<RotateCcw className="w-3.5 h-3.5" />}
                            >
                              Reopen
                            </Button>
                          )}
                        </div>
                      </div>

                      {!canManageFindings && (
                        <div className="flex items-center gap-1.5 text-[11px] text-ink-secondary">
                          <Lock className="w-3 h-3 shrink-0" />
                          <span>
                            {isMemberOnly
                              ? 'Read-only access: ADMIN or OWNER role is required to acknowledge, resolve, or reopen findings.'
                              : 'Finding status actions require ADMIN or OWNER permissions.'}
                          </span>
                        </div>
                      )}

                      {statusFeedback && (
                        <div
                          role={statusFeedback.type === 'error' ? 'alert' : 'status'}
                          className={
                            statusFeedback.type === 'success'
                              ? 'rounded-lg border border-success-border bg-success-bg px-3 py-2 text-xs text-success flex items-center gap-2'
                              : 'rounded-lg border border-danger-border bg-danger-bg px-3 py-2 text-xs text-danger flex items-center gap-2'
                          }
                        >
                          {statusFeedback.type === 'success' ? (
                            <CheckCircle2 className="w-3.5 h-3.5 shrink-0" />
                          ) : (
                            <AlertCircle className="w-3.5 h-3.5 shrink-0" />
                          )}
                          <span>{statusFeedback.message}</span>
                        </div>
                      )}
                    </div>

                    {/* Description */}
                    <div className="rounded-xl bg-canvas border border-border p-4 space-y-1.5">
                      <div className="font-mono text-[10.5px] uppercase tracking-wider text-ink-secondary">
                        Description
                      </div>
                      <p className="text-xs text-ink leading-relaxed">{finding.description}</p>
                    </div>

                    {/* Resource Navigation */}
                    {finding.resourceId ? (
                      <div className="rounded-xl bg-canvas border border-border p-3.5 flex flex-wrap items-center justify-between gap-3">
                        <div className="min-w-0">
                          <div className="text-[10.5px] text-ink-secondary">
                            Associated Cloud Resource
                          </div>
                          <div className="font-mono text-xs font-medium text-ink truncate">
                            {finding.resourceId}
                          </div>
                        </div>
                        <div className="flex flex-wrap items-center gap-2">
                          <Link
                            to={`/app/topology?resourceId=${encodeURIComponent(finding.resourceId)}&cloudConnectionId=${encodeURIComponent(finding.cloudConnectionId)}`}
                            onClick={onClose}
                            className="inline-flex items-center gap-1.5 px-2.5 py-1.5 rounded-lg bg-surface border border-border hover:bg-subtle text-xs font-medium text-ink transition-colors"
                          >
                            <span>View in Topology</span>
                            <ExternalLink className="w-3.5 h-3.5" />
                          </Link>
                          <Button
                            size="sm"
                            variant="secondary"
                            onClick={() =>
                              onViewResource(finding.resourceId!, finding.cloudConnectionId)
                            }
                            rightIcon={<ExternalLink className="w-3.5 h-3.5" />}
                          >
                            View Resource
                          </Button>
                        </div>
                      </div>
                    ) : (
                      <div className="rounded-xl bg-canvas border border-border p-3.5 text-xs text-ink-secondary">
                        Connection-level observation — no individual cloud resource is associated with
                        this finding.
                      </div>
                    )}

                    {/* Classification & Identity */}
                    <div className="space-y-2">
                      <h3 className="font-mono text-[10.5px] uppercase tracking-wider text-ink-secondary">
                        Classification &amp; Scope
                      </h3>
                      <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5">
                        <MetadataRow label="Rule ID" value={finding.ruleId} />
                        <MetadataRow label="Finding Type" value={finding.findingType} />
                        <MetadataRow label="Finding ID" value={finding.id} />
                        <MetadataRow
                          label="Organization"
                          value={
                            organizationName
                              ? `${organizationName} (${finding.organizationId})`
                              : finding.organizationId
                          }
                        />
                        <MetadataRow
                          label="Cloud Connection"
                          value={
                            connection
                              ? `${connection.connectionName} (${connection.provider} · ${connection.region})`
                              : finding.cloudConnectionId
                          }
                        />
                        <MetadataRow
                          label="Resource ID"
                          value={finding.resourceId ?? 'Connection-level (none)'}
                        />
                      </div>
                    </div>

                    {/* Evidence */}
                    <div className="space-y-2">
                      <h3 className="font-mono text-[10.5px] uppercase tracking-wider text-ink-secondary">
                        Evidence
                      </h3>
                      <EvidenceViewer evidence={finding.evidence} />
                    </div>

                    {/* Lifecycle Timestamps */}
                    <div className="space-y-2">
                      <h3 className="font-mono text-[10.5px] uppercase tracking-wider text-ink-secondary">
                        Timeline
                      </h3>
                      <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5">
                        <MetadataRow
                          label="First Detected"
                          value={formatDateTime(finding.firstDetectedAt)}
                        />
                        <MetadataRow
                          label="Last Detected"
                          value={formatDateTime(finding.lastDetectedAt)}
                        />
                        <MetadataRow
                          label="Last Evaluated"
                          value={formatDateTime(finding.lastEvaluatedAt)}
                        />
                        <MetadataRow label="Created" value={formatDateTime(finding.createdAt)} />
                        <MetadataRow label="Updated" value={formatDateTime(finding.updatedAt)} />
                        {finding.resolvedAt && (
                          <MetadataRow
                            label="Resolved"
                            value={formatDateTime(finding.resolvedAt)}
                          />
                        )}
                      </div>
                    </div>
                      </>
                    )}
                  </>
                ) : null}
              </div>
            </motion.aside>
          </div>
        )}
      </AnimatePresence>

      {/* Confirmation Modal for Resolving a Finding */}
      <Modal
        open={confirmResolveOpen}
        onClose={() => {
          if (!isMutating) setConfirmResolveOpen(false);
        }}
        title="Resolve infrastructure finding"
        description="Mark this finding as RESOLVED. If the underlying condition is still present on the next discovery sync, the rule engine will reopen it automatically."
        maxWidthClass="max-w-md"
        footer={
          <div className="flex items-center justify-end gap-2">
            <Button
              variant="secondary"
              size="sm"
              disabled={isMutating}
              onClick={() => setConfirmResolveOpen(false)}
            >
              Cancel
            </Button>
            <Button
              variant="primary"
              size="sm"
              loading={isMutating && pendingStatus === 'RESOLVED'}
              onClick={() => void executeStatusUpdate('RESOLVED')}
              leftIcon={<CheckCircle2 className="w-3.5 h-3.5" />}
            >
              Confirm Resolve
            </Button>
          </div>
        }
      >
        <div className="text-xs text-ink-secondary space-y-1.5">
          <div className="font-medium text-ink">{finding?.title}</div>
          <div className="font-mono text-[11px] text-ink-muted">{finding?.ruleId}</div>
        </div>
      </Modal>
    </>
  );
}
