import { useEffect, useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import {
  AlertCircle,
  Boxes,
  Check,
  ChevronDown,
  ChevronRight,
  Copy,
  Network,
  RefreshCw,
  Tag,
  X,
} from 'lucide-react';
import { Link, useNavigate } from 'react-router-dom';
import { ResourceRiskIntelligence } from '@/components/ide/ResourceRiskIntelligence';
import { InsightFindingDrawer } from '@/components/insights/InsightFindingDrawer';
import { Badge, Skeleton, type BadgeVariant } from '@/components/ui';
import { useOrganizationRole } from '@/hooks/useOrganizationRole';
import { useResourceRiskFindings } from '@/hooks/useResourceRiskFindings';
import type { NormalizedApiError } from '@/lib/apiClient';
import { cloudConnectionService } from '@/services/cloudConnectionService';
import { type CloudConnectionSummary } from '@/services/dashboardService';
import { inventoryService } from '@/services/inventoryService';
import { useToastStore } from '@/stores/toastStore';
import { useUiStore } from '@/stores/uiStore';

function lifecycleBadge(status: string): BadgeVariant {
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
  else if (
    trimmedRest === 'true' ||
    trimmedRest === 'true,' ||
    trimmedRest === 'false' ||
    trimmedRest === 'false,'
  ) {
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

function extractTags(details: Record<string, unknown> | null | undefined): Array<[string, string]> {
  if (!details) return [];
  const raw = details.tags ?? details.Tags;
  if (!raw) return [];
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
      .filter((entry): entry is [string, string] => entry !== null);
  }
  if (typeof raw === 'object') {
    return Object.entries(raw as Record<string, unknown>).map(([k, v]) => [
      k,
      v != null ? String(v) : '',
    ]);
  }
  return [];
}

export function ResourceInspectorPane({ organizationId }: { organizationId: string | null }) {
  const { selectedInspectorResourceId, setSelectedInspectorResourceId, setInspectorOpen } =
    useUiStore();
  const showToast = useToastStore((s) => s.showToast);
  const navigate = useNavigate();
  const { canManageCloud, isMemberOnly } = useOrganizationRole(organizationId);

  const [copiedId, setCopiedId] = useState(false);
  const [copiedJson, setCopiedJson] = useState(false);
  const [jsonExpanded, setJsonExpanded] = useState(true);
  const [selectedFindingId, setSelectedFindingId] = useState<string | null>(null);

  useEffect(() => {
    setSelectedFindingId(null);
  }, [organizationId, selectedInspectorResourceId]);

  const {
    data: resource,
    isLoading,
    isError,
    error,
    refetch,
  } = useQuery({
    queryKey: ['resource-detail', organizationId, selectedInspectorResourceId],
    queryFn: () =>
      inventoryService.getResourceDetails(organizationId!, selectedInspectorResourceId!),
    enabled: Boolean(organizationId && selectedInspectorResourceId),
  });

  const { data: connections = [] } = useQuery({
    queryKey: ['cloud-connections', organizationId],
    queryFn: () => cloudConnectionService.getConnections(organizationId!),
    enabled: Boolean(organizationId),
  });

  const connId = resource?.cloudConnectionId ?? null;

  const resourceRiskQuery = useResourceRiskFindings(
    organizationId,
    selectedInspectorResourceId,
    connId,
    Boolean(resource),
  );

  const connectionsById = useMemo(() => {
    const map = new Map<string, CloudConnectionSummary>();
    connections.forEach((c) => map.set(c.id, c));
    return map;
  }, [connections]);

  const { data: connectionGraph, isLoading: graphLoading } = useQuery({
    queryKey: ['resource-connection-graph', organizationId, connId],
    queryFn: () => inventoryService.getConnectionGraph(organizationId!, connId!),
    enabled: Boolean(organizationId && connId),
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

  const tags = useMemo(() => extractTags(resource?.details), [resource?.details]);

  const scalarAttributes = useMemo(
    () =>
      Object.entries(resource?.details ?? {}).filter(
        ([k, val]) =>
          k !== 'tags' &&
          k !== 'Tags' &&
          val !== null &&
          val !== undefined &&
          val !== '' &&
          typeof val !== 'object',
      ),
    [resource?.details],
  );

  const connectionName = resource
    ? (connections.find((c) => c.id === resource.cloudConnectionId)?.connectionName ??
      resource.cloudConnectionId)
    : '';

  async function copyText(text: string, type: 'id' | 'json') {
    try {
      await navigator.clipboard.writeText(text);
      if (type === 'id') {
        setCopiedId(true);
        setTimeout(() => setCopiedId(false), 1600);
        showToast('Resource ID copied to clipboard.');
      } else {
        setCopiedJson(true);
        setTimeout(() => setCopiedJson(false), 1600);
        showToast('Metadata JSON copied to clipboard.');
      }
    } catch {
      showToast('Clipboard access unavailable in this browser.', 'warning');
    }
  }

  if (!organizationId || !selectedInspectorResourceId) {
    return (
      <div className="p-4 flex flex-col h-full">
        <div className="flex items-center justify-between pb-3 border-b border-hairline">
          <span className="font-mono text-[10px] uppercase tracking-wider text-ink-muted">
            Resource Inspector
          </span>
          <button
            type="button"
            onClick={() => setInspectorOpen(false)}
            aria-label="Collapse inspector"
            className="w-6 h-6 rounded hover:bg-subtle flex items-center justify-center text-ink-muted cursor-pointer"
          >
            <X className="w-3.5 h-3.5" />
          </button>
        </div>
        <div className="flex-1 flex flex-col items-center justify-center text-center px-3 space-y-2.5">
          <div className="w-9 h-9 rounded-lg bg-canvas border border-hairline flex items-center justify-center text-ink-muted">
            <Boxes className="w-4 h-4" />
          </div>
          <div className="text-xs font-semibold text-ink">No resource selected</div>
          <p className="text-[11px] text-ink-muted leading-relaxed">
            Select any asset in the Resource Explorer, Inventory table, or Topology graph to inspect
            attributes, tags, relationships, and raw metadata.
          </p>
        </div>
      </div>
    );
  }

  return (
    <div className="flex flex-col h-full min-h-0">
      {/* Header */}
      <div className="p-4 border-b border-hairline shrink-0">
        <div className="flex items-center justify-between mb-1.5 gap-2">
          <span className="font-mono text-[10px] uppercase tracking-wider text-ink-muted">
            Resource Inspector
          </span>
          <div className="flex items-center gap-1">
            {resource && (
              <Badge variant={lifecycleBadge(resource.lifecycleStatus)} dot>
                {resource.lifecycleStatus}
              </Badge>
            )}
            <button
              type="button"
              onClick={() => setSelectedInspectorResourceId(null)}
              aria-label="Clear selected resource"
              title="Clear selection"
              className="w-6 h-6 rounded hover:bg-subtle flex items-center justify-center text-ink-muted hover:text-ink cursor-pointer"
            >
              <X className="w-3.5 h-3.5" />
            </button>
          </div>
        </div>

        {isLoading ? (
          <Skeleton className="h-5 w-44 mt-1" />
        ) : resource ? (
          <>
            <div
              className="font-display text-sm font-bold text-ink truncate"
              title={resource.resourceName ?? resource.externalResourceId}
            >
              {resource.resourceName || resource.externalResourceId}
            </div>
            <div className="flex flex-wrap items-center gap-1.5 mt-1.5 font-mono text-[10px]">
              <Badge variant="accent">{resource.resourceType}</Badge>
              {resource.status && <Badge variant="neutral">{resource.status}</Badge>}
              <span className="px-1.5 py-0.5 rounded bg-subtle border border-hairline text-ink-muted">
                {resource.provider} · {resource.region}
              </span>
            </div>
          </>
        ) : null}
      </div>

      {/* Scrollable Body */}
      <div className="flex-1 overflow-y-auto custom-scroll p-4 space-y-4">
        {isLoading ? (
          <div className="space-y-3">
            <Skeleton className="h-16 w-full" />
            <Skeleton className="h-24 w-full" />
            <Skeleton className="h-28 w-full" />
          </div>
        ) : isError || !resource ? (
          <div className="rounded-lg bg-danger-bg border border-danger-border p-3 space-y-2 text-center">
            <div className="flex items-center justify-center gap-1.5 text-xs text-danger">
              <AlertCircle className="w-3.5 h-3.5 shrink-0" />
              <span>
                {(error as unknown as NormalizedApiError | null)?.message ??
                  'Unable to load resource details.'}
              </span>
            </div>
            <button
              type="button"
              onClick={() => void refetch()}
              className="inline-flex items-center gap-1 px-2.5 py-1 rounded bg-surface border border-hairline text-[11px] text-ink cursor-pointer"
            >
              <RefreshCw className="w-3 h-3" />
              <span>Retry</span>
            </button>
          </div>
        ) : (
          <>
            {/* External ID & Copy */}
            <div className="p-2.5 rounded-lg bg-canvas border border-hairline space-y-1.5">
              <div className="flex items-center justify-between">
                <span className="text-[10px] text-ink-muted">Cloud Resource ID</span>
                <button
                  type="button"
                  onClick={() => void copyText(resource.externalResourceId, 'id')}
                  aria-label="Copy resource ID"
                  className="inline-flex items-center gap-1 text-[10px] font-mono text-ink-body hover:text-ink cursor-pointer"
                >
                  {copiedId ? (
                    <>
                      <Check className="w-3 h-3 text-success" />
                      <span>Copied</span>
                    </>
                  ) : (
                    <>
                      <Copy className="w-3 h-3" />
                      <span>Copy</span>
                    </>
                  )}
                </button>
              </div>
              <div className="font-mono text-[10.5px] text-ink break-all">
                {resource.externalResourceId}
              </div>
            </div>

            {/* Scope & Timestamps */}
            <div className="rounded-lg bg-canvas border border-hairline p-3 space-y-2 font-mono text-[10.5px]">
              <div className="flex items-center justify-between gap-2">
                <span className="text-ink-muted shrink-0">Connection</span>
                <span className="text-ink font-medium truncate" title={connectionName}>
                  {connectionName}
                </span>
              </div>
              <div className="flex items-center justify-between gap-2">
                <span className="text-ink-muted">Last Seen</span>
                <span className="text-ink">{formatDateTime(resource.lastSeenAt)}</span>
              </div>
              <div className="flex items-center justify-between gap-2">
                <span className="text-ink-muted">Last Sync</span>
                <span className="text-ink">{formatDateTime(resource.lastSuccessfulSyncAt)}</span>
              </div>
              <div className="flex items-center justify-between gap-2">
                <span className="text-ink-muted">Created</span>
                <span className="text-ink">{formatDateTime(resource.createdAt)}</span>
              </div>
            </div>

            {/* Resource Risk Intelligence */}
            <ResourceRiskIntelligence
              key={`${organizationId}-${resource.id}`}
              resourceId={resource.id}
              cloudConnectionId={resource.cloudConnectionId}
              findings={resourceRiskQuery.data?.findings}
              openTotalCount={resourceRiskQuery.data?.openTotalCount}
              acknowledgedTotalCount={resourceRiskQuery.data?.acknowledgedTotalCount}
              isPartial={resourceRiskQuery.data?.isPartial}
              isLoading={resourceRiskQuery.isLoading}
              isError={resourceRiskQuery.isError}
              error={resourceRiskQuery.error}
              onRetry={() => void resourceRiskQuery.refetch()}
              onInspectFinding={(findingId) => setSelectedFindingId(findingId)}
            />

            {/* AWS Properties */}
            <div className="space-y-1.5">
              <div className="font-mono text-[10px] uppercase tracking-wider text-ink-muted">
                AWS Attributes
              </div>
              {scalarAttributes.length === 0 ? (
                <div className="rounded-lg bg-canvas border border-hairline p-2.5 font-mono text-[10.5px] text-ink-muted">
                  No scalar attributes recorded.
                </div>
              ) : (
                <div className="space-y-1.5">
                  {scalarAttributes.map(([key, val]) => (
                    <div
                      key={key}
                      className="p-2 rounded bg-canvas border border-hairline font-mono text-[10px]"
                    >
                      <div className="text-ink-muted truncate">{key}</div>
                      <div className="text-ink font-medium break-all mt-0.5">{String(val)}</div>
                    </div>
                  ))}
                </div>
              )}
            </div>

            {/* Tags */}
            <div className="space-y-1.5">
              <div className="font-mono text-[10px] uppercase tracking-wider text-ink-muted flex items-center gap-1">
                <Tag className="w-3 h-3" />
                <span>Tags</span>
              </div>
              {tags.length === 0 ? (
                <div className="rounded-lg bg-canvas border border-hairline p-2.5 font-mono text-[10.5px] text-ink-muted">
                  No tags recorded for this resource.
                </div>
              ) : (
                <div className="flex flex-wrap gap-1.5">
                  {tags.map(([k, v]) => (
                    <span
                      key={`${k}-${v}`}
                      className="px-2 py-0.5 rounded bg-canvas border border-hairline font-mono text-[10px] text-ink"
                    >
                      <span className="text-ink-muted">{k}:</span> {v}
                    </span>
                  ))}
                </div>
              )}
            </div>

            {/* Graph Relationships */}
            <div className="space-y-1.5">
              <div className="flex items-center justify-between">
                <span className="font-mono text-[10px] uppercase tracking-wider text-ink-muted flex items-center gap-1">
                  <Network className="w-3 h-3" />
                  <span>Graph Relationships</span>
                </span>
                <Link
                  to={`/app/topology?resourceId=${encodeURIComponent(resource.id)}&cloudConnectionId=${encodeURIComponent(resource.cloudConnectionId)}`}
                  className="font-mono text-[10px] text-workspace hover:underline"
                >
                  View in Topology &rarr;
                </Link>
              </div>
              {graphLoading ? (
                <Skeleton className="h-14 w-full" />
              ) : relatedEdges.length === 0 ? (
                <div className="rounded-lg bg-canvas border border-hairline p-2.5 font-mono text-[10.5px] text-ink-muted">
                  No active graph edges recorded.
                </div>
              ) : (
                <div className="space-y-1.5">
                  {relatedEdges.map((edge) => (
                    <button
                      key={edge.id}
                      type="button"
                      onClick={() => setSelectedInspectorResourceId(edge.peerId)}
                      className="w-full text-left rounded-lg bg-canvas border border-hairline hover:border-hairline-strong px-2.5 py-2 space-y-1 transition-colors cursor-pointer"
                    >
                      <div className="flex items-center justify-between gap-1.5">
                        <Badge variant="neutral">{edge.relationshipType}</Badge>
                        <span className="font-mono text-[9.5px] text-ink-muted">{edge.peerType}</span>
                      </div>
                      <div className="font-mono text-[10.5px] text-ink truncate">
                        {edge.direction === 'outgoing' ? '→ ' : '← '}
                        {edge.peerLabel}
                      </div>
                    </button>
                  ))}
                </div>
              )}
            </div>

            {/* Raw JSON Metadata */}
            <div className="space-y-1.5">
              <div className="flex items-center justify-between">
                <button
                  type="button"
                  onClick={() => setJsonExpanded((prev) => !prev)}
                  aria-expanded={jsonExpanded}
                  aria-controls="inspector-raw-json"
                  className="font-mono text-[10px] uppercase tracking-wider text-ink-muted hover:text-ink inline-flex items-center gap-1 cursor-pointer"
                >
                  {jsonExpanded ? (
                    <ChevronDown className="w-3 h-3" />
                  ) : (
                    <ChevronRight className="w-3 h-3" />
                  )}
                  <span>Raw Metadata (JSON)</span>
                </button>
                <button
                  type="button"
                  onClick={() => void copyText(formattedJsonString, 'json')}
                  aria-label="Copy JSON metadata"
                  className="inline-flex items-center gap-1 text-[10px] font-mono text-ink-body hover:text-ink cursor-pointer"
                >
                  {copiedJson ? (
                    <>
                      <Check className="w-3 h-3 text-success" />
                      <span>Copied</span>
                    </>
                  ) : (
                    <>
                      <Copy className="w-3 h-3" />
                      <span>Copy JSON</span>
                    </>
                  )}
                </button>
              </div>
              {jsonExpanded && (
                <div
                  id="inspector-raw-json"
                  role="region"
                  aria-label="Raw metadata JSON"
                  data-testid="raw-metadata-json"
                  className="rounded-lg bg-canvas border border-hairline p-2.5 font-mono text-[10.5px] leading-4.5 overflow-x-auto custom-scroll max-h-60"
                >
                  {formattedJsonLines.map((line, idx) => renderJsonLine(line, idx))}
                </div>
              )}
            </div>
          </>
        )}
      </div>

      <InsightFindingDrawer
        open={Boolean(selectedFindingId)}
        organizationId={organizationId}
        organizationName={null}
        findingId={selectedFindingId}
        connectionsById={connectionsById}
        canManageFindings={canManageCloud}
        isMemberOnly={isMemberOnly}
        onClose={() => setSelectedFindingId(null)}
        onViewResource={(resId, cId) => {
          setSelectedInspectorResourceId(resId);
          setSelectedFindingId(null);
          navigate(`/app/resources?cloudConnectionId=${encodeURIComponent(cId)}`);
        }}
      />
    </div>
  );
}
