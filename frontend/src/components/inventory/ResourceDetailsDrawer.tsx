import { useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { AnimatePresence, motion } from 'framer-motion';
import {
  AlertCircle,
  ArrowRight,
  Check,
  Copy,
  Network,
  RefreshCw,
  Tag,
  X,
} from 'lucide-react';
import { Link } from 'react-router-dom';
import { Badge, Button, Skeleton, type BadgeVariant } from '@/components/ui';
import { useDialogFocusTrap } from '@/hooks/useDialogFocusTrap';
import type { NormalizedApiError } from '@/lib/apiClient';
import type { CloudConnectionSummary } from '@/services/dashboardService';
import { inventoryService } from '@/services/inventoryService';
import { useToastStore } from '@/stores/toastStore';
import { useUiStore } from '@/stores/uiStore';

interface ResourceDetailsDrawerProps {
  open: boolean;
  organizationId: string;
  resourceId: string | null;
  connectionsById: Map<string, CloudConnectionSummary>;
  onClose: () => void;
}

function lifecycleVariant(status: string): BadgeVariant {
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
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  });
}

function renderJsonLine(line: string, index: number) {
  const keyMatch = line.match(/^(\s*)"([^"]+)":(.*)$/);
  if (!keyMatch) {
    return (
      <div key={index} className="text-ink-secondary whitespace-pre">
        {line}
      </div>
    );
  }
  const [, indent, key, rest] = keyMatch;
  const trimmedRest = rest.trim();
  let valueClass = 'text-ink';
  if (trimmedRest.startsWith('"')) valueClass = 'text-emerald-700';
  else if (trimmedRest === 'true' || trimmedRest === 'true,' || trimmedRest === 'false' || trimmedRest === 'false,') {
    valueClass = 'text-amber-700';
  } else if (/^\d/.test(trimmedRest)) {
    valueClass = 'text-workspace';
  }

  return (
    <div key={index} className="whitespace-pre">
      <span>{indent}</span>
      <span className="text-sky-800 font-medium">&quot;{key}&quot;</span>
      <span className="text-ink-secondary">:</span>
      <span className={valueClass}>{rest}</span>
    </div>
  );
}

