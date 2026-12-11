import { memo } from 'react';
import { Handle, Position, type Node, type NodeProps } from '@xyflow/react';
import {
  Box,
  Cpu,
  Database,
  Globe,
  HardDrive,
  Layers,
  Network,
  Route,
  Share2,
  Shield,
  Waypoints,
} from 'lucide-react';
import { Badge, type BadgeVariant } from '@/components/ui';
import type { CloudResourceNodeData } from '@/components/topology/topologyLayout';
import { cn } from '@/lib/cn';

interface TypeStyle {
  label: string;
  icon: typeof Network;
  iconBoxClass: string;
}

const TYPE_STYLES: Record<string, TypeStyle> = {
  VPC: {
    label: 'VPC',
    icon: Network,
    iconBoxClass: 'bg-blue-50 text-blue-600 border-blue-200',
  },
  SUBNET: {
    label: 'Subnet',
    icon: Layers,
    iconBoxClass: 'bg-indigo-50 text-indigo-600 border-indigo-200',
  },
  EC2_INSTANCE: {
    label: 'EC2 Instance',
    icon: Cpu,
    iconBoxClass: 'bg-sky-50 text-sky-700 border-sky-200',
  },
  EBS_VOLUME: {
    label: 'EBS Volume',
    icon: HardDrive,
    iconBoxClass: 'bg-amber-50 text-amber-700 border-amber-200',
  },
  SECURITY_GROUP: {
    label: 'Security Group',
    icon: Shield,
    iconBoxClass: 'bg-emerald-50 text-emerald-700 border-emerald-200',
  },
  NETWORK_INTERFACE: {
    label: 'Network Interface',
    icon: Share2,
    iconBoxClass: 'bg-cyan-50 text-cyan-700 border-cyan-200',
  },
  ROUTE_TABLE: {
    label: 'Route Table',
    icon: Route,
    iconBoxClass: 'bg-violet-50 text-violet-700 border-violet-200',
  },
  INTERNET_GATEWAY: {
    label: 'Internet Gateway',
    icon: Globe,
    iconBoxClass: 'bg-teal-50 text-teal-700 border-teal-200',
  },
  NAT_GATEWAY: {
    label: 'NAT Gateway',
    icon: Waypoints,
    iconBoxClass: 'bg-orange-50 text-orange-700 border-orange-200',
  },
  S3_BUCKET: {
    label: 'S3 Bucket',
    icon: Database,
    iconBoxClass: 'bg-slate-100 text-slate-700 border-slate-200',
  },
};

function lifecycleBadgeVariant(status: string): BadgeVariant {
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

export const CloudResourceNode = memo(function CloudResourceNode({
  data,
  selected,
}: NodeProps<Node<CloudResourceNodeData>>) {
  const { resource, isHighlighted, isDimmed } = data;
  const style = TYPE_STYLES[resource.resourceType] ?? {
    label: resource.resourceType,
    icon: Box,
    iconBoxClass: 'bg-slate-100 text-slate-700 border-slate-200',
  };
  const Icon = style.icon;

  return (
    <div
      className={cn(
        'w-[240px] rounded-xl bg-surface border px-3.5 py-2.5 transition-all duration-150 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-workspace/40',
        selected
          ? 'border-workspace ring-2 ring-workspace/25 shadow-md'
          : isHighlighted
            ? 'border-workspace shadow-sm'
            : 'border-border hover:border-border-strong surface-card',
        isDimmed && !selected && 'opacity-35',
      )}
    >
      <Handle
        type="target"
        position={Position.Top}
        className="!w-2 !h-2 !bg-slate-300 !border !border-surface"
      />

      <div className="flex items-start justify-between gap-2">
        <div className="flex items-center gap-2 min-w-0">
          <div
            className={cn(
              'w-7 h-7 rounded-lg border flex items-center justify-center shrink-0',
              style.iconBoxClass,
            )}
          >
            <Icon className="w-3.5 h-3.5" />
          </div>
          <div className="min-w-0">
            <div className="font-mono text-[9.5px] uppercase tracking-wider text-ink-secondary truncate">
              {style.label}
            </div>
            <div
              className="font-display text-xs font-semibold text-ink truncate"
              title={resource.label}
            >
              {resource.label}
            </div>
          </div>
        </div>

        <Badge variant={lifecycleBadgeVariant(resource.lifecycleStatus)} dot className="shrink-0">
          {resource.lifecycleStatus}
        </Badge>
      </div>

      <div className="mt-2 pt-2 border-t border-border flex items-center justify-between gap-2 font-mono text-[10px] text-ink-secondary">
        <span className="truncate" title={resource.externalResourceId}>
          {resource.externalResourceId}
        </span>
        <span className="shrink-0 text-ink-muted">{resource.region}</span>
      </div>

      <Handle
        type="source"
        position={Position.Bottom}
        className="!w-2 !h-2 !bg-slate-300 !border !border-surface"
      />
    </div>
  );
});
