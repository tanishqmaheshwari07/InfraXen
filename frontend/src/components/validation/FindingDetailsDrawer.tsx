import { AnimatePresence, motion } from 'framer-motion';
import { AlertCircle, AlertTriangle, Info, ShieldCheck, X } from 'lucide-react';
import { Badge, type BadgeVariant } from '@/components/ui';
import { useDialogFocusTrap } from '@/hooks/useDialogFocusTrap';
import type { GraphNodeSummary } from '@/services/dashboardService';
import type { GraphValidationFinding } from '@/services/validationService';

interface FindingDetailsDrawerProps {
  open: boolean;
  finding: GraphValidationFinding | null;
  nodesById: Map<string, GraphNodeSummary>;
  onClose: () => void;
}

function severityVariant(severity: string): BadgeVariant {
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

function getRemediationGuidance(findingType: string): string[] {
  switch (findingType) {
    case 'DUPLICATE_RELATIONSHIP':
      return [
        'Run a fresh cloud resource discovery sync to let the relationship reconciler normalize edge records.',
        'Verify that no manual or out-of-band database inserts created duplicate edge rows for the same connection and relationship type.',
      ];
    case 'DANGLING_RELATIONSHIP':
      return [
        'Trigger a new synchronization run for the affected cloud connection so stale or orphaned edges are reconciled.',
        'Confirm the source and target resources still belong to the same organization and cloud connection.',
      ];
    case 'INVALID_RELATIONSHIP_TYPE':
      return [
        'Review the source and target resource types to confirm the relationship matches expected AWS architecture semantics.',
        'Trigger a fresh discovery sync to replace any obsolete or mismatched relationship records.',
      ];
    case 'INACTIVE_ENDPOINT':
      return [
        'Inspect whether the referenced resource is marked STALE or DELETED in the Cloud Resource Inventory.',
        'Re-run discovery on the associated cloud connection to verify current AWS state and reconcile inactive edges.',
      ];
    case 'ORPHAN_RESOURCE':
      return [
        'Verify whether this resource is intentionally standalone or still being provisioned.',
        'If it should be attached (for example an EC2 instance, Subnet, or Route Table), review its VPC/subnet metadata and run a new discovery sync.',
      ];
    default:
      return [
        'Inspect the referenced resources in Cloud Resource Inventory and Infrastructure Topology.',
        'Trigger a fresh read-only cloud discovery run to verify the latest AWS infrastructure state.',
      ];
  }
}

export function FindingDetailsDrawer({
  open,
  finding,
  nodesById,
  onClose,
}: FindingDetailsDrawerProps) {
  const drawerRef = useDialogFocusTrap(open && Boolean(finding), onClose);

  const sourceNode = finding?.sourceResourceId ? nodesById.get(finding.sourceResourceId) : undefined;
  const targetNode = finding?.targetResourceId ? nodesById.get(finding.targetResourceId) : undefined;

  return (
    <AnimatePresence>
      {open && finding && (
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
            aria-label="Validation finding details"
            tabIndex={-1}
            initial={{ x: '100%' }}
            animate={{ x: 0 }}
            exit={{ x: '100%' }}
            transition={{ duration: 0.24, ease: [0.22, 1, 0.36, 1] }}
            className="relative z-10 w-full max-w-lg bg-surface border-l border-border float-card h-full flex flex-col outline-none"
          >
            <div className="px-5 py-4 border-b border-border flex items-start justify-between gap-4">
              <div className="space-y-1">
                <div className="font-mono text-[10.5px] uppercase tracking-wider text-ink-secondary">
                  Graph Integrity Finding
                </div>
                <div className="flex items-center gap-2">
                  <h2 className="font-display text-base font-bold text-ink">
                    {finding.findingType}
                  </h2>
                  <Badge variant={severityVariant(finding.severity)} dot>
                    {finding.severity}
                  </Badge>
                </div>
              </div>
              <button
                type="button"
                onClick={onClose}
                aria-label="Close finding drawer"
                className="w-8 h-8 rounded-lg text-ink-secondary hover:text-ink hover:bg-subtle flex items-center justify-center transition-colors cursor-pointer"
              >
                <X className="w-4 h-4" />
              </button>
            </div>

            <div className="flex-1 overflow-y-auto custom-scroll p-5 space-y-5">
              <div className="rounded-xl bg-canvas border border-border p-4 space-y-1.5">
                <div className="text-[11px] font-semibold text-ink flex items-center gap-1.5">
                  {finding.severity === 'ERROR' ? (
                    <AlertCircle className="w-3.5 h-3.5 text-danger" />
                  ) : finding.severity === 'WARNING' ? (
                    <AlertTriangle className="w-3.5 h-3.5 text-warning" />
                  ) : (
                    <Info className="w-3.5 h-3.5 text-workspace" />
                  )}
                  <span>Summary</span>
                </div>
                <p className="text-xs text-ink-secondary leading-relaxed">{finding.message}</p>
              </div>

              <div className="space-y-3">
                <div className="rounded-lg bg-canvas border border-border p-3 space-y-1">
                  <div className="text-[10.5px] text-ink-secondary">Source Resource</div>
                  <div className="font-mono text-xs font-semibold text-ink break-all">
                    {sourceNode
                      ? `${sourceNode.label} (${sourceNode.resourceType})`
                      : finding.sourceResourceId ?? '—'}
                  </div>
                  {finding.sourceResourceId && (
                    <div className="font-mono text-[10.5px] text-ink-muted break-all">
                      ID: {finding.sourceResourceId}
                      {sourceNode ? ` · ${sourceNode.lifecycleStatus}` : ''}
                    </div>
                  )}
                </div>

                <div className="rounded-lg bg-canvas border border-border p-3 space-y-1">
                  <div className="text-[10.5px] text-ink-secondary">Related / Target Resource</div>
                  <div className="font-mono text-xs font-semibold text-ink break-all">
                    {targetNode
                      ? `${targetNode.label} (${targetNode.resourceType})`
                      : finding.targetResourceId ?? 'None'}
                  </div>
                  {finding.targetResourceId && (
                    <div className="font-mono text-[10.5px] text-ink-muted break-all">
                      ID: {finding.targetResourceId}
                      {targetNode ? ` · ${targetNode.lifecycleStatus}` : ''}
                    </div>
                  )}
                </div>

                {finding.relationshipType && (
                  <div className="rounded-lg bg-canvas border border-border p-3 space-y-1">
                    <div className="text-[10.5px] text-ink-secondary">Relationship Type</div>
                    <Badge variant="neutral">{finding.relationshipType}</Badge>
                  </div>
                )}
              </div>

              <div className="rounded-xl bg-accent-soft border border-blue-200 p-4 space-y-2">
                <div className="text-xs font-semibold text-ink flex items-center gap-1.5">
                  <ShieldCheck className="w-4 h-4 text-accent" />
                  <span>Suggested Remediation Guidance</span>
                </div>
                <ul className="space-y-1.5 text-xs text-ink-secondary list-disc pl-4 leading-relaxed">
                  {getRemediationGuidance(finding.findingType).map((step) => (
                    <li key={step}>{step}</li>
                  ))}
                </ul>
              </div>
            </div>
          </motion.aside>
        </div>
      )}
    </AnimatePresence>
  );
}
