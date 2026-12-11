import { useState } from 'react';
import { AnimatePresence, motion, useReducedMotion } from 'framer-motion';
import { MotionReveal, SPRING_EASE, TiltSpotlightCard } from '@/components/motion/MotionPrimitives';
import { cn } from '@/lib/cn';
import { useToastStore } from '@/stores/toastStore';

export function FeatureAccordionSection() {
  const prefersReduced = useReducedMotion();
  const showToast = useToastStore((s) => s.showToast);
  const [activeIdx, setActiveIdx] = useState(0);
  const [hoveredIdx, setHoveredIdx] = useState<number | null>(null);
  const [rbacScope, setRbacScope] = useState<'Canary Only' | 'Read + Plan'>('Canary Only');

  const items = [
    {
      title: 'Declarative Spec-to-Plan',
      desc: 'Validate Terraform HCL modules against remote state and cost guardrails before a single resource mutates.',
      renderPreview: () => (
        <>
          <div className="relative z-10">
            <div className="flex items-center justify-between mb-4">
              <span className="font-mono text-xs font-semibold text-ink">
                terraform/eks_cluster.tf
              </span>
              <span className="badge-emerald font-mono text-[10px] px-2 py-0.5 rounded">
                0 Destructive
              </span>
            </div>
            <pre className="p-4 rounded-xl bg-canvas border border-hairline font-mono text-xs text-ink-body leading-6 overflow-x-auto">
              {`module "eks_core" {
  source          = "infraxen/eks/aws"
  cluster_version = "1.31"
  private_access  = true
  kms_encryption  = true
}`}
            </pre>
          </div>
          <div className="relative z-10 mt-6 pt-4 border-t border-hairline flex items-center justify-between">
            <span className="font-mono text-[11px] text-ink-muted">
              Plan: +3 to add, 0 to destroy
            </span>
            <button
              type="button"
              onClick={() => showToast('Apply Check passed: 42/42 OPA rules green.')}
              className="px-4 py-2 rounded-full bg-accent hover:bg-accent-hover text-white text-xs font-semibold cursor-pointer transition-colors"
            >
              Run Apply Check
            </button>
          </div>
        </>
      ),
    },
    {
      title: 'OIDC & RBAC Governance',
      desc: 'Short-lived AWS OIDC federation with zero static IAM keys and deterministic team-level approval boundaries.',
      renderPreview: () => (
        <>
          <div className="relative z-10">
            <div className="font-mono text-xs font-semibold text-ink mb-4">
              Team Access &amp; OIDC Role Matrix
            </div>
            <div className="space-y-2.5 font-mono text-xs">
              <div className="p-3 rounded-lg bg-canvas border border-hairline flex items-center justify-between gap-2">
                <span>platform-sre · prod-us-east-1</span>
                <span className="badge-emerald px-2 py-0.5 rounded text-[10px]">
                  Admin (OIDC 15m)
                </span>
              </div>
              <div className="p-3 rounded-lg bg-canvas border border-hairline flex items-center justify-between gap-2">
                <span>app-backend · prod-us-east-1</span>
                <button
                  type="button"
                  onClick={() => {
                    setRbacScope((prev) =>
                      prev === 'Canary Only' ? 'Read + Plan' : 'Canary Only',
                    );
                    showToast('Updated RBAC policy scope.');
                  }}
                  className="badge-neutral px-2 py-0.5 rounded text-[10px] cursor-pointer hover:border-hairline-strong"
                >
                  {rbacScope}
                </button>
              </div>
              <div className="p-3 rounded-lg bg-canvas border border-hairline flex items-center justify-between gap-2">
                <span>security-audit · global</span>
                <span className="badge-neutral px-2 py-0.5 rounded text-[10px]">Immutable Read</span>
              </div>
            </div>
          </div>
          <div className="relative z-10 mt-6 pt-4 border-t border-hairline font-mono text-[11px] text-ink-muted flex justify-between">
            <span>Static IAM Keys: 0</span>
            <span className="text-[#22C55E]">STS Verified</span>
          </div>
        </>
      ),
    },
    {
      title: 'Decision Timeline',
      desc: 'Every plan, policy evaluation, human approval, and canary promotion is recorded in an immutable chronological ledger.',
      renderPreview: () => (
        <>
          <div className="relative z-10">
            <div className="font-mono text-xs font-semibold text-ink mb-4">
              Chronological Deployment Ledger
            </div>
            <div className="space-y-3 border-l border-hairline pl-4 font-mono text-xs">
              <div>
                <div className="text-ink font-semibold">#8f9c2a1 · Promoted 100%</div>
                <div className="text-ink-muted text-[11px]">
                  19:01:10 · auth-gateway · SLO 99.98%
                </div>
              </div>
              <div>
                <div className="text-ink font-semibold">#2a77f0c · OPA Gate Passed</div>
                <div className="text-ink-muted text-[11px]">
                  18:54:02 · rds-migrator · 42/42 Rego
                </div>
              </div>
              <div>
                <div className="text-ink font-semibold">#9e10b4d · Approved by m.chen</div>
                <div className="text-ink-muted text-[11px]">18:40:19 · edge-waf · Level 2 Gate</div>
              </div>
            </div>
          </div>
          <div className="relative z-10 mt-6 pt-4 border-t border-hairline font-mono text-[11px] text-ink-muted">
            Cryptographic SHA-256 WORM Ledger Active
          </div>
        </>
      ),
    },
    {
      title: 'Instant Rollback',
      desc: 'Backtrack any cluster or release to a previously verified immutable state in under 4 seconds with zero manual diffing.',
      renderPreview: () => (
        <>
          <div className="relative z-10">
            <div className="font-mono text-xs font-semibold text-ink mb-4">
              Immutable State Backtrack
            </div>
            <div className="space-y-2.5 font-mono text-xs">
              <div className="p-3.5 rounded-lg bg-canvas border border-hairline-strong flex items-center justify-between">
                <div>
                  <span className="font-semibold text-ink">v2.4.2</span>
                  <span className="text-ink-muted ml-2">Current · 12m ago</span>
                </div>
                <span className="badge-emerald px-2 py-0.5 rounded text-[10px]">Active</span>
              </div>
              <div className="p-3.5 rounded-lg bg-canvas border border-hairline flex items-center justify-between">
                <div>
                  <span className="font-semibold text-ink">v2.4.1</span>
                  <span className="text-ink-muted ml-2">Verified · 3h ago</span>
                </div>
                <button
                  type="button"
                  onClick={() =>
                    showToast('Rolled back prod-us-east-1 from v2.4.2 to v2.4.1 in 3.6s.')
                  }
                  className="px-3 py-1 rounded-full bg-accent hover:bg-accent-hover text-white text-[10px] font-semibold cursor-pointer transition-colors"
                >
                  Restore v2.4.1
                </button>
              </div>
            </div>
          </div>
          <div className="relative z-10 mt-6 pt-4 border-t border-hairline font-mono text-[11px] text-ink-muted">
            Median Rollback Time: 3.6s
          </div>
        </>
      ),
    },
    {
      title: 'Live Drift Reconciliation',
      desc: 'Surface out-of-band console modifications immediately and reconcile live AWS resources back to Git state.',
      renderPreview: () => (
        <>
          <div className="relative z-10">
            <div className="flex items-center justify-between mb-4">
              <span className="font-mono text-xs font-semibold text-ink">
                nat-gw-az1 · Drift Detected
              </span>
              <span className="badge-amber font-mono text-[10px] px-2 py-0.5 rounded">
                1 Divergence
              </span>
            </div>
            <div className="p-4 rounded-xl bg-canvas border border-hairline font-mono text-xs space-y-1.5">
              <div className="text-[#EF4444]">- s3_gateway_endpoint_attached = false</div>
              <div className="text-[#22C55E]">+ s3_gateway_endpoint_attached = true</div>
            </div>
          </div>
          <div className="relative z-10 mt-6 pt-4 border-t border-hairline flex items-center justify-between">
            <span className="font-mono text-[11px] text-ink-muted">Target: prod-us-east-1</span>
            <button
              type="button"
              onClick={() => showToast('Reconciled drift on nat-gw-az1. Resource synced with Git.')}
              className="px-4 py-2 rounded-full bg-accent hover:bg-accent-hover text-white text-xs font-semibold cursor-pointer transition-colors"
            >
              Reconcile Drift
            </button>
          </div>
        </>
      ),
    },
  ];

  const activeItem = items[activeIdx];

  return (
    <section id="section-architecture" className="border-t border-hairline bg-canvas py-24 lg:py-32">
      <div className="max-w-7xl mx-auto px-6 lg:px-8">
        <MotionReveal className="max-w-2xl mb-14">
          <h2 className="font-display text-3xl sm:text-[42px] font-bold tracking-[-0.03em] leading-[1.1] text-ink">
            Build the cloud platform your team actually trusts
          </h2>
        </MotionReveal>

        <MotionReveal className="grid grid-cols-1 lg:grid-cols-12 gap-8 items-start">
          {/* Left (5 cols): 5 Selectable Vertical Items with Framer Spring Hover Bar */}
          <div
            className="lg:col-span-5 relative space-y-2"
            onMouseLeave={() => setHoveredIdx(null)}
          >
            {items.map((item, idx) => {
              const active = idx === activeIdx;
              const isHovered = hoveredIdx === idx && !active;

              return (
                <div key={item.title} className="relative">
                  {isHovered && (
                    <motion.div
                      layoutId="feature-hover-bar"
                      transition={{ type: 'spring', stiffness: 360, damping: 30 }}
                      className="absolute inset-0 rounded-xl pointer-events-none z-0"
                      style={{
                        backgroundColor: 'var(--hover-pill-bg)',
                        border: '1px solid var(--hover-pill-border)',
                      }}
                    />
                  )}
                  <button
                    type="button"
                    onClick={() => setActiveIdx(idx)}
                    onMouseEnter={() => setHoveredIdx(idx)}
                    className={cn(
                      'relative z-10 w-full text-left rounded-xl p-5 transition-colors cursor-pointer',
                      active
                        ? 'bg-surface border border-hairline float-card'
                        : 'bg-transparent border border-transparent',
                    )}
                  >
                    <div
                      className={cn(
                        'font-display text-[15.5px] font-semibold tracking-[-0.015em]',
                        active ? 'text-ink' : 'text-ink-body hover:text-ink',
                      )}
                    >
                      {item.title}
                    </div>
                    {active && (
                      <p className="text-[13.5px] text-ink-body leading-relaxed mt-2">
                        {item.desc}
                      </p>
                    )}
                  </button>
                </div>
              );
            })}
          </div>

          {/* Right (7 cols): Elevated Synchronized Preview Stage */}
          <div className="lg:col-span-7">
            <TiltSpotlightCard className="rounded-2xl bg-surface border border-hairline float-card p-6 sm:p-8 min-h-[380px] flex flex-col justify-between overflow-hidden">
              <AnimatePresence mode="wait">
                <motion.div
                  key={activeIdx}
                  initial={prefersReduced ? false : { opacity: 0, y: 10 }}
                  animate={{ opacity: 1, y: 0 }}
                  exit={prefersReduced ? undefined : { opacity: 0, y: -6 }}
                  transition={{ duration: 0.24, ease: SPRING_EASE }}
                  className="flex-1 flex flex-col justify-between"
                >
                  {activeItem.renderPreview()}
                </motion.div>
              </AnimatePresence>
            </TiltSpotlightCard>
          </div>
        </MotionReveal>
      </div>
    </section>
  );
}
