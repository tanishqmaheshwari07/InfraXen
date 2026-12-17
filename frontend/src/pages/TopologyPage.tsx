import { useCallback, useEffect, useMemo, useRef, useState, type FormEvent } from 'react';
import { useQuery } from '@tanstack/react-query';
import {
  Background,
  BackgroundVariant,
  MarkerType,
  MiniMap,
  ReactFlow,
  ReactFlowProvider,
  useEdgesState,
  useNodesState,
  useReactFlow,
  type Edge,
  type EdgeTypes,
  type Node,
  type NodeTypes,
} from '@xyflow/react';
import '@xyflow/react/dist/style.css';
import { motion } from 'framer-motion';
import {
  AlertCircle,
  AlertTriangle,
  CloudCog,
  FilterX,
  LocateFixed,
  Map as MapIcon,
  Maximize2,
  Network,
  Plus,
  RefreshCw,
  Search,
  ZoomIn,
  ZoomOut,
} from 'lucide-react';
import { Link, useSearchParams } from 'react-router-dom';
import { CloudRelationshipEdge } from '@/components/topology/CloudRelationshipEdge';
import { CloudResourceNode } from '@/components/topology/CloudResourceNode';
import {
  buildTopologyLayout,
  type CloudRelationshipEdgeData,
  type CloudResourceNodeData,
} from '@/components/topology/topologyLayout';
import {
  TOPOLOGY_RISK_SEVERITIES,
  buildNodeRiskMap,
  type NodeRiskSummary,
  type TopologyRiskOverlayState,
} from '@/components/topology/topologyRisk';
import { Badge, Button, Card, CardContent, Input, Skeleton, type BadgeVariant } from '@/components/ui';
import { useIsDesktopLg } from '@/hooks/useMediaQuery';
import { useTopologyRiskFindings } from '@/hooks/useTopologyRiskFindings';
import type { NormalizedApiError } from '@/lib/apiClient';
import { cn } from '@/lib/cn';
import {
  parseAllowedStringParam,
  parseEnumParam,
  syncUrlSearchParams,
} from '@/lib/filterParams';
import { cloudConnectionService } from '@/services/cloudConnectionService';
import { dashboardService } from '@/services/dashboardService';
import { SUPPORTED_RESOURCE_TYPES, type LifecycleStatus } from '@/services/inventoryService';
import { topologyService } from '@/services/topologyService';
import { useAuthStore } from '@/stores/authStore';
import { usePreferencesStore } from '@/stores/preferencesStore';
import { useUiStore } from '@/stores/uiStore';
import type { CloudFindingSeverity } from '@/types/findings';

const nodeTypes: NodeTypes = {
  cloudResource: CloudResourceNode,
};

const edgeTypes: EdgeTypes = {
  cloudRelationship: CloudRelationshipEdge,
};

const LIFECYCLE_FILTERS: LifecycleStatus[] = ['ACTIVE', 'STALE', 'DELETED'];
const UUID_REGEX = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

const SEVERITY_LEGEND_PILLS: Record<CloudFindingSeverity, string> = {
  CRITICAL: 'badge-crimson font-semibold',
  HIGH: 'bg-orange-50 text-orange-700 border border-orange-200 font-semibold',
  MEDIUM: 'badge-amber',
  LOW: 'badge-neutral',
  INFO: 'bg-accent-soft text-workspace border border-blue-200',
};

