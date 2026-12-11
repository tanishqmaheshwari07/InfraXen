import { useState } from 'react';
import { motion } from 'framer-motion';
import { ArrowRight } from 'lucide-react';
import { Link } from 'react-router-dom';
import { MotionReveal, TiltSpotlightCard } from '@/components/motion/MotionPrimitives';
import { cn } from '@/lib/cn';

const AUTONOMY_DATA = {
  1: {
    label: 'Level 1: Advisory',
    badge: 'Level 1 · Advisory',
    title: 'Advisory & Manual Gates',
    desc: 'InfraXen evaluates plans, cost diffs, and OPA compliance automatically, while requiring two principal engineer approvals for every apply.',
    lines: [
      'package infraxen.release',
      '',
      'default allow = false',
      '',
      'allow {',
      '  input.opa_violations == 0',
      '  input.principal_approvals >= 2',
      '  input.auto_apply == false',
      '}',
    ],
    rules: [
      'Two principal approvals required',
      'Zero automated production applies',
      'Full drift alerting via PagerDuty',
    ],
  },
  2: {
    label: 'Level 2: Human-in-the-Loop',
    badge: 'Level 2 · Default',
    title: 'Human-in-the-Loop',
    desc: 'Non-destructive Terraform plans and canary promotions auto-execute when OPA checks pass; IAM, VPC, and database mutations require explicit approval.',
    lines: [
      'package infraxen.release',
      '',
      'default allow = false',
      '',
      'allow {',
      '  input.opa_violations == 0',
      '  input.destructive_changes == 0',
      '  input.approvals >= 1',
      '}',
    ],
    rules: [
      'Auto-approve safe canary rollouts',
      'Escalate IAM, VPC & RDS mutations',
      'Automatic rollback on SLO breach',
    ],
  },
  3: {
    label: 'Level 3: Policy-Bounded',
    badge: 'Level 3 · Policy-Bounded',
    title: 'Policy-Bounded Autonomy',
    desc: 'Full automated drift reconciliation, canary promotion, and rollback strictly within verified Rego compliance and error-budget bounds.',
    lines: [
      'package infraxen.release',
      '',
      'default allow = false',
      '',
      'allow {',
      '  input.opa_violations == 0',
      '  input.slo_error_rate < 0.001',
      '  input.auto_rollback_armed == true',
      '}',
    ],
    rules: [
      'Self-healing drift reconciliation',
      'SLO-gated 10% -> 100% promotion',
      'Immutable cryptographic audit ledger',
    ],
  },
} as const;

type AutonomyLevel = 1 | 2 | 3;

