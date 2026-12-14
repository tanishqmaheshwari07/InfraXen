import { MarkerType, type Edge, type Node } from '@xyflow/react';
import type { GraphNodeSummary } from '@/services/dashboardService';
import type { GraphEdgeItem } from '@/services/inventoryService';
import type {
  NodeRiskSummary,
  TopologyRiskOverlayState,
} from '@/components/topology/topologyRisk';

export interface CloudResourceNodeData extends Record<string, unknown> {
  resource: GraphNodeSummary;
  isHighlighted: boolean;
  isDimmed: boolean;
  riskSummary?: NodeRiskSummary;
  riskState?: TopologyRiskOverlayState;
}

export interface CloudRelationshipEdgeData extends Record<string, unknown> {
  relationshipType: string;
  metadata: Record<string, unknown>;
  isHighlighted: boolean;
  isDimmed: boolean;
}

const TIER_MAP: Record<string, number> = {
  INTERNET_GATEWAY: 0,
  VPC: 0,
  ROUTE_TABLE: 1,
  NAT_GATEWAY: 1,
  SUBNET: 2,
  SECURITY_GROUP: 2,
  EC2_INSTANCE: 3,
  NETWORK_INTERFACE: 3,
  EBS_VOLUME: 4,
  S3_BUCKET: 4,
};

const TYPE_ORDER: Record<string, number> = {
  INTERNET_GATEWAY: 0,
  VPC: 1,
  ROUTE_TABLE: 2,
  NAT_GATEWAY: 3,
  SUBNET: 4,
  SECURITY_GROUP: 5,
  EC2_INSTANCE: 6,
  NETWORK_INTERFACE: 7,
  EBS_VOLUME: 8,
  S3_BUCKET: 9,
};

const NODE_WIDTH = 240;
const HORIZONTAL_GAP = 44;
const VERTICAL_TIER_GAP = 160;
const WRAP_ROW_GAP = 112;
const MAX_NODES_PER_ROW = 5;
const COMPONENT_GAP = 110;
const COMPONENT_ROW_MAX_WIDTH = 1900;
const ORPHAN_BAND_GAP = 96;

function compareNodesDeterministic(a: GraphNodeSummary, b: GraphNodeSummary): number {
  const tierDiff = (TIER_MAP[a.resourceType] ?? 4) - (TIER_MAP[b.resourceType] ?? 4);
  if (tierDiff !== 0) return tierDiff;
  const orderDiff = (TYPE_ORDER[a.resourceType] ?? 99) - (TYPE_ORDER[b.resourceType] ?? 99);
  if (orderDiff !== 0) return orderDiff;
  const labelDiff = (a.label || a.externalResourceId).localeCompare(
    b.label || b.externalResourceId,
  );
  if (labelDiff !== 0) return labelDiff;
  return a.id.localeCompare(b.id);
}

interface PositionedBlock {
  width: number;
  height: number;
  positions: Map<string, { x: number; y: number }>;
}

