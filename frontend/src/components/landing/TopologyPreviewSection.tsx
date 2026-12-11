import { useState } from 'react';
import { Cpu, HardDrive, Layers, Network, Shield } from 'lucide-react';
import { Badge, Card, CardContent } from '@/components/ui';
import { cn } from '@/lib/cn';

interface PreviewNode {
  id: string;
  type: string;
  label: string;
  externalId: string;
  region: string;
  status: string;
  icon: typeof Network;
  x: number;
  y: number;
  details: Array<{ key: string; value: string }>;
  edges: string[];
}

const previewNodes: PreviewNode[] = [
  {
    id: 'vpc',
    type: 'VPC',
    label: 'prod-core-vpc',
    externalId: 'vpc-0a91f4c82b',
    region: 'ap-south-1',
    status: 'available',
    icon: Network,
    x: 115,
    y: 160,
    details: [
      { key: 'CIDR Block', value: '10.0.0.0/16' },
      { key: 'Lifecycle', value: 'ACTIVE' },
    ],
    edges: ['SUBNET → BELONGS_TO_VPC', 'EC2 → RUNS_IN_VPC', 'SECURITY_GROUP → BELONGS_TO_VPC'],
  },
  {
    id: 'subnet',
    type: 'SUBNET',
    label: 'public-az-1a',
    externalId: 'subnet-04f9a21e7c',
    region: 'ap-south-1a',
    status: 'available',
    icon: Layers,
    x: 300,
    y: 80,
    details: [
      { key: 'CIDR Block', value: '10.0.1.0/24' },
      { key: 'Public IP', value: 'true' },
    ],
    edges: ['BELONGS_TO_VPC → prod-core-vpc', 'EC2 → LOCATED_IN_SUBNET'],
  },
  {
    id: 'sg',
    type: 'SECURITY_GROUP',
    label: 'web-ingress-sg',
    externalId: 'sg-0c812e91f3',
    region: 'ap-south-1',
    status: 'ACTIVE',
    icon: Shield,
    x: 300,
    y: 245,
    details: [
      { key: 'Inbound', value: '443/tcp (HTTPS)' },
      { key: 'Outbound', value: 'All traffic' },
    ],
    edges: ['BELONGS_TO_VPC → prod-core-vpc', 'EC2 → USES_SECURITY_GROUP'],
  },
  {
    id: 'ec2',
    type: 'EC2_INSTANCE',
    label: 'api-gateway-01',
    externalId: 'i-08c41b2e9a4d',
    region: 'ap-south-1a',
    status: 'running',
    icon: Cpu,
    x: 495,
    y: 160,
    details: [
      { key: 'Instance Type', value: 't3.medium' },
      { key: 'Private IP', value: '10.0.1.42' },
    ],
    edges: [
      'RUNS_IN_VPC → prod-core-vpc',
      'LOCATED_IN_SUBNET → public-az-1a',
      'USES_SECURITY_GROUP → web-ingress-sg',
      'ATTACHED_VOLUME → root-gp3-vol',
    ],
  },
  {
    id: 'ebs',
    type: 'EBS_VOLUME',
    label: 'root-gp3-vol',
    externalId: 'vol-0f72a19d4c',
    region: 'ap-south-1a',
    status: 'in-use',
    icon: HardDrive,
    x: 685,
    y: 160,
    details: [
      { key: 'Volume Type', value: 'gp3 · 50 GiB' },
      { key: 'Encrypted', value: 'true' },
    ],
    edges: ['ATTACHED_VOLUME ← api-gateway-01'],
  },
];

const previewEdges: Array<[string, string, string]> = [
  ['subnet', 'vpc', 'BELONGS_TO_VPC'],
  ['sg', 'vpc', 'BELONGS_TO_VPC'],
  ['ec2', 'subnet', 'LOCATED_IN_SUBNET'],
  ['ec2', 'sg', 'USES_SECURITY_GROUP'],
  ['ec2', 'vpc', 'RUNS_IN_VPC'],
  ['ec2', 'ebs', 'ATTACHED_VOLUME'],
];

