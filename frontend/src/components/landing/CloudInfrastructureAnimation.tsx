import { motion } from 'framer-motion';
import { Cloud, Cpu, Database, HardDrive, Network, Shield } from 'lucide-react';

const nodes = [
  { id: 'compute', label: 'Compute', sub: 'EC2 · EKS', icon: Cpu, x: 92, y: 76, delay: 0 },
  { id: 'network', label: 'Network', sub: 'VPC · Subnet', icon: Network, x: 428, y: 76, delay: 0.4 },
  { id: 'storage', label: 'Storage', sub: 'EBS · S3', icon: HardDrive, x: 92, y: 264, delay: 0.8 },
  { id: 'security', label: 'Security', sub: 'IAM · SG', icon: Shield, x: 428, y: 264, delay: 1.2 },
  { id: 'data', label: 'Inventory', sub: 'PostgreSQL', icon: Database, x: 260, y: 312, delay: 0.6 },
];

const connections = [
  { id: 'c1', d: 'M 260 170 C 190 170, 165 95, 118 82', duration: 2.8, delay: 0 },
  { id: 'c2', d: 'M 260 170 C 330 170, 355 95, 402 82', duration: 3.1, delay: 0.5 },
  { id: 'c3', d: 'M 260 170 C 190 170, 165 245, 118 258', duration: 2.9, delay: 0.9 },
  { id: 'c4', d: 'M 260 170 C 330 170, 355 245, 402 258', duration: 3.2, delay: 0.3 },
  { id: 'c5', d: 'M 260 198 L 260 286', duration: 2.4, delay: 0.7 },
];

export function CloudInfrastructureAnimation() {
  return (
    <div className="relative w-full rounded-2xl bg-surface border border-border float-card overflow-hidden">
      {/* Subtle Light Header Bar */}
      <div className="px-4 py-2.5 border-b border-border bg-canvas/60 flex items-center justify-between">
        <div className="flex items-center gap-1.5">
          <span className="w-2 h-2 rounded-full bg-slate-300" />
          <span className="w-2 h-2 rounded-full bg-slate-300" />
          <span className="w-2 h-2 rounded-full bg-slate-300" />
        </div>
        <span className="font-mono text-[10.5px] text-ink-secondary">
          control-plane · live sync telemetry
        </span>
      </div>

      {/* SVG + Node Layer */}
      <div className="relative h-[348px] w-full dot-grid">
        <svg
          viewBox="0 0 520 348"
          className="absolute inset-0 w-full h-full pointer-events-none"
          aria-hidden="true"
        >
          <defs>
            <filter id="blueGlow" x="-30%" y="-30%" width="160%" height="160%">
              <feGaussianBlur stdDeviation="2.5" result="blur" />
              <feMerge>
                <feMergeNode in="blur" />
                <feMergeNode in="SourceGraphic" />
              </feMerge>
            </filter>
          </defs>

          {/* Soft concentric rings */}
          <circle
            cx="260"
            cy="170"
            r="68"
            fill="none"
            stroke="#E2E8F0"
            strokeDasharray="4 4"
            strokeWidth="1"
          />
          <circle cx="260" cy="170" r="126" fill="none" stroke="#E2E8F0" strokeWidth="1" opacity="0.7" />

          {/* Glowing blue connection lines + animated data transfer particles */}
          {connections.map((conn) => (
            <g key={conn.id}>
              <path
                d={conn.d}
                fill="none"
                stroke="#BFDBFE"
                strokeWidth="2.5"
                strokeLinecap="round"
              />
              <path
                d={conn.d}
                fill="none"
                stroke="#2563EB"
                strokeWidth="1.25"
                strokeDasharray="4 4"
                strokeLinecap="round"
                opacity="0.75"
              />
              <circle r="3" fill="#2563EB" filter="url(#blueGlow)">
                <animateMotion
                  dur={`${conn.duration}s`}
                  begin={`${conn.delay}s`}
                  repeatCount="indefinite"
                  path={conn.d}
                />
              </circle>
            </g>
          ))}
        </svg>

        {/* Central Cloud Hub */}
        <motion.div
          animate={{ y: [0, -3, 0] }}
          transition={{ duration: 4, repeat: Infinity, ease: 'easeInOut' }}
          style={{ left: '50%', top: '48.8%' }}
          className="absolute -translate-x-1/2 -translate-y-1/2 z-10"
        >
          <div className="px-4 py-3 rounded-2xl bg-surface border border-blue-200 shadow-[0_8px_28px_-6px_rgba(37,99,235,0.18)] flex items-center gap-2.5">
            <div className="w-8 h-8 rounded-xl bg-accent text-white flex items-center justify-center shrink-0">
              <Cloud className="w-4 h-4" />
            </div>
            <div>
              <div className="font-display text-xs font-bold text-ink leading-tight">
                InfraXen Core
              </div>
              <div className="font-mono text-[10px] text-accent">STS · RabbitMQ</div>
            </div>
          </div>
        </motion.div>

        {/* Satellite Server Nodes */}
        {nodes.map((node) => {
          const Icon = node.icon;
          const leftPct = `${(node.x / 520) * 100}%`;
          const topPct = `${(node.y / 348) * 100}%`;

          return (
            <motion.div
              key={node.id}
              animate={{ y: [0, -4, 0] }}
              transition={{
                duration: 4.4,
                delay: node.delay,
                repeat: Infinity,
                ease: 'easeInOut',
              }}
              style={{ left: leftPct, top: topPct }}
              className="absolute -translate-x-1/2 -translate-y-1/2 z-10"
            >
              <div className="px-3 py-2 rounded-xl bg-surface border border-border surface-card flex items-center gap-2 whitespace-nowrap">
                <div className="w-6 h-6 rounded-lg bg-accent-soft border border-blue-200/70 text-accent flex items-center justify-center shrink-0">
                  <Icon className="w-3.5 h-3.5" />
                </div>
                <div>
                  <div className="font-display text-[11px] font-semibold text-ink leading-tight">
                    {node.label}
                  </div>
                  <div className="font-mono text-[9.5px] text-ink-secondary">{node.sub}</div>
                </div>
              </div>
            </motion.div>
          );
        })}
      </div>
    </div>
  );
}