function layoutTieredNodes(
  groupNodes: GraphNodeSummary[],
  neighbors: Map<string, Set<string>>,
  applyBarycenter: boolean,
): PositionedBlock {
  const tiers = new Map<number, GraphNodeSummary[]>();
  const nodeTier = new Map<string, number>();

  for (const node of groupNodes) {
    const tier = applyBarycenter ? (TIER_MAP[node.resourceType] ?? 4) : 0;
    nodeTier.set(node.id, tier);
    const list = tiers.get(tier) ?? [];
    list.push(node);
    tiers.set(tier, list);
  }

  const tierKeys = Array.from(tiers.keys()).sort((a, b) => a - b);
  tierKeys.forEach((key) => {
    tiers.get(key)!.sort(compareNodesDeterministic);
  });

  if (applyBarycenter && tierKeys.length > 1) {
    const tierIndexMap = new Map<number, number>();
    tierKeys.forEach((key, idx) => tierIndexMap.set(key, idx));

    const colPos = new Map<string, number>();
    const syncColPositions = (key: number) => {
      const list = tiers.get(key)!;
      const denom = Math.max(1, list.length - 1);
      list.forEach((n, idx) => {
        colPos.set(n.id, list.length === 1 ? 0.5 : idx / denom);
      });
    };

    tierKeys.forEach(syncColPositions);

    const sweep = (targetTierIdx: number, direction: 'down' | 'up') => {
      const key = tierKeys[targetTierIdx];
      const list = tiers.get(key)!;
      if (list.length <= 1) return;

      const scores = new Map<string, number>();
      list.forEach((node, currentIdx) => {
        const adj = neighbors.get(node.id);
        let sum = 0;
        let count = 0;
        if (adj) {
          for (const peerId of adj) {
            const peerTierIdx = tierIndexMap.get(nodeTier.get(peerId) ?? -1);
            if (peerTierIdx === undefined) continue;
            const matches =
              direction === 'down'
                ? peerTierIdx < targetTierIdx
                : peerTierIdx > targetTierIdx;
            if (matches) {
              sum += colPos.get(peerId) ?? 0.5;
              count += 1;
            }
          }
        }
        const fallback = list.length === 1 ? 0.5 : currentIdx / (list.length - 1);
        scores.set(node.id, count > 0 ? sum / count : fallback);
      });

      list.sort((a, b) => {
        const diff = (scores.get(a.id) ?? 0.5) - (scores.get(b.id) ?? 0.5);
        if (Math.abs(diff) > 1e-4) return diff;
        return compareNodesDeterministic(a, b);
      });
      syncColPositions(key);
    };

    for (let pass = 0; pass < 2; pass++) {
      for (let i = 1; i < tierKeys.length; i++) sweep(i, 'down');
      for (let i = tierKeys.length - 2; i >= 0; i--) sweep(i, 'up');
    }
  }

  let maxWidth = 0;
  const rows: Array<{ slice: GraphNodeSummary[]; y: number }> = [];
  let currentY = 0;

  for (const key of tierKeys) {
    const tierNodes = tiers.get(key)!;
    const totalRows = Math.ceil(tierNodes.length / MAX_NODES_PER_ROW);
    for (let row = 0; row < totalRows; row++) {
      const slice = tierNodes.slice(row * MAX_NODES_PER_ROW, (row + 1) * MAX_NODES_PER_ROW);
      const rowWidth = slice.length * NODE_WIDTH + Math.max(0, slice.length - 1) * HORIZONTAL_GAP;
      maxWidth = Math.max(maxWidth, rowWidth);
      rows.push({ slice, y: currentY + row * WRAP_ROW_GAP });
    }
    currentY += totalRows * WRAP_ROW_GAP + (VERTICAL_TIER_GAP - WRAP_ROW_GAP);
  }

  const positions = new Map<string, { x: number; y: number }>();
  for (const { slice, y } of rows) {
    const rowWidth = slice.length * NODE_WIDTH + Math.max(0, slice.length - 1) * HORIZONTAL_GAP;
    const startX = (maxWidth - rowWidth) / 2;
    slice.forEach((node, colIndex) => {
      positions.set(node.id, {
        x: startX + colIndex * (NODE_WIDTH + HORIZONTAL_GAP),
        y,
      });
    });
  }

  const totalHeight = Math.max(WRAP_ROW_GAP, currentY - (VERTICAL_TIER_GAP - WRAP_ROW_GAP));
  return { width: maxWidth, height: totalHeight, positions };
}

/**
 * Deterministic connected-component + edge-aware barycentric layout.
 * Separates disconnected infrastructure clusters, minimizes crossings within tiers,
 * and shelves standalone (degree-0) nodes cleanly without colliding with edges.
 */