function findingSeverityBadgeVariant(severity: CloudFindingSeverity): BadgeVariant {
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

function TopologyWorkspace() {
  const { activeOrganizationId } = useAuthStore();
  const defaultLifecycleFilter = usePreferencesStore((s) => s.defaultLifecycleFilter);
  const defaultMinimap = usePreferencesStore((s) => s.showTopologyMinimap);
  const isDesktopLg = useIsDesktopLg();
  const selectedInspectorResourceId = useUiStore((s) => s.selectedInspectorResourceId);
  const selectResource = useUiStore((s) => s.selectResource);
  const { fitView, zoomIn, zoomOut, setCenter } = useReactFlow();

  const [searchParams, setSearchParams] = useSearchParams();
  const rawConnParam = searchParams.get('cloudConnectionId') ?? '';
  const rawLifecycleParam = searchParams.get('lifecycleStatus');
  const rawTypeParam = searchParams.get('resourceType');
  const rawRiskSeverityParam = searchParams.get('riskSeverity');
  const rawResourceIdParam = searchParams.get('resourceId');

  const lifecycleStatus = parseEnumParam(
    rawLifecycleParam,
    LIFECYCLE_FILTERS,
    defaultLifecycleFilter,
  );
  const resourceTypeFilter = parseAllowedStringParam(rawTypeParam, SUPPORTED_RESOURCE_TYPES);
  const riskSeverityFilter = parseAllowedStringParam(
    rawRiskSeverityParam,
    TOPOLOGY_RISK_SEVERITIES,
  ) as CloudFindingSeverity | '';
  const urlResourceId =
    rawResourceIdParam && UUID_REGEX.test(rawResourceIdParam.trim())
      ? rawResourceIdParam.trim()
      : '';

  const [searchQuery, setSearchQuery] = useState('');
  const [showMinimap, setShowMinimap] = useState(defaultMinimap);

  const [hoveredNodeId, setHoveredNodeId] = useState<string | null>(null);
  const [selectedNodeId, setSelectedNodeId] = useState<string | null>(null);
  const [selectedEdge, setSelectedEdge] = useState<Edge<CloudRelationshipEdgeData> | null>(null);
  const [dismissedMissingResourceId, setDismissedMissingResourceId] = useState<string | null>(null);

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
      !(LIFECYCLE_FILTERS as readonly string[]).includes(rawLifecycleParam.trim().toUpperCase())
    ) {
      syncUrlSearchParams(setSearchParams, { lifecycleStatus: null });
    }
  }, [rawLifecycleParam, setSearchParams]);

  useEffect(() => {
    if (rawResourceIdParam && !urlResourceId) {
      syncUrlSearchParams(setSearchParams, { resourceId: null });
    }
  }, [rawResourceIdParam, urlResourceId, setSearchParams]);

  const prevOrgIdRef = useRef<string | null>(orgId);
  useEffect(() => {
    const prev = prevOrgIdRef.current;
    prevOrgIdRef.current = orgId;
    if (prev && orgId && prev !== orgId) {
      setSelectedNodeId(null);
      setSelectedEdge(null);
      setDismissedMissingResourceId(null);
      useUiStore.getState().setSelectedInspectorResourceId(null);
      syncUrlSearchParams(setSearchParams, {
        cloudConnectionId: null,
        resourceType: null,
        riskSeverity: null,
        resourceId: null,
      });
    }
  }, [orgId, setSearchParams]);

  const connectionsReadyForQuery =
    Boolean(orgId) && (!rawConnParam || (connsFetched && !connsLoading));

  const graphQuery = useQuery({
    queryKey: ['resource-graph', orgId, connectionId || 'ALL', lifecycleStatus],
    queryFn: () =>
      topologyService.getResourceGraph(orgId!, {
        cloudConnectionId: connectionId || undefined,
        lifecycleStatus,
        limit: 500,
      }),
    enabled: connectionsReadyForQuery,
  });

  const riskQuery = useTopologyRiskFindings(
    orgId,
    connectionId || null,
    connectionsReadyForQuery,
  );

  const riskOverlayState: TopologyRiskOverlayState =
    riskQuery.isLoading || (Boolean(rawConnParam) && (!connsFetched || connsLoading))
      ? 'loading'
      : riskQuery.isError
        ? 'unavailable'
        : 'ready';

  const nodeRiskMap = useMemo<Map<string, NodeRiskSummary>>(() => {
    if (riskOverlayState !== 'ready') {
      return new Map<string, NodeRiskSummary>();
    }
    return buildNodeRiskMap(riskQuery.data?.findings ?? []);
  }, [riskOverlayState, riskQuery.data]);

  const rawGraph = graphQuery.data;

  // Apply resourceType + search filters cleanly without mutating backend graph data
  const filteredGraph = useMemo(() => {
    if (!rawGraph) return { nodes: [], edges: [] };
    const q = searchQuery.trim().toLowerCase();

    const filteredNodes = rawGraph.nodes.filter((node) => {
      const matchesType = !resourceTypeFilter || node.resourceType === resourceTypeFilter;
      const matchesSearch =
        !q ||
        node.label.toLowerCase().includes(q) ||
        node.externalResourceId.toLowerCase().includes(q) ||
        node.resourceType.toLowerCase().includes(q);
      return matchesType && matchesSearch;
    });

    const visibleIds = new Set(filteredNodes.map((n) => n.id));
    const filteredEdges = rawGraph.edges.filter(
      (e) => visibleIds.has(e.sourceResourceId) && visibleIds.has(e.targetResourceId),
    );

    return { nodes: filteredNodes, edges: filteredEdges };
  }, [rawGraph, resourceTypeFilter, searchQuery]);

  const baseLayout = useMemo(
    () => buildTopologyLayout(filteredGraph.nodes, filteredGraph.edges),
    [filteredGraph.nodes, filteredGraph.edges],
  );

  const [nodes, setNodes, onNodesChange] = useNodesState<Node<CloudResourceNodeData>>(
    baseLayout.flowNodes,
  );
  const [edges, setEdges, onEdgesChange] = useEdgesState<Edge<CloudRelationshipEdgeData>>(
    baseLayout.flowEdges,
  );

  const flowContainerRef = useRef<HTMLDivElement | null>(null);
  const setCenterRef = useRef(setCenter);
  setCenterRef.current = setCenter;
  const selectResourceRef = useRef(selectResource);
  selectResourceRef.current = selectResource;

  useEffect(() => {
    setNodes(baseLayout.flowNodes);
    setEdges(baseLayout.flowEdges);
    setSelectedEdge(null);

    const scheduleViewportAction = (runViewportAction: () => void) => {
      let disposed = false;
      let executed = false;
      let observer: ResizeObserver | null = null;

      const executeIfVisible = () => {
        if (disposed || executed) return false;
        const el = flowContainerRef.current;
        if (!el || el.clientWidth <= 0 || el.clientHeight <= 0) {
          return false;
        }
        executed = true;
        observer?.disconnect();
        observer = null;
        runViewportAction();
        return true;
      };

      const timer = setTimeout(() => {
        if (executeIfVisible() || disposed) {
          return;
        }
        const el = flowContainerRef.current;
        if (el && typeof ResizeObserver === 'function') {
          observer = new ResizeObserver(() => {
            executeIfVisible();
          });
          observer.observe(el);
        }
      }, 40);

      return () => {
        disposed = true;
        clearTimeout(timer);
        observer?.disconnect();
        observer = null;
      };
    };

    if (urlResourceId) {
      const target = baseLayout.flowNodes.find((n) => n.id === urlResourceId);
      if (target) {
        setSelectedNodeId(target.id);
        selectResourceRef.current(target.id, isDesktopLg);
        return scheduleViewportAction(() => {
          void setCenterRef.current(target.position.x + 120, target.position.y + 40, {
            zoom: 1.05,
            duration: 320,
          });
        });
      }
      setSelectedNodeId(null);
    } else {
      setSelectedNodeId(null);
    }

    if (baseLayout.flowNodes.length > 0) {
      return scheduleViewportAction(() => {
        void fitView({ padding: 0.18, duration: 280 });
      });
    }
  }, [baseLayout, urlResourceId, setNodes, setEdges, fitView, isDesktopLg]);

  // Adjacency highlighting on hover or selection without recreating layout positions
  const focusId = hoveredNodeId ?? selectedNodeId ?? selectedInspectorResourceId;
  const adjacency = useMemo(() => {
    if (!focusId) return null;
    const connectedNodes = new Set<string>([focusId]);
    const connectedEdges = new Set<string>();
    for (const edge of baseLayout.flowEdges) {
      if (edge.source === focusId || edge.target === focusId) {
        connectedEdges.add(edge.id);
        connectedNodes.add(edge.source);
        connectedNodes.add(edge.target);
      }
    }
    return { connectedNodes, connectedEdges };
  }, [focusId, baseLayout.flowEdges]);

  useEffect(() => {
    setNodes((prev) =>
      prev.map((node) => {
        const riskSummary = nodeRiskMap.get(node.id);
        const isHighlighted = adjacency
          ? adjacency.connectedNodes.has(node.id)
          : Boolean(riskSeverityFilter && riskSummary?.highestSeverity === riskSeverityFilter);
        const isDimmed = adjacency
          ? !adjacency.connectedNodes.has(node.id)
          : Boolean(riskSeverityFilter && riskSummary?.highestSeverity !== riskSeverityFilter);
        if (
          node.data.isHighlighted === isHighlighted &&
          node.data.isDimmed === isDimmed &&
          node.data.riskSummary === riskSummary &&
          node.data.riskState === riskOverlayState
        ) {
          return node;
        }
        return {
          ...node,
          data: {
            ...node.data,
            isHighlighted,
            isDimmed,
            riskSummary,
            riskState: riskOverlayState,
          },
        };
      }),
    );

    setEdges((prev) =>
      prev.map((edge) => {
        const isHighlighted = adjacency ? adjacency.connectedEdges.has(edge.id) : false;
        const isDimmed = adjacency ? !adjacency.connectedEdges.has(edge.id) : false;
        if (
          edge.data?.isHighlighted === isHighlighted &&
          edge.data?.isDimmed === isDimmed
        ) {
          return edge;
        }
        return {
          ...edge,
          markerEnd: {
            type: MarkerType.ArrowClosed,
            width: 14,
            height: 14,
            color: isHighlighted ? '#2563EB' : '#94A3B8',
          },
          data: {
            relationshipType: edge.data?.relationshipType ?? 'RELATED_TO',
            metadata: edge.data?.metadata ?? {},
            isHighlighted,
            isDimmed,
          },
        };
      }),
    );
  }, [adjacency, nodeRiskMap, riskOverlayState, riskSeverityFilter, setNodes, setEdges]);

  const handleNodeClick = useCallback(
    (_: unknown, node: Node<CloudResourceNodeData>) => {
      setSelectedNodeId(node.id);
      setSelectedEdge(null);
      selectResource(node.id, isDesktopLg);
      syncUrlSearchParams(setSearchParams, { resourceId: node.id });
    },
    [selectResource, isDesktopLg, setSearchParams],
  );

  const handleEdgeClick = useCallback((_: unknown, edge: Edge<CloudRelationshipEdgeData>) => {
    setSelectedEdge(edge);
    setSelectedNodeId(null);
  }, []);

  const handlePaneClick = useCallback(() => {
    setSelectedNodeId(null);
    setSelectedEdge(null);
    if (urlResourceId) {
      syncUrlSearchParams(setSearchParams, { resourceId: null });
    }
  }, [urlResourceId, setSearchParams]);

  function focusFirstSearchMatch(event: FormEvent) {
    event.preventDefault();
    if (nodes.length === 0) return;
    const target = nodes[0];
    setSelectedNodeId(target.id);
    selectResource(target.id, isDesktopLg);
    void setCenter(target.position.x + 120, target.position.y + 40, {
      zoom: 1.05,
      duration: 320,
    });
  }

  function clearFilters() {
    setSearchQuery('');
    syncUrlSearchParams(setSearchParams, {
      cloudConnectionId: null,
      resourceType: null,
      lifecycleStatus: null,
      riskSeverity: null,
      resourceId: null,
    });
  }

  const missingRequestedResource =
    Boolean(urlResourceId) &&
    Boolean(rawGraph) &&
    !graphQuery.isLoading &&
    dismissedMissingResourceId !== urlResourceId &&
    !filteredGraph.nodes.some((n) => n.id === urlResourceId);

  const riskCountsBySeverity = useMemo(() => {
    const counts: Record<CloudFindingSeverity, number> = {
      CRITICAL: 0,
      HIGH: 0,
      MEDIUM: 0,
      LOW: 0,
      INFO: 0,
    };
    for (const node of filteredGraph.nodes) {
      const summary = nodeRiskMap.get(node.id);
      if (summary) {
        counts[summary.highestSeverity]++;
      }
    }
    return counts;
  }, [filteredGraph.nodes, nodeRiskMap]);

  const selectedNodeRisk = useMemo(() => {
    if (!selectedNodeId) return null;
    return nodeRiskMap.get(selectedNodeId) ?? null;
  }, [selectedNodeId, nodeRiskMap]);

  const selectedNodeData = useMemo(() => {
    if (!selectedNodeId) return null;
    return (rawGraph?.nodes ?? []).find((n) => n.id === selectedNodeId) ?? null;
  }, [selectedNodeId, rawGraph?.nodes]);

  const hasClientFilter = Boolean(resourceTypeFilter || searchQuery.trim());
  const availableTypes = useMemo(() => {
    const keys = Object.keys(rawGraph?.countsByResourceType ?? {});
    const merged = new Set<string>([...SUPPORTED_RESOURCE_TYPES, ...keys]);
    return Array.from(merged);
  }, [rawGraph?.countsByResourceType]);

  const nodeLabelById = useMemo(() => {
    const map = new Map<string, string>();
    (rawGraph?.nodes ?? []).forEach((n) => map.set(n.id, n.label || n.externalResourceId));
    return map;
  }, [rawGraph?.nodes]);

  const hoveredNodeData = useMemo(() => {
    if (!hoveredNodeId) return null;
    return (rawGraph?.nodes ?? []).find((n) => n.id === hoveredNodeId) ?? null;
  }, [hoveredNodeId, rawGraph?.nodes]);

  return (
    <motion.div
      initial={{ opacity: 0, y: 8 }}
      animate={{ opacity: 1, y: 0 }}
      transition={{ duration: 0.25, ease: [0.22, 1, 0.36, 1] }}
      className="max-w-7xl mx-auto space-y-4"
    >
      {/* Header */}
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4">
        <div>
          <h2 className="font-display text-2xl font-bold tracking-[-0.025em] text-ink">
            Infrastructure Topology
          </h2>
          <p className="text-sm text-ink-secondary mt-0.5">
            Interactive dependency graph across discovered AWS compute, network, and storage
            resources
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          {rawGraph && (
            <div className="flex items-center gap-2 mr-1">
              <Badge variant="neutral">Nodes: {filteredGraph.nodes.length}</Badge>
              <Badge variant="accent">Relationships: {filteredGraph.edges.length}</Badge>
              <Badge variant="neutral">{rawGraph.lifecycleFilter}</Badge>
            </div>
          )}
          {orgId && (
            <Button
              variant="secondary"
              size="sm"
              loading={graphQuery.isFetching || riskQuery.isFetching}
              onClick={() => {
                void graphQuery.refetch();
                void riskQuery.refetch();
              }}
              leftIcon={<RefreshCw className="w-3.5 h-3.5" />}
            >
              Refresh Graph
            </Button>
          )}
        </div>
      </div>

      {/* Controls Toolbar */}
      <Card>
        <CardContent className="p-3.5 flex flex-col xl:flex-row xl:items-center justify-between gap-3">
          <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-2.5 flex-1">
            <form onSubmit={focusFirstSearchMatch} className="flex gap-1.5">
              <Input
                value={searchQuery}
                onChange={(e) => setSearchQuery(e.target.value)}
                placeholder="Search node & press Enter..."
                leftIcon={<Search className="w-3.5 h-3.5" />}
              />
              {searchQuery.trim() && nodes.length > 0 && (
                <Button
                  type="submit"
                  variant="secondary"
                  size="sm"
                  title="Focus first matching node"
                  aria-label="Focus first matching node"
                  className="h-9 px-2.5 shrink-0"
                >
                  <LocateFixed className="w-3.5 h-3.5" />
                </Button>
              )}
            </form>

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
              aria-label="Filter by resource type"
              value={resourceTypeFilter}
              onChange={(e) =>
                syncUrlSearchParams(setSearchParams, { resourceType: e.target.value || null })
              }
              className="h-9 rounded-lg bg-surface border border-border px-3 text-xs text-ink outline-none focus:border-accent"
            >
              <option value="">All Resource Types</option>
              {availableTypes.map((type) => (
                <option key={type} value={type}>
                  {type}
                </option>
              ))}
            </select>

            <div className="flex items-center gap-1 bg-canvas border border-border rounded-lg p-1 h-9">
              {LIFECYCLE_FILTERS.map((status) => (
                <button
                  key={status}
                  type="button"
                  onClick={() => syncUrlSearchParams(setSearchParams, { lifecycleStatus: status })}
                  className={cn(
                    'flex-1 h-full rounded-md font-mono text-[10.5px] font-medium transition-colors cursor-pointer',
                    lifecycleStatus === status
                      ? 'bg-accent text-white'
                      : 'text-ink-secondary hover:text-ink',
                  )}
                >
                  {status}
                </button>
              ))}
            </div>
          </div>

          <div className="flex flex-wrap items-center gap-1.5 shrink-0">
            <Button
              variant="secondary"
              size="sm"
              onClick={() => void zoomIn({ duration: 200 })}
              title="Zoom in"
              aria-label="Zoom in"
            >
              <ZoomIn className="w-3.5 h-3.5" />
            </Button>
            <Button
              variant="secondary"
              size="sm"
              onClick={() => void zoomOut({ duration: 200 })}
              title="Zoom out"
              aria-label="Zoom out"
            >
              <ZoomOut className="w-3.5 h-3.5" />
            </Button>
            <Button
              variant="secondary"
              size="sm"
              onClick={() => void fitView({ padding: 0.18, duration: 250 })}
              leftIcon={<Maximize2 className="w-3.5 h-3.5" />}
            >
              Fit
            </Button>
            <Button
              variant={showMinimap ? 'primary' : 'secondary'}
              size="sm"
              aria-pressed={showMinimap}
              onClick={() => setShowMinimap((prev) => !prev)}
              leftIcon={<MapIcon className="w-3.5 h-3.5" />}
            >
              Minimap
            </Button>
          </div>
        </CardContent>
      </Card>

      {/* Risk Legend & Severity Filter */}
      {orgId && (
        <div
          aria-label="Topology risk legend and filter"
          className="rounded-xl bg-surface border border-border px-4 py-2.5 flex flex-wrap items-center justify-between gap-3 surface-card"
        >
          <div className="flex flex-wrap items-center gap-2">
            <span className="font-mono text-[11px] uppercase tracking-wider text-ink-secondary">
              Risk Overlay:
            </span>
            {TOPOLOGY_RISK_SEVERITIES.map((sev) => {
              const active = riskSeverityFilter === sev;
              const count = riskCountsBySeverity[sev];
              return (
                <button
                  key={sev}
                  type="button"
                  aria-pressed={active}
                  onClick={() =>
                    syncUrlSearchParams(setSearchParams, {
                      riskSeverity: active ? null : sev,
                    })
                  }
                  className={cn(
                    'inline-flex items-center gap-1.5 px-2.5 py-0.5 rounded-md font-mono text-[10.5px] leading-4 transition-all cursor-pointer',
                    SEVERITY_LEGEND_PILLS[sev],
                    active && 'ring-2 ring-workspace/40',
                  )}
                >
                  <span>{sev}</span>
                  <span className="tabular-nums opacity-80">({count})</span>
                </button>
              );
            })}
            {riskSeverityFilter && (
              <Button
                size="sm"
                variant="ghost"
                onClick={() => syncUrlSearchParams(setSearchParams, { riskSeverity: null })}
              >
                Show All
              </Button>
            )}
          </div>

          <div className="flex items-center gap-2 text-xs">
            {riskOverlayState === 'loading' && (
              <span className="font-mono text-[11px] text-ink-secondary">
                Loading risk data...
              </span>
            )}
            {riskOverlayState === 'unavailable' && (
              <div className="flex items-center gap-2">
                <span className="font-mono text-[11px] text-danger">
                  Risk data unavailable
                </span>
                <Button
                  size="sm"
                  variant="secondary"
                  onClick={() => void riskQuery.refetch()}
                >
                  Retry Risk
                </Button>
              </div>
            )}
            {riskOverlayState === 'ready' && (
              riskQuery.data?.isPartial ? (
                <Badge variant="warning" dot>
                  Partial risk data ({riskQuery.data.loadedCount} of {riskQuery.data.totalCount} active findings)
                </Badge>
              ) : (
                <span className="font-mono text-[11px] text-ink-secondary">
                  Neutral nodes have 0 active findings
                </span>
              )
            )}
          </div>
        </div>
      )}

      {/* Missing Target Resource Notice */}
      {missingRequestedResource && (
        <div
          role="status"
          className="rounded-xl bg-warning-bg border border-warning-border px-4 py-2.5 text-xs text-warning flex items-center justify-between gap-3"
        >
          <div className="flex items-center gap-2">
            <AlertTriangle className="w-4 h-4 shrink-0" />
            <span>
              Requested resource <span className="font-mono font-semibold">{urlResourceId}</span> is
              not present in the current topology scope (check lifecycle status, connection, or
              resource type filters).
            </span>
          </div>
          <div className="flex items-center gap-2 shrink-0">
            <Button
              size="sm"
              variant="ghost"
              onClick={() => {
                setDismissedMissingResourceId(urlResourceId);
                syncUrlSearchParams(setSearchParams, { resourceId: null });
              }}
            >
              Dismiss
            </Button>
          </div>
        </div>
      )}

      {/* Truncation Warning */}
      {rawGraph?.truncated && (
        <div
          role="status"
          className="rounded-xl bg-warning-bg border border-warning-border px-4 py-2.5 text-xs text-warning flex items-center gap-2.5"
        >
          <AlertTriangle className="w-4 h-4 shrink-0" />
          <span>
            Graph output reached the backend limit of 500 nodes and was truncated. Filter by a
            specific cloud connection to view its complete topology.
          </span>
        </div>
      )}

      {/* Main Graph Viewport / States */}
      {!orgId ? (
        <Card>
          <CardContent className="py-14 text-center space-y-2">
            <Network className="w-7 h-7 text-ink-muted mx-auto" />
            <h3 className="font-display text-base font-semibold text-ink">
              No organization selected
            </h3>
            <p className="text-xs text-ink-secondary max-w-md mx-auto">
              Select or create an organization in the top bar to view infrastructure topology.
            </p>
          </CardContent>
        </Card>
      ) : !connsLoading && connections.length === 0 ? (
        <Card>
          <CardContent className="py-14 text-center space-y-3">
            <CloudCog className="w-7 h-7 text-ink-muted mx-auto" />
            <h3 className="font-display text-base font-semibold text-ink">
              Connect an AWS account first
            </h3>
            <p className="text-xs text-ink-secondary max-w-md mx-auto">
              Create and verify a cloud connection, then run discovery to generate your resource
              topology graph.
            </p>
            <Link to="/app/connections">
              <Button leftIcon={<Plus className="w-4 h-4" />}>Go to Cloud Connections</Button>
            </Link>
          </CardContent>
        </Card>
      ) : graphQuery.isLoading ? (
        <Card>
          <CardContent className="p-6 space-y-4">
            <Skeleton className="h-[460px] w-full rounded-xl" />
          </CardContent>
        </Card>
      ) : graphQuery.isError ? (
        <Card>
          <CardContent className="py-12 text-center space-y-3">
            <AlertCircle className="w-6 h-6 text-danger mx-auto" />
            <div className="text-sm font-medium text-ink">Failed to load topology graph</div>
            <p className="text-xs text-ink-secondary">
              {(graphQuery.error as unknown as NormalizedApiError | null)?.message ??
                'Unable to reach backend.'}
            </p>
            <Button
              variant="secondary"
              size="sm"
              onClick={() => void graphQuery.refetch()}
              leftIcon={<RefreshCw className="w-3.5 h-3.5" />}
            >
              Retry
            </Button>
          </CardContent>
        </Card>
      ) : (rawGraph?.nodeCount ?? 0) === 0 ? (
        <Card>
          <CardContent className="py-14 text-center space-y-3">
            <Network className="w-7 h-7 text-ink-muted mx-auto" />
            <h3 className="font-display text-base font-semibold text-ink">
              No {lifecycleStatus} resources in this graph
            </h3>
            <p className="text-xs text-ink-secondary max-w-md mx-auto">
              {lifecycleStatus === 'ACTIVE'
                ? 'Initiate AWS resource discovery from Cloud Connections to populate your live topology graph.'
                : `No resources currently have lifecycle status ${lifecycleStatus}.`}
            </p>
            <div className="flex items-center justify-center gap-2.5">
              {lifecycleStatus !== 'ACTIVE' && (
                <Button
                  variant="secondary"
                  size="sm"
                  onClick={() => syncUrlSearchParams(setSearchParams, { lifecycleStatus: 'ACTIVE' })}
                >
                  Show ACTIVE Graph
                </Button>
              )}
              <Link to="/app/connections">
                <Button size="sm">Discover Resources</Button>
              </Link>
            </div>
          </CardContent>
        </Card>
      ) : filteredGraph.nodes.length === 0 && hasClientFilter ? (
        <Card>
          <CardContent className="py-14 text-center space-y-3">
            <FilterX className="w-7 h-7 text-ink-muted mx-auto" />
            <h3 className="font-display text-base font-semibold text-ink">
              No nodes match your filters
            </h3>
            <p className="text-xs text-ink-secondary max-w-md mx-auto">
              Adjust your search term or resource type filter to view graph nodes.
            </p>
            <Button variant="secondary" size="sm" onClick={clearFilters}>
              Clear Filters
            </Button>
          </CardContent>
        </Card>
      ) : (
        <Card className="overflow-hidden relative">
          <div ref={flowContainerRef} className="h-[600px] w-full bg-canvas relative">
            <ReactFlow
              nodes={nodes}
              edges={edges}
              nodeTypes={nodeTypes}
              edgeTypes={edgeTypes}
              onNodesChange={onNodesChange}
              onEdgesChange={onEdgesChange}
              onNodeClick={handleNodeClick}
              onNodeMouseEnter={(_, node) => setHoveredNodeId(node.id)}
              onNodeMouseLeave={() => setHoveredNodeId(null)}
              onEdgeClick={handleEdgeClick}
              onPaneClick={handlePaneClick}
              fitView
              minZoom={0.2}
              maxZoom={1.8}
              proOptions={{ hideAttribution: true }}
            >
              <Background variant={BackgroundVariant.Dots} gap={20} size={1} color="#D6D4D0" />
              {showMinimap && (
                <MiniMap
                  pannable
                  zoomable
                  nodeColor="#CBD5E1"
                  nodeStrokeColor="#2563EB"
                  maskColor="rgba(244, 243, 241, 0.72)"
                  className="!bg-surface !border !border-border !rounded-lg"
                />
              )}
            </ReactFlow>

            {/* Selected Node Risk Details */}
            {selectedNodeData && selectedNodeRisk && (
              <div
                aria-label="Selected resource risk details"
                className="absolute bottom-4 left-4 z-20 w-[340px] max-w-[calc(100%-2rem)] rounded-xl bg-surface border border-border float-card p-3.5 space-y-2.5"
              >
                <div className="flex items-start justify-between gap-2">
                  <div className="min-w-0">
                    <div className="font-mono text-[10px] uppercase tracking-wider text-ink-secondary">
                      Resource Risk Details
                    </div>
                    <div className="font-display text-xs font-semibold text-ink truncate">
                      {selectedNodeData.label || selectedNodeData.externalResourceId}
                    </div>
                  </div>
                  <div className="flex items-center gap-1.5 shrink-0">
                    <Badge variant={findingSeverityBadgeVariant(selectedNodeRisk.highestSeverity)}>
                      {selectedNodeRisk.highestSeverity}
                    </Badge>
                    <button
                      type="button"
                      onClick={() => setSelectedNodeId(null)}
                      className="text-xs text-ink-secondary hover:text-ink cursor-pointer"
                    >
                      Dismiss
                    </button>
                  </div>
                </div>

                <div className="space-y-1.5 max-h-44 overflow-y-auto custom-scroll pr-1">
                  {selectedNodeRisk.findings.map((finding) => (
                    <div
                      key={finding.id}
                      className="rounded-lg bg-canvas border border-hairline px-2.5 py-2 space-y-1"
                    >
                      <div className="flex items-center justify-between gap-1.5">
                        <Badge variant={findingSeverityBadgeVariant(finding.severity)} dot>
                          {finding.severity}
                        </Badge>
                        <Badge variant={finding.status === 'OPEN' ? 'warning' : 'accent'}>
                          {finding.status}
                        </Badge>
                      </div>
                      <div className="text-[11.5px] font-medium text-ink leading-snug">
                        {finding.title}
                      </div>
                      <div className="text-[10.5px] text-ink-secondary line-clamp-2">
                        {finding.description}
                      </div>
                    </div>
                  ))}
                </div>

                <div className="pt-1 border-t border-border flex items-center justify-between">
                  <span className="font-mono text-[10.5px] text-ink-secondary">
                    {selectedNodeRisk.activeFindingCount} active{' '}
                    {selectedNodeRisk.activeFindingCount === 1 ? 'finding' : 'findings'}
                  </span>
                  <Link
                    to={`/app/insights?resourceId=${encodeURIComponent(selectedNodeData.id)}${
                      connectionId ? `&cloudConnectionId=${encodeURIComponent(connectionId)}` : ''
                    }`}
                    className="font-mono text-[11px] font-medium text-accent hover:underline"
                  >
                    Inspect in Insights →
                  </Link>
                </div>
              </div>
            )}

            {/* Selected Edge Inspector Pill */}
            {selectedEdge && (
              <div className="absolute bottom-4 left-4 z-20 max-w-md rounded-xl bg-surface border border-border float-card p-3.5 space-y-1.5">
                <div className="flex items-center justify-between gap-3">
                  <Badge variant="accent">
                    {selectedEdge.data?.relationshipType ?? 'RELATIONSHIP'}
                  </Badge>
                  <button
                    type="button"
                    onClick={() => setSelectedEdge(null)}
                    className="text-xs text-ink-secondary hover:text-ink cursor-pointer"
                  >
                    Dismiss
                  </button>
                </div>
                <div className="font-mono text-xs text-ink">
                  {nodeLabelById.get(selectedEdge.source) ?? selectedEdge.source} →{' '}
                  {nodeLabelById.get(selectedEdge.target) ?? selectedEdge.target}
                </div>
                {selectedEdge.data?.metadata &&
                  Object.keys(selectedEdge.data.metadata).length > 0 && (
                    <div className="font-mono text-[10.5px] text-ink-secondary">
                      {JSON.stringify(selectedEdge.data.metadata)}
                    </div>
                  )}
              </div>
            )}

            {/* Floating Glass Node Hover Telemetry Tooltip */}
            {hoveredNodeData && (
              <div className="glass-surface border border-hairline-strong rounded-lg p-3 w-[236px] absolute top-3 right-3 pointer-events-none z-20 float-card">
                <div className="flex items-center justify-between gap-2 mb-1">
                  <span className="font-mono text-xs font-semibold text-ink truncate">
                    {hoveredNodeData.label || hoveredNodeData.externalResourceId}
                  </span>
                  <Badge
                    variant={
                      hoveredNodeData.lifecycleStatus === 'ACTIVE'
                        ? 'success'
                        : hoveredNodeData.lifecycleStatus === 'STALE'
                          ? 'warning'
                          : 'danger'
                    }
                  >
                    {hoveredNodeData.lifecycleStatus}
                  </Badge>
                </div>
                <div className="font-mono text-[10px] text-ink-muted truncate mb-1.5">
                  {hoveredNodeData.resourceType} · {hoveredNodeData.region}
                </div>
                <div className="pt-1.5 border-t border-hairline font-mono text-[10px] text-ink-body truncate">
                  {hoveredNodeData.externalResourceId}
                </div>
              </div>
            )}

            {/* Prototype IDE Zoom Controls */}
            <div className="absolute bottom-4 right-4 z-20 flex flex-col bg-surface border border-hairline rounded-md overflow-hidden font-mono text-xs surface-card">
              <button
                type="button"
                aria-label="Zoom in topology"
                onClick={() => void zoomIn({ duration: 180 })}
                className="w-8 h-8 hover:bg-subtle text-ink border-b border-hairline cursor-pointer"
              >
                +
              </button>
              <button
                type="button"
                aria-label="Zoom out topology"
                onClick={() => void zoomOut({ duration: 180 })}
                className="w-8 h-8 hover:bg-subtle text-ink border-b border-hairline cursor-pointer"
              >
                &minus;
              </button>
              <button
                type="button"
                aria-label="Reset topology zoom"
                onClick={() => void fitView({ padding: 0.18, duration: 220 })}
                className="w-8 h-8 hover:bg-subtle text-ink-muted text-[10px] cursor-pointer"
              >
                1:1
              </button>
            </div>

            {/* Subtle Instruction Hint */}
            <div className="absolute top-3 left-3 z-10 pointer-events-none hidden sm:flex items-center gap-2 px-2.5 py-1 rounded-md glass-surface border font-mono text-[10px] text-ink-secondary">
              <span>Click node to inspect · Hover node or edge to view relationships</span>
            </div>
          </div>
        </Card>
      )}
    </motion.div>
  );
}

export function TopologyPage() {
  return (
    <ReactFlowProvider>
      <TopologyWorkspace />
    </ReactFlowProvider>
  );
}