export function ResourceDetailsDrawer({
  open,
  organizationId,
  resourceId,
  connectionsById,
  onClose,
}: ResourceDetailsDrawerProps) {
  const [copiedId, setCopiedId] = useState(false);
  const [copiedJson, setCopiedJson] = useState(false);
  const showToast = useToastStore((s) => s.showToast);
  const setSelectedInspectorResourceId = useUiStore((s) => s.setSelectedInspectorResourceId);
  const drawerRef = useDialogFocusTrap(open, onClose);

  const {
    data: resource,
    isLoading,
    isError,
    error,
    refetch,
  } = useQuery({
    queryKey: ['resource-detail', organizationId, resourceId],
    queryFn: () => inventoryService.getResourceDetails(organizationId, resourceId!),
    enabled: open && Boolean(organizationId && resourceId),
  });

  const connId = resource?.cloudConnectionId ?? null;

  const { data: connectionGraph } = useQuery({
    queryKey: ['resource-connection-graph', organizationId, connId],
    queryFn: () => inventoryService.getConnectionGraph(organizationId, connId!),
    enabled: open && Boolean(organizationId && connId),
  });

  const relatedEdges = useMemo(() => {
    if (!resource || !connectionGraph) return [];
    const nodeById = new Map(connectionGraph.nodes.map((n) => [n.id, n]));
    return connectionGraph.edges
      .filter((e) => e.sourceResourceId === resource.id || e.targetResourceId === resource.id)
      .map((edge) => {
        const isOutgoing = edge.sourceResourceId === resource.id;
        const peerId = isOutgoing ? edge.targetResourceId : edge.sourceResourceId;
        const peer = nodeById.get(peerId);
        return {
          id: edge.id,
          direction: isOutgoing ? 'outgoing' : 'incoming',
          relationshipType: edge.relationshipType,
          peerId,
          peerLabel: peer?.label ?? peerId,
          peerType: peer?.resourceType ?? 'RESOURCE',
        };
      });
  }, [resource, connectionGraph]);

  const formattedJsonString = useMemo(
    () => JSON.stringify(resource?.details ?? {}, null, 2),
    [resource?.details],
  );
  const formattedJsonLines = useMemo(
    () => formattedJsonString.split('\n'),
    [formattedJsonString],
  );

  const tags = useMemo(() => {
    const raw = resource?.details?.tags ?? resource?.details?.Tags;
    if (!raw) return [] as Array<[string, string]>;
    if (Array.isArray(raw)) {
      return raw
        .map((item) => {
          if (item && typeof item === 'object') {
            const rec = item as Record<string, unknown>;
            const k = rec.key ?? rec.Key;
            const v = rec.value ?? rec.Value;
            if (typeof k === 'string') return [k, v != null ? String(v) : ''] as [string, string];
          }
          return null;
        })
        .filter((e): e is [string, string] => e !== null);
    }
    if (typeof raw === 'object') {
      return Object.entries(raw as Record<string, unknown>).map(([k, v]) => [
        k,
        v != null ? String(v) : '',
      ]);
    }
    return [];
  }, [resource?.details]);

  async function handleCopyExternalId() {
    if (!resource?.externalResourceId) return;
    try {
      await navigator.clipboard.writeText(resource.externalResourceId);
      setCopiedId(true);
      setTimeout(() => setCopiedId(false), 1800);
      showToast('Resource ID copied to clipboard.');
    } catch {
      showToast('Clipboard access unavailable.', 'warning');
    }
  }

  async function handleCopyJson() {
    try {
      await navigator.clipboard.writeText(formattedJsonString);
      setCopiedJson(true);
      setTimeout(() => setCopiedJson(false), 1800);
      showToast('Metadata JSON copied to clipboard.');
    } catch {
      showToast('Clipboard access unavailable.', 'warning');
    }
  }

  const connectionName = resource
    ? (connectionsById.get(resource.cloudConnectionId)?.connectionName ?? resource.cloudConnectionId)
    : '';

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
            aria-label="Resource details"
            tabIndex={-1}
            initial={{ x: '100%' }}
            animate={{ x: 0 }}
            exit={{ x: '100%' }}
            transition={{ duration: 0.24, ease: [0.22, 1, 0.36, 1] }}
            className="relative z-10 w-full max-w-xl bg-surface border-l border-border float-card h-full flex flex-col outline-none"
          >
            {/* Header */}
            <div className="px-5 py-4 border-b border-border flex items-start justify-between gap-4 shrink-0">
              <div className="min-w-0">
                <div className="font-mono text-[10.5px] uppercase tracking-wider text-ink-secondary">
                  Cloud Resource Inspector
                </div>
                <h2 className="font-display text-lg font-bold text-ink truncate mt-0.5">
                  {resource
                    ? resource.resourceName || resource.externalResourceId
                    : 'Loading resource...'}
                </h2>
              </div>
              <button
                type="button"
                onClick={onClose}
                aria-label="Close resource drawer"
                className="w-8 h-8 rounded-lg text-ink-secondary hover:text-ink hover:bg-subtle flex items-center justify-center transition-colors cursor-pointer shrink-0"
              >
                <X className="w-4 h-4" />
              </button>
            </div>

            {/* Body */}
            <div className="flex-1 overflow-y-auto custom-scroll p-5 space-y-5">
              {isLoading ? (
                <div className="space-y-4">
                  <Skeleton className="h-20 w-full" />
                  <Skeleton className="h-28 w-full" />
                  <Skeleton className="h-44 w-full" />
                </div>
              ) : isError ? (
                <div className="rounded-xl bg-danger-bg border border-danger-border p-4 space-y-3">
                  <div className="flex items-center gap-2 text-xs font-medium text-danger">
                    <AlertCircle className="w-4 h-4 shrink-0" />
                    <span>
                      {(error as unknown as NormalizedApiError | null)?.message ??
                        'Unable to load resource details.'}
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
              ) : resource ? (
                <>
                  {/* Status & ID Card */}
                  <div className="rounded-xl bg-canvas border border-border p-4 space-y-3">
                    <div className="flex flex-wrap items-center gap-2">
                      <Badge variant="accent">{resource.resourceType}</Badge>
                      <Badge variant={lifecycleVariant(resource.lifecycleStatus)} dot>
                        {resource.lifecycleStatus}
                      </Badge>
                      {resource.status && <Badge variant="neutral">{resource.status}</Badge>}
                    </div>

                    <div className="flex items-center justify-between gap-2 pt-1">
                      <div className="min-w-0">
                        <div className="text-[10.5px] text-ink-secondary">Cloud Resource ID</div>
                        <div className="font-mono text-xs font-semibold text-ink break-all">
                          {resource.externalResourceId}
                        </div>
                      </div>
                      <Button
                        variant="secondary"
                        size="sm"
                        onClick={handleCopyExternalId}
                        leftIcon={
                          copiedId ? (
                            <Check className="w-3.5 h-3.5 text-success" />
                          ) : (
                            <Copy className="w-3.5 h-3.5" />
                          )
                        }
                      >
                        {copiedId ? 'Copied' : 'Copy'}
                      </Button>
                    </div>
                  </div>

                  {/* Scope & Timestamps */}
                  <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
                    <div className="rounded-lg bg-canvas border border-border p-3">
                      <div className="text-[10.5px] text-ink-secondary">Cloud Connection</div>
                      <div className="text-xs font-medium text-ink mt-0.5 truncate">
                        {connectionName}
                      </div>
                    </div>
                    <div className="rounded-lg bg-canvas border border-border p-3">
                      <div className="text-[10.5px] text-ink-secondary">Provider &amp; Region</div>
                      <div className="font-mono text-xs font-medium text-ink mt-0.5">
                        {resource.provider} · {resource.region}
                      </div>
                    </div>
                    <div className="rounded-lg bg-canvas border border-border p-3">
                      <div className="text-[10.5px] text-ink-secondary">Last Seen</div>
                      <div className="font-mono text-xs text-ink mt-0.5">
                        {formatDateTime(resource.lastSeenAt)}
                      </div>
                    </div>
                    <div className="rounded-lg bg-canvas border border-border p-3">
                      <div className="text-[10.5px] text-ink-secondary">Last Successful Sync</div>
                      <div className="font-mono text-xs text-ink mt-0.5">
                        {formatDateTime(resource.lastSuccessfulSyncAt)}
                      </div>
                    </div>
                    <div className="rounded-lg bg-canvas border border-border p-3 sm:col-span-2">
                      <div className="text-[10.5px] text-ink-secondary">Created in Inventory</div>
                      <div className="font-mono text-xs text-ink mt-0.5">
                        {formatDateTime(resource.createdAt)}
                      </div>
                    </div>
                  </div>

                  {/* Relationships */}
                  <div className="space-y-2">
                    <div className="flex items-center justify-between">
                      <h3 className="font-display text-xs font-semibold uppercase tracking-wider text-ink-secondary flex items-center gap-1.5">
                        <Network className="w-3.5 h-3.5" />
                        <span>Graph Relationships</span>
                      </h3>
                      <Link
                        to="/app/topology"
                        onClick={onClose}
                        className="text-xs text-accent hover:underline inline-flex items-center gap-1"
                      >
                        <span>Open Graph</span>
                        <ArrowRight className="w-3 h-3" />
                      </Link>
                    </div>

                    {relatedEdges.length === 0 ? (
                      <div className="rounded-lg bg-canvas border border-border p-3 text-xs text-ink-secondary">
                        No active graph edges recorded for this resource.
                      </div>
                    ) : (
                      <div className="space-y-1.5">
                        {relatedEdges.map((edge) => (
                          <button
                            key={edge.id}
                            type="button"
                            onClick={() => setSelectedInspectorResourceId(edge.peerId)}
                            className="w-full text-left rounded-lg bg-canvas border border-border hover:border-border-strong px-3 py-2 flex items-center justify-between gap-2 font-mono text-[11px] transition-colors cursor-pointer"
                          >
                            <div className="flex items-center gap-2 min-w-0">
                              <Badge variant="neutral">{edge.relationshipType}</Badge>
                              <span className="text-ink-muted">
                                {edge.direction === 'outgoing' ? '→' : '←'}
                              </span>
                              <span className="text-ink font-medium truncate">
                                {edge.peerLabel}
                              </span>
                            </div>
                            <span className="text-[10px] text-ink-secondary shrink-0">
                              {edge.peerType}
                            </span>
                          </button>
                        ))}
                      </div>
                    )}
                  </div>

                  {/* Tags */}
                  <div className="space-y-2">
                    <h3 className="font-display text-xs font-semibold uppercase tracking-wider text-ink-secondary flex items-center gap-1.5">
                      <Tag className="w-3.5 h-3.5" />
                      <span>Tags</span>
                    </h3>
                    {tags.length === 0 ? (
                      <div className="rounded-lg bg-canvas border border-border p-3 text-xs text-ink-secondary">
                        No tags recorded for this resource.
                      </div>
                    ) : (
                      <div className="flex flex-wrap gap-1.5">
                        {tags.map(([k, v]) => (
                          <span
                            key={`${k}-${v}`}
                            className="px-2 py-0.5 rounded bg-canvas border border-border font-mono text-[11px] text-ink"
                          >
                            <span className="text-ink-secondary">{k}:</span> {v}
                          </span>
                        ))}
                      </div>
                    )}
                  </div>

                  {/* Metadata JSON */}
                  <div className="space-y-2">
                    <div className="flex items-center justify-between">
                      <h3 className="font-display text-xs font-semibold uppercase tracking-wider text-ink-secondary">
                        Resource Metadata (JSON)
                      </h3>
                      <Button
                        variant="ghost"
                        size="sm"
                        onClick={handleCopyJson}
                        leftIcon={
                          copiedJson ? (
                            <Check className="w-3.5 h-3.5 text-success" />
                          ) : (
                            <Copy className="w-3.5 h-3.5" />
                          )
                        }
                      >
                        {copiedJson ? 'Copied' : 'Copy JSON'}
                      </Button>
                    </div>
                    <div className="rounded-xl bg-canvas border border-border p-3.5 font-mono text-[11.5px] leading-5 overflow-x-auto custom-scroll">
                      {formattedJsonLines.map((line, idx) => renderJsonLine(line, idx))}
                    </div>
                  </div>
                </>
              ) : null}
            </div>
          </motion.aside>
        </div>
      )}
    </AnimatePresence>
  );
}
