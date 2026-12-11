import { useRef, useState, type KeyboardEvent, type MouseEvent } from 'react';
import { useMotionValue, useReducedMotion, useSpring } from 'framer-motion';
import { Link } from 'react-router-dom';
import { MotionReveal, TiltSpotlightCard } from '@/components/motion/MotionPrimitives';
import { cn } from '@/lib/cn';
import { useToastStore } from '@/stores/toastStore';

const STORY_NODES = [
  {
    step: 'Spec Input',
    title: 'eks-core-us-east-1',
    sub: 'Terraform v1.9 HCL',
    detail: 'Parses HCL modules & resolves remote state.',
  },
  {
    step: 'Verification',
    title: 'OPA & Plan Engine',
    sub: '',
    detail: 'Evaluates 42 Rego security & cost rules.',
  },
  {
    step: 'Output',
    title: 'Live Topology',
    sub: '12/12 Nodes Healthy',
    detail: 'Streams real-time dependency graph to Console IDE.',
  },
] as const;

const RING_CIRCUMFERENCE = 402.12;
const HOLD_DURATION_MS = 1200;

export function WorkflowStoriesSection() {
  const prefersReduced = useReducedMotion();
  const showToast = useToastStore((s) => s.showToast);

  const [selectedStoryIdx, setSelectedStoryIdx] = useState(0);

  // Hold-to-promote 3D sphere state
  const sphereBtnRef = useRef<HTMLButtonElement | null>(null);
  const sphereElRef = useRef<HTMLDivElement | null>(null);
  const rafRef = useRef<number | null>(null);
  const startTimeRef = useRef<number | null>(null);
  const [holding, setHolding] = useState(false);
  const [promoted, setPromoted] = useState(false);
  const [dashOffset, setDashOffset] = useState(RING_CIRCUMFERENCE);

  const magX = useSpring(useMotionValue(0), { stiffness: 260, damping: 20 });
  const magY = useSpring(useMotionValue(0), { stiffness: 260, damping: 20 });

  function handleSphereMove(e: MouseEvent<HTMLButtonElement>) {
    if (!sphereBtnRef.current || !sphereElRef.current) return;
    const r = sphereBtnRef.current.getBoundingClientRect();
    const px = ((e.clientX - r.left) / (r.width || 1)) * 100;
    const py = ((e.clientY - r.top) / (r.height || 1)) * 100;
    sphereElRef.current.style.setProperty('--sx', `${Math.max(15, Math.min(85, px)).toFixed(1)}%`);
    sphereElRef.current.style.setProperty('--sy', `${Math.max(15, Math.min(85, py)).toFixed(1)}%`);
    if (!prefersReduced) {
      magX.set(((px - 50) / 50) * 4.5);
      magY.set(((py - 50) / 50) * 4.5);
    }
  }

  function handleSphereLeave() {
    if (sphereElRef.current) {
      sphereElRef.current.style.setProperty('--sx', '32%');
      sphereElRef.current.style.setProperty('--sy', '28%');
    }
    magX.set(0);
    magY.set(0);
    cancelHold();
  }

  function startHold() {
    if (promoted) return;
    setHolding(true);
    startTimeRef.current = performance.now();

    const step = (now: number) => {
      const elapsed = now - (startTimeRef.current ?? now);
      const ratio = Math.min(1, elapsed / HOLD_DURATION_MS);
      setDashOffset(Number((RING_CIRCUMFERENCE * (1 - ratio)).toFixed(2)));
      if (ratio < 1) {
        rafRef.current = requestAnimationFrame(step);
      } else {
        setHolding(false);
        setPromoted(true);
        showToast('Canary promoted to 100% production traffic. SLO verified.');
        setTimeout(() => {
          setPromoted(false);
          setDashOffset(RING_CIRCUMFERENCE);
        }, 3500);
      }
    };

    rafRef.current = requestAnimationFrame(step);
  }

  function cancelHold() {
    if (rafRef.current) {
      cancelAnimationFrame(rafRef.current);
      rafRef.current = null;
    }
    setHolding(false);
    if (!promoted) setDashOffset(RING_CIRCUMFERENCE);
  }

  function handleSphereKeyDown(e: KeyboardEvent<HTMLButtonElement>) {
    if ((e.key === ' ' || e.key === 'Enter') && !e.repeat) {
      e.preventDefault();
      startHold();
    }
  }

  function handleSphereKeyUp(e: KeyboardEvent<HTMLButtonElement>) {
    if (e.key === ' ' || e.key === 'Enter') {
      cancelHold();
    }
  }

  return (
    <section className="border-t border-hairline bg-canvas py-24 lg:py-32 space-y-28 lg:space-y-36">
      {/* Story 1: 3-Node Connected Workflow Diagram */}
      <MotionReveal className="max-w-7xl mx-auto px-6 lg:px-8 grid grid-cols-1 lg:grid-cols-12 gap-12 items-center">
        <div className="lg:col-span-5">
          <h2 className="font-display text-3xl sm:text-[42px] font-bold tracking-[-0.03em] leading-[1.12] text-balance">
            <span className="text-ink">Turn infrastructure specs</span>
            <span className="text-ink-muted block mt-1">into deterministic pipelines</span>
          </h2>
        </div>

        <div className="lg:col-span-7">
          <TiltSpotlightCard className="rounded-2xl bg-surface border border-hairline float-card p-6 sm:p-10">
            <div className="relative z-10 flex flex-col sm:flex-row items-center justify-between gap-4">
              <svg
                className="hidden sm:block absolute inset-x-12 top-1/2 -translate-y-1/2 w-[calc(100%-6rem)] h-6 pointer-events-none z-0"
                preserveAspectRatio="none"
                aria-hidden="true"
              >
                <line
                  x1="0"
                  y1="12"
                  x2="100%"
                  y2="12"
                  stroke="var(--border-strong)"
                  strokeWidth="1.5"
                  className="topo-edge-animated"
                />
              </svg>

              {STORY_NODES.map((node, idx) => (
                <button
                  key={node.step}
                  type="button"
                  onClick={() => setSelectedStoryIdx(idx)}
                  style={{
                    borderColor:
                      selectedStoryIdx === idx ? 'var(--accent-primary)' : 'var(--border-hairline)',
                  }}
                  className={cn(
                    'tactile-chip relative z-10 w-full sm:w-[190px] text-left rounded-xl border p-4 cursor-pointer',
                    idx === 1 ? 'bg-subtle' : 'bg-canvas',
                  )}
                >
                  <div className="font-mono text-[10px] uppercase tracking-wider text-ink-muted mb-1.5">
                    {node.step}
                  </div>
                  <div className="font-mono text-xs font-semibold text-ink flex items-center justify-between">
                    <span>{node.title}</span>
                    {idx === 2 && <span className="text-[#22C55E]">&rarr;</span>}
                  </div>
                  {idx === 1 ? (
                    <div className="mt-2 h-1.5 w-full bg-muted rounded-full overflow-hidden">
                      <div className="h-full w-4/5 bg-[#22C55E] rounded-full" />
                    </div>
                  ) : (
                    <div className="text-[11px] text-ink-muted mt-1">{node.sub}</div>
                  )}
                </button>
              ))}
            </div>

            <div className="relative z-10 mt-6 pt-4 border-t border-hairline font-mono text-[11.5px] text-ink-body flex items-center justify-between gap-3">
              <span>
                Selected:{' '}
                <strong className="text-ink">{STORY_NODES[selectedStoryIdx].step}</strong> —{' '}
                {STORY_NODES[selectedStoryIdx].detail}
              </span>
              <span className="text-[#22C55E] shrink-0">1.2s</span>
            </div>
          </TiltSpotlightCard>
        </div>
      </MotionReveal>

      {/* Story 2: Spec Input + Embedded Dark Mini-Terminal/Cluster Card */}
      <MotionReveal className="max-w-7xl mx-auto px-6 lg:px-8 grid grid-cols-1 lg:grid-cols-12 gap-12 items-center">
        <div className="lg:col-span-5">
          <h2 className="font-display text-3xl sm:text-[42px] font-bold tracking-[-0.03em] leading-[1.12] text-balance mb-5">
            <span className="text-ink">Deploy and govern cloud stacks</span>
            <span className="text-ink-muted block mt-1">without script sprawl.</span>
          </h2>
          <p className="text-[15.5px] text-ink-body leading-[1.65] max-w-md">
            Declare what your service requires. Let the control plane plan, policy-check, deploy,
            and authenticate every workload.
          </p>
        </div>

        <div className="lg:col-span-7">
          <TiltSpotlightCard className="rounded-2xl bg-surface border border-hairline float-card p-6 sm:p-8">
            <div className="relative z-10 grid grid-cols-1 sm:grid-cols-12 gap-6 items-center">
              <div className="sm:col-span-7 space-y-3">
                <span className="inline-block font-mono text-[11px] px-2.5 py-1 rounded-md bg-subtle border border-hairline text-ink font-medium">
                  infra-prod.hcl
                </span>
                <div className="p-3.5 rounded-lg bg-canvas border border-hairline font-mono text-[11.5px] text-ink-body">
                  cluster = &quot;prod-us-east-1&quot;
                  <br />
                  replicas = 3 · multi_az = true
                </div>
                <div className="p-3.5 rounded-lg bg-canvas border border-hairline font-mono text-[11.5px] text-ink-body">
                  opa_policy = &quot;soc2_strict&quot;
                  <br />
                  canary_step = &quot;10% -&gt; 100%&quot;
                </div>
              </div>

              <div className="sm:col-span-5 rounded-xl bg-[#09090B] text-[#FAFAFA] border border-[#262626] p-5 flex flex-col justify-between min-h-[210px]">
                <div>
                  <div className="flex items-center justify-between mb-3">
                    <span className="font-display text-sm font-bold">Cluster Ready</span>
                    <span className="w-2 h-2 rounded-full bg-[#22C55E]" />
                  </div>
                  <div className="font-mono text-[11px] text-[#A1A1AA] space-y-1.5">
                    <div>env: prod-us-east-1</div>
                    <div>nodes: 12 Healthy</div>
                    <div>opa: 42/42 Passed</div>
                  </div>
                </div>
                <Link
                  to="/app/topology"
                  className="mt-5 w-full py-2 px-3 rounded-full bg-[#FAFAFA] hover:bg-[#E4E4E7] text-[#000000] text-xs font-semibold text-center transition-colors block"
                >
                  Open Topology
                </Link>
              </div>
            </div>
          </TiltSpotlightCard>
        </div>
      </MotionReveal>

      {/* Story 3: Iconic Cursor-Lit Hold-to-Promote 3D Sphere Control Card */}
      <MotionReveal className="max-w-7xl mx-auto px-6 lg:px-8 grid grid-cols-1 lg:grid-cols-12 gap-12 items-center">
        <div className="lg:col-span-5">
          <h2 className="font-display text-3xl sm:text-[42px] font-bold tracking-[-0.03em] leading-[1.12] text-balance mb-5">
            <span className="text-ink">Promote releases safely</span>
            <span className="text-ink-muted block mt-1">and verify SLOs in real time</span>
          </h2>
          <p className="text-[15.5px] text-ink-body leading-[1.65] max-w-md">
            Press and hold to promote verified canary traffic to 100%, or jump directly into
            topology, inventory, pipelines, and CLI.
          </p>
        </div>

        <div className="lg:col-span-7 flex justify-center lg:justify-end">
          <TiltSpotlightCard className="w-full max-w-[340px] rounded-[28px] bg-surface border border-hairline float-card p-6">
            <div className="relative z-10">
              <div className="flex items-center justify-between font-mono text-[11px] mb-6">
                <span className="badge-emerald px-2.5 py-0.5 rounded-full font-medium">
                  99.98% SLO
                </span>
                <span className={promoted ? 'text-[#22C55E] font-semibold' : 'text-ink-muted'}>
                  {promoted ? 'Promoted 100%' : 'Canary 25%'}
                </span>
              </div>

              {/* Hold-to-Promote Sphere */}
              <div className="flex flex-col items-center justify-center my-4">
                <button
                  ref={sphereBtnRef}
                  type="button"
                  aria-label="Hold to promote canary to 100%"
                  onMouseMove={handleSphereMove}
                  onMouseLeave={handleSphereLeave}
                  onMouseDown={startHold}
                  onMouseUp={cancelHold}
                  onTouchStart={(e) => {
                    e.preventDefault();
                    startHold();
                  }}
                  onTouchEnd={cancelHold}
                  onTouchCancel={cancelHold}
                  onKeyDown={handleSphereKeyDown}
                  onKeyUp={handleSphereKeyUp}
                  className="relative w-36 h-36 rounded-full flex items-center justify-center cursor-pointer select-none focus-visible:outline-2 focus-visible:outline-offset-4 focus-visible:outline-accent"
                >
                  <svg
                    className="absolute inset-0 w-full h-full -rotate-90 pointer-events-none"
                    viewBox="0 0 144 144"
                    aria-hidden="true"
                  >
                    <circle
                      cx="72"
                      cy="72"
                      r="64"
                      fill="none"
                      stroke="var(--border-hairline)"
                      strokeWidth="3"
                    />
                    <circle
                      cx="72"
                      cy="72"
                      r="64"
                      fill="none"
                      stroke="#22C55E"
                      strokeWidth="3.5"
                      strokeLinecap="round"
                      strokeDasharray={RING_CIRCUMFERENCE}
                      strokeDashoffset={dashOffset}
                    />
                  </svg>
                  <div
                    ref={sphereElRef}
                    style={{
                      transform: prefersReduced
                        ? undefined
                        : holding
                          ? 'scale(0.93)'
                          : `translate3d(${magX.get()}px, ${magY.get()}px, 0)`,
                    }}
                    className={cn(
                      'hold-sphere w-28 h-28 rounded-full flex items-center justify-center',
                      holding && 'holding',
                    )}
                  >
                    <span className="font-mono text-[10px] font-semibold uppercase tracking-wider text-ink pointer-events-none">
                      {promoted ? '100% Live' : 'Hold to Promote'}
                    </span>
                  </div>
                </button>
                <span className="font-mono text-[10.5px] text-ink-muted mt-3">
                  Press &amp; hold 1.2s to promote 100%
                </span>
              </div>

              {/* Quick-Action Rows */}
              <div className="mt-6 pt-4 border-t border-hairline space-y-1">
                {[
                  { label: 'Inspect Topology', dot: 'bg-ink', to: '/app/topology' },
                  { label: 'Audit Inventory', dot: 'bg-[#22C55E]', to: '/app/resources' },
                  { label: 'Run Sync & Validation', dot: 'bg-[#F59E0B]', to: '/app/validation' },
                  { label: 'Open Console CLI', dot: 'bg-ink-muted', to: '/app' },
                ].map((row) => (
                  <Link
                    key={row.label}
                    to={row.to}
                    className="group w-full px-3 py-2.5 rounded-lg hover:bg-subtle text-left text-xs font-medium text-ink flex items-center justify-between transition-colors"
                  >
                    <span className="flex items-center gap-2.5">
                      <span className={cn('w-1.5 h-1.5 rounded-full', row.dot)} />
                      {row.label}
                    </span>
                    <span className="font-mono text-[10px] text-ink-muted group-hover:translate-x-0.5 transition-transform">
                      &rarr;
                    </span>
                  </Link>
                ))}
              </div>
            </div>
          </TiltSpotlightCard>
        </div>
      </MotionReveal>
    </section>
  );
}