export function GovernanceSection() {
  const [level, setLevel] = useState<AutonomyLevel>(2);
  const [hoveredLevel, setHoveredLevel] = useState<AutonomyLevel | null>(null);

  const active = AUTONOMY_DATA[level];

  return (
    <section id="section-governance" className="border-t border-hairline bg-surface py-24 lg:py-28">
      <div className="max-w-7xl mx-auto px-6 lg:px-8">
        <MotionReveal className="flex flex-col lg:flex-row lg:items-end justify-between gap-6 mb-10">
          <div>
            <div className="font-mono text-[11px] font-medium uppercase tracking-[0.12em] text-ink-muted mb-3">
              Governance &amp; Guardrails
            </div>
            <h2 className="font-display text-3xl sm:text-[38px] font-bold tracking-[-0.03em] leading-[1.12] text-ink">
              Autonomy bounded by deterministic policy.
            </h2>
          </div>

          <div className="overflow-x-auto max-w-full pb-1 -mb-1">
            <div
              className="relative inline-flex items-center bg-canvas border border-hairline rounded-lg p-[3px] text-[12.5px] font-medium whitespace-nowrap"
              onMouseLeave={() => setHoveredLevel(null)}
            >
              {([1, 2, 3] as AutonomyLevel[]).map((lvl) => {
                const isSelected = level === lvl;
                const isGhost = hoveredLevel === lvl && !isSelected;

                return (
                  <button
                    key={lvl}
                    type="button"
                    onClick={() => setLevel(lvl)}
                    onMouseEnter={() => setHoveredLevel(lvl)}
                    className={cn(
                      'relative px-3.5 py-2 rounded-md transition-colors cursor-pointer',
                      isSelected ? 'text-white font-semibold' : 'text-ink-muted hover:text-ink',
                    )}
                  >
                    {isGhost && (
                      <motion.span
                        layoutId="autonomy-ghost"
                        transition={{ type: 'spring', stiffness: 380, damping: 30 }}
                        className="absolute inset-0 rounded-md pointer-events-none"
                        style={{ backgroundColor: 'var(--hover-pill-bg)' }}
                      />
                    )}
                    {isSelected && (
                      <motion.span
                        layoutId="autonomy-pill"
                        transition={{ type: 'spring', stiffness: 360, damping: 28 }}
                        className="absolute inset-0 rounded-md bg-accent pointer-events-none"
                      />
                    )}
                    <span className="relative z-10">{AUTONOMY_DATA[lvl].label}</span>
                  </button>
                );
              })}
            </div>
          </div>
        </MotionReveal>

        <MotionReveal>
          <TiltSpotlightCard className="rounded-2xl bg-canvas border border-hairline surface-card overflow-hidden mb-8">
            <div className="relative z-10 grid grid-cols-1 lg:grid-cols-12">
              <div className="lg:col-span-7 p-7 lg:p-8 border-b lg:border-b-0 lg:border-r border-hairline bg-subtle">
                <div className="flex items-center justify-between mb-3.5">
                  <span className="font-mono text-[11.5px] font-medium text-ink-muted">
                    opa/policies/release_guard.rego
                  </span>
                  <span className="badge-neutral font-mono text-[11px] px-2.5 py-0.5 rounded font-medium">
                    {active.badge}
                  </span>
                </div>
                <div className="bg-canvas border border-hairline rounded-lg p-4 font-mono text-[12.5px] leading-6 overflow-x-auto">
                  {active.lines.map((line, i) => (
                    <div key={`${level}-${i}`} className="flex">
                      <span className="w-7 text-ink-muted select-none tabular-nums">{i + 1}</span>
                      <span
                        className={cn(
                          'whitespace-pre',
                          line.startsWith('package') ||
                            line.startsWith('default') ||
                            line.startsWith('allow')
                            ? 'text-ink font-medium'
                            : 'text-ink-body',
                        )}
                      >
                        {line || ' '}
                      </span>
                    </div>
                  ))}
                </div>
              </div>

              <div className="lg:col-span-5 p-7 lg:p-8 flex flex-col justify-between bg-surface">
                <div>
                  <h3 className="font-display text-[18px] font-semibold tracking-[-0.02em] text-ink mb-2.5">
                    {active.title}
                  </h3>
                  <p className="text-[14px] text-ink-body leading-[1.65] mb-6">{active.desc}</p>
                  <div className="space-y-3 font-mono text-[12px] text-ink-body">
                    {active.rules.map((r) => (
                      <div key={r} className="flex items-center gap-2">
                        <span className="w-1.5 h-1.5 rounded-full bg-ink shrink-0" />
                        <span>{r}</span>
                      </div>
                    ))}
                  </div>
                </div>
                <div className="mt-7 pt-4 border-t border-hairline flex items-center justify-between font-mono text-[11.5px]">
                  <span className="text-ink-muted">Audit Trail: Immutable WORM</span>
                  <span className="text-[#22C55E] font-medium">Enforced</span>
                </div>
              </div>
            </div>
          </TiltSpotlightCard>
        </MotionReveal>

        <div className="flex flex-wrap items-center justify-between gap-4">
          <div className="flex flex-wrap items-center gap-2 font-mono text-xs">
            {['SOC 2 Type II', 'ISO 27001', 'FedRAMP', 'GDPR', 'EU DORA'].map((badge) => (
              <span
                key={badge}
                className="tactile-chip px-3 py-1.5 rounded-md bg-canvas border border-hairline text-ink font-medium cursor-default"
              >
                {badge}
              </span>
            ))}
          </div>

          <Link
            to="/app/validation"
            className="footer-link group text-[13px] font-semibold tracking-[-0.01em] text-ink hover:text-ink-body transition-colors flex items-center gap-1.5"
          >
            <span>Inspect live compliance in Console IDE</span>
            <ArrowRight className="w-3.5 h-3.5 group-hover:translate-x-0.5 transition-transform" />
          </Link>
        </div>
      </div>
    </section>
  );
}
