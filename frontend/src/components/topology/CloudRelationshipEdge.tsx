import { memo, useState } from 'react';
import {
  BaseEdge,
  EdgeLabelRenderer,
  getBezierPath,
  type Edge,
  type EdgeProps,
} from '@xyflow/react';
import type { CloudRelationshipEdgeData } from '@/components/topology/topologyLayout';
import { cn } from '@/lib/cn';

export const CloudRelationshipEdge = memo(function CloudRelationshipEdge({
  id,
  sourceX,
  sourceY,
  targetX,
  targetY,
  sourcePosition,
  targetPosition,
  data,
  selected,
  markerEnd,
}: EdgeProps<Edge<CloudRelationshipEdgeData>>) {
  const [hovered, setHovered] = useState(false);

  const [edgePath, labelX, labelY] = getBezierPath({
    sourceX,
    sourceY,
    sourcePosition,
    targetX,
    targetY,
    targetPosition,
  });

  const isHighlighted = Boolean(data?.isHighlighted || selected || hovered);
  const isDimmed = Boolean(data?.isDimmed && !isHighlighted);
  const label = data?.relationshipType ?? 'RELATED_TO';

  return (
    <>
      <BaseEdge
        id={id}
        path={edgePath}
        markerEnd={markerEnd}
        style={{
          stroke: isHighlighted ? '#2563EB' : '#CBD5E1',
          strokeWidth: isHighlighted ? 2 : 1.35,
          opacity: isDimmed ? 0.22 : 1,
          transition: 'stroke 150ms ease, stroke-width 150ms ease, opacity 150ms ease',
        }}
      />
      {/* Invisible wide hit-target path for effortless hover */}
      <path
        d={edgePath}
        fill="none"
        stroke="transparent"
        strokeWidth={14}
        onMouseEnter={() => setHovered(true)}
        onMouseLeave={() => setHovered(false)}
        className="cursor-pointer"
      />

      {isHighlighted && (
        <EdgeLabelRenderer>
          <div
            style={{
              transform: `translate(-50%, -50%) translate(${labelX}px, ${labelY}px)`,
            }}
            className={cn(
              'nodrag nopan pointer-events-none absolute z-30 px-2 py-0.5 rounded-md border font-mono text-[9.5px] font-medium shadow-xs',
              selected || hovered
                ? 'bg-workspace text-white border-workspace'
                : 'bg-surface text-workspace border-blue-200',
            )}
          >
            {label}
          </div>
        </EdgeLabelRenderer>
      )}
    </>
  );
});