export function TopologyPreviewSection() {
  const [selectedId, setSelectedId] = useState<string>('ec2');
  const selected = previewNodes.find((n) => n.id === selectedId) ?? previewNodes[3];

  return (
    <Card elevated className="overflow-hidden">
      {/* Window Header */}
      <div className="px-4 py-3 bg-canvas/70 border-b border-border flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-3">
          <div className="flex items-center gap-1.5">
            <span className="w-2.5 h-2.5 rounded-full bg-slate-300" />
            <span className="w-2.5 h-2.5 rounded-full bg-slate-300" />
            <span className="w-2.5 h-2.5 rounded-full bg-slate-300" />
          </div>
          <span className="font-mono text-xs font-medium text-ink">
            aws-ap-south-1 · Topology Inspector
          </span>
        </div>
        <Badge variant="accent">Illustrative Platform Preview</Badge>
      </div>

      <div className="grid grid-cols-1 lg:grid-cols-12">
        {/* Left Interactive Topology Canvas */}
        <div className="lg:col-span-8 relative min-h-[320px] dot-grid border-b lg:border-b-0 lg:border-r border-border overflow-x-auto custom-scroll">
          <div className="relative min-w-[740px] h-[320px]">
            <svg viewBox="0 0 780 320" className="absolute inset-0 w-full h-full pointer-events-none">
              {/* VPC Boundary Box */}
              <rect
                x="48"
                y="26"
                width="540"
                height="268"
                rx="14"
                fill="none"
                stroke="#CBD5E1"
                strokeDasharray="5 4"
                strokeWidth="1.2"
              />
              <text x="64" y="46" fill="#64748B" fontFamily="JetBrains Mono" fontSize="10">
                VPC · 10.0.0.0/16 (Sample Topology)
              </text>

              {previewEdges.map(([fromId, toId]) => {
                const a = previewNodes.find((n) => n.id === fromId)!;
                const b = previewNodes.find((n) => n.id === toId)!;
                const active = fromId === selectedId || toId === selectedId;
                const midX = (a.x + b.x) / 2;
                return (
                  <path
                    key={`${fromId}-${toId}`}
                    d={`M ${a.x} ${a.y} C ${midX} ${a.y}, ${midX} ${b.y}, ${b.x} ${b.y}`}
                    fill="none"
                    stroke={active ? '#2563EB' : '#CBD5E1'}
                    strokeWidth={active ? 2 : 1.3}
                  />
                );
              })}
            </svg>

            {previewNodes.map((node) => {
              const Icon = node.icon;
              const isSelected = node.id === selectedId;
              return (
                <button
                  key={node.id}
                  type="button"
                  onClick={() => setSelectedId(node.id)}
                  style={{
                    left: `${(node.x / 780) * 100}%`,
                    top: `${(node.y / 320) * 100}%`,
                  }}
                  className={cn(
                    'absolute -translate-x-1/2 -translate-y-1/2 px-3 py-2 rounded-xl bg-surface border text-left transition-all cursor-pointer flex items-center gap-2.5 whitespace-nowrap',
                    isSelected
                      ? 'border-accent ring-2 ring-accent/20 shadow-md z-20'
                      : 'border-border hover:border-border-strong surface-card z-10',
                  )}
                >
                  <div
                    className={cn(
                      'w-7 h-7 rounded-lg flex items-center justify-center shrink-0',
                      isSelected ? 'bg-accent text-white' : 'bg-accent-soft text-accent',
                    )}
                  >
                    <Icon className="w-3.5 h-3.5" />
                  </div>
                  <div>
                    <div className="font-mono text-[9.5px] uppercase tracking-wider text-ink-secondary">
                      {node.type}
                    </div>
                    <div className="font-mono text-[11px] font-semibold text-ink">{node.label}</div>
                  </div>
                </button>
              );
            })}
          </div>
        </div>

        {/* Right Sample Inspector */}
        <CardContent className="lg:col-span-4 bg-surface space-y-4">
          <div className="flex items-start justify-between gap-2">
            <div>
              <div className="font-mono text-[10px] uppercase tracking-wider text-ink-secondary">
                {selected.type}
              </div>
              <h4 className="font-display text-base font-semibold text-ink">{selected.label}</h4>
              <p className="font-mono text-[11px] text-ink-secondary mt-0.5">
                {selected.externalId}
              </p>
            </div>
            <Badge variant="success" dot>
              {selected.status}
            </Badge>
          </div>

          <div className="grid grid-cols-2 gap-2">
            {selected.details.map((item) => (
              <div key={item.key} className="rounded-lg bg-canvas border border-border p-2.5">
                <div className="text-[10px] text-ink-secondary">{item.key}</div>
                <div className="font-mono text-xs font-medium text-ink mt-0.5">{item.value}</div>
              </div>
            ))}
          </div>

          <div>
            <div className="text-xs font-semibold text-ink mb-2">Mapped Relationships</div>
            <div className="space-y-1.5">
              {selected.edges.map((edgeLabel) => (
                <div
                  key={edgeLabel}
                  className="px-2.5 py-1.5 rounded-md bg-canvas border border-border font-mono text-[10.5px] text-ink-secondary"
                >
                  {edgeLabel}
                </div>
              ))}
            </div>
          </div>

          <p className="text-[11px] text-ink-muted pt-1 border-t border-border">
            Sample topology data shown for preview. Connect an AWS account to inspect live
            resources.
          </p>
        </CardContent>
      </div>
    </Card>
  );
}