export function buildTopologyLayout(
  nodes: GraphNodeSummary[],
  edges: GraphEdgeItem[],
): {
  flowNodes: Array<Node<CloudResourceNodeData>>;
  flowEdges: Array<Edge<CloudRelationshipEdgeData>>;
} {
  if (nodes.length === 0) {
    return { flowNodes: [], flowEdges: [] };
  }

  const sortedNodes = [...nodes].sort(compareNodesDeterministic);
  const nodeById = new Map(sortedNodes.map((n) => [n.id, n]));

  const validEdges = edges.filter(
    (e) => nodeById.has(e.sourceResourceId) && nodeById.has(e.targetResourceId),
  );

  const neighbors = new Map<string, Set<string>>();
  for (const node of sortedNodes) {
    neighbors.set(node.id, new Set());
  }
  for (const edge of validEdges) {
    if (edge.sourceResourceId === edge.targetResourceId) continue;
    neighbors.get(edge.sourceResourceId)!.add(edge.targetResourceId);
    neighbors.get(edge.targetResourceId)!.add(edge.sourceResourceId);
  }

  const visited = new Set<string>();
  const connectedBlocks: PositionedBlock[] = [];
  const standaloneNodes: GraphNodeSummary[] = [];

  for (const seed of sortedNodes) {
    if (visited.has(seed.id)) continue;
    const adj = neighbors.get(seed.id)!;
    if (adj.size === 0) {
      visited.add(seed.id);
      standaloneNodes.push(seed);
      continue;
    }

    const component: GraphNodeSummary[] = [];
    const queue: GraphNodeSummary[] = [seed];
    visited.add(seed.id);

    while (queue.length > 0) {
      const current = queue.shift()!;
      component.push(current);
      const peers = Array.from(neighbors.get(current.id) ?? [])
        .map((id) => nodeById.get(id)!)
        .sort(compareNodesDeterministic);
      for (const peer of peers) {
        if (!visited.has(peer.id)) {
          visited.add(peer.id);
          queue.push(peer);
        }
      }
    }

    connectedBlocks.push(layoutTieredNodes(component, neighbors, true));
  }

  // Pack connected components in horizontal bands up to COMPONENT_ROW_MAX_WIDTH
  const globalPositions = new Map<string, { x: number; y: number }>();
  let bandY = 40;
  let idx = 0;

  while (idx < connectedBlocks.length) {
    const rowBlocks: PositionedBlock[] = [];
    let rowWidth = 0;
    let rowHeight = 0;

    while (idx < connectedBlocks.length) {
      const block = connectedBlocks[idx];
      const nextWidth = rowBlocks.length === 0 ? block.width : rowWidth + COMPONENT_GAP + block.width;
      if (rowBlocks.length > 0 && nextWidth > COMPONENT_ROW_MAX_WIDTH) {
        break;
      }
      rowBlocks.push(block);
      rowWidth = nextWidth;
      rowHeight = Math.max(rowHeight, block.height);
      idx += 1;
    }

    let cursorX = -rowWidth / 2;
    for (const block of rowBlocks) {
      for (const [id, pos] of block.positions) {
        globalPositions.set(id, {
          x: cursorX + pos.x,
          y: bandY + pos.y,
        });
      }
      cursorX += block.width + COMPONENT_GAP;
    }

    bandY += rowHeight + ORPHAN_BAND_GAP;
  }

  // Place degree-0 standalone nodes in a neat centered shelf below connected clusters
  if (standaloneNodes.length > 0) {
    const standaloneBlock = layoutTieredNodes(standaloneNodes, neighbors, false);
    const startX = -standaloneBlock.width / 2;
    for (const [id, pos] of standaloneBlock.positions) {
      globalPositions.set(id, {
        x: startX + pos.x,
        y: bandY + pos.y,
      });
    }
  }

  const flowNodes: Array<Node<CloudResourceNodeData>> = sortedNodes.map((resource) => ({
    id: resource.id,
    type: 'cloudResource',
    position: globalPositions.get(resource.id) ?? { x: 0, y: 40 },
    data: {
      resource,
      isHighlighted: false,
      isDimmed: false,
    },
  }));

  const flowEdges: Array<Edge<CloudRelationshipEdgeData>> = validEdges.map((edge) => ({
    id: edge.id,
    source: edge.sourceResourceId,
    target: edge.targetResourceId,
    type: 'cloudRelationship',
    markerEnd: {
      type: MarkerType.ArrowClosed,
      width: 14,
      height: 14,
      color: '#94A3B8',
    },
    data: {
      relationshipType: edge.relationshipType,
      metadata: edge.metadata ?? {},
      isHighlighted: false,
      isDimmed: false,
    },
  }));

  return { flowNodes, flowEdges };
}
