import { useEffect, useRef, useState } from 'react';
import { useReducedMotion } from 'framer-motion';
import { Pause, Play, Plus } from 'lucide-react';
import { MagneticButton, MotionReveal } from '@/components/motion/MotionPrimitives';
import { cn } from '@/lib/cn';
import { useToastStore } from '@/stores/toastStore';

interface PayloadItem {
  id: number;
  name: string;
  sha: string;
  author: string;
  digest: string;
  opa: string;
  canary: string;
  lane: number;
  progress: number;
  speed: number;
}

const STAGE_META = [
  { label: 'Commit', badgeCls: 'badge-neutral', bar: '#A3A3A3' },
  { label: 'Build', badgeCls: 'badge-neutral', bar: '#A3A3A3' },
  { label: 'OPA Gate', badgeCls: 'badge-neutral', bar: '#E5E5E5' },
  { label: 'Canary 25%', badgeCls: 'badge-amber', bar: '#F59E0B' },
  { label: 'Verified', badgeCls: 'badge-emerald', bar: '#22C55E' },
] as const;

const STAGE_HEADERS = [
  {
    code: '01 · COMMIT',
    title: 'Git Push & PR Gate',
    avg: 'avg 1.4s',
    points: '1,13 10,11 19,12 28,7 38,9 51,4',
    stroke: 'currentColor',
    codeClass: 'text-ink',
  },
  {
    code: '02 · BUILD & SIGN',
    title: 'OCI Image & Cosign',
    avg: 'avg 3.2s',
    points: '1,12 12,10 22,13 33,8 42,6 51,7',
    stroke: 'currentColor',
    codeClass: 'text-ink',
  },
  {
    code: '03 · POLICY GATE',
    title: 'OPA Rego & SBOM',
    avg: 'avg 1.8s',
    points: '1,9 11,11 22,8 32,12 43,9 51,6',
    stroke: 'currentColor',
    codeClass: 'text-ink',
  },
  {
    code: '04 · CANARY ROLLOUT',
    title: 'Traffic 10% -> 100%',
    avg: 'avg 4.6s',
    points: '1,14 14,14 24,10 34,10 43,4 51,4',
    stroke: '#F59E0B',
    codeClass: 'text-[#F59E0B]',
  },
  {
    code: '05 · PROD VERIFIED',
    title: 'SLO 99.98% Healthy',
    avg: 'verified',
    points: '1,8 12,7 24,8 36,6 45,6 51,5',
    stroke: '#22C55E',
    codeClass: 'text-[#22C55E]',
  },
] as const;

const STEPPER_LABELS = ['Commit', 'Build & Sign', 'Policy Gate', 'Canary', 'Rollback'];
const LANE_TOPS = [14, 86, 158];

const INITIAL_PAYLOADS: PayloadItem[] = [
  { id: 1, name: 'auth-gateway', sha: '8f9c2a1', author: 'm.chen', digest: 'sha256:9b4e...77a1', opa: '42/42 Passed', canary: '25% Traffic', lane: 0, progress: 62, speed: 0.044 },
  { id: 2, name: 'rds-migrator', sha: '2a77f0c', author: 'r.diaz', digest: 'sha256:1d89...66b3', opa: '42/42 Passed', canary: '0% Queued', lane: 0, progress: 14, speed: 0.044 },
  { id: 3, name: 'edge-waf', sha: '9e10b4d', author: 'l.vance', digest: 'sha256:5e04...22c9', opa: '42/42 Passed', canary: 'OPA Passed', lane: 1, progress: 48, speed: 0.042 },
  { id: 4, name: 'eks-ingress', sha: '7c3e91a', author: 's.kim', digest: 'sha256:7f22...41d8', opa: '42/42 Passed', canary: '25% Traffic', lane: 2, progress: 68, speed: 0.045 },
  { id: 5, name: 'billing-api', sha: '4d2b19e', author: 'a.patel', digest: 'sha256:3c1a...90f2', opa: '42/42 Passed', canary: '100% Live', lane: 1, progress: 86, speed: 0.042 },
];

export function ConveyorPipelineSection({
  externalTrigger,
}: {
  externalTrigger: { serviceName: string; seq: number } | null;
}) {
  const prefersReduced = useReducedMotion();
  const showToast = useToastStore((s) => s.showToast);

  const [cluster, setCluster] = useState<'prod-us-east-1' | 'edge-eu-west-1'>('prod-us-east-1');
  const [paused, setPaused] = useState(false);
  const [focusedStage, setFocusedStage] = useState<number>(-1);
  const [selectedId, setSelectedId] = useState<number>(1);
  const [payloads, setPayloads] = useState<PayloadItem[]>(INITIAL_PAYLOADS);

  const sectionRef = useRef<HTMLElement | null>(null);
  const inViewRef = useRef(false);
  const hoveredRef = useRef(false);
  const pausedRef = useRef(false);
  const speedMultRef = useRef(1);
  const seqRef = useRef(6);
  const lastExternalSeqRef = useRef(0);

  useEffect(() => {
    pausedRef.current = paused;
  }, [paused]);

  function triggerDeployment(customName?: string) {
    const names = ['ledger-sync', 'checkout-svc', 'k8s-autoscaler', 'vpc-peering'];
    const authors = ['k.sharma', 'd.lin', 'e.morales', 'j.park'];
    const id = ++seqRef.current;
    const sha = Math.random().toString(16).slice(2, 9);
    const created: PayloadItem = {
      id,
      name: customName || names[id % names.length],
      sha,
      author: authors[id % authors.length],
      digest: `sha256:${sha.slice(0, 4)}...88c1`,
      opa: '42/42 Passed',
      canary: '10% Traffic',
      lane: id % 3,
      progress: 2,
      speed: 0.044,
    };

    setPayloads((prev) => {
      const next = [...prev, created];
      return next.length > 7 ? next.slice(next.length - 7) : next;
    });
    setSelectedId(id);
    showToast(`Triggered ${created.name} (#${created.sha}) into Stage 01.`);
  }

  useEffect(() => {
    if (externalTrigger && externalTrigger.seq !== lastExternalSeqRef.current) {
      lastExternalSeqRef.current = externalTrigger.seq;
      triggerDeployment(externalTrigger.serviceName);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [externalTrigger]);

  useEffect(() => {
    const el = sectionRef.current;
    if (!el || typeof IntersectionObserver === 'undefined') {
      inViewRef.current = true;
      return;
    }
    const observer = new IntersectionObserver(
      (entries) => {
        inViewRef.current = entries.some((entry) => entry.isIntersecting);
      },
      { threshold: 0.01 },
    );
    observer.observe(el);
    return () => observer.disconnect();
  }, []);

  useEffect(() => {
    if (prefersReduced) return;
    let rafId = 0;
    let lastCommitTime = performance.now();

    const tick = (now: number) => {
      rafId = requestAnimationFrame(tick);

      if (!inViewRef.current || document.hidden) {
        lastCommitTime = now;
        return;
      }

      const elapsed = now - lastCommitTime;
      if (elapsed < 40) return;
      lastCommitTime = now;

      const targetMult = hoveredRef.current ? 0.15 : 1.0;
      speedMultRef.current += (targetMult - speedMultRef.current) * 0.12;
      const frameScale = Math.min(4, elapsed / 16.67);

      if (!pausedRef.current) {
        setPayloads((prev) =>
          prev.map((p) => {
            const nextProgress = p.progress + p.speed * speedMultRef.current * frameScale;
            return {
              ...p,
              progress: nextProgress > 102 ? -8 : nextProgress,
            };
          }),
        );
      }
    };

    rafId = requestAnimationFrame(tick);
    return () => cancelAnimationFrame(rafId);
  }, [prefersReduced]);

  const stageCounts = [0, 0, 0, 0, 0];
  payloads.forEach((p) => {
    const idx = Math.min(4, Math.max(0, Math.floor(p.progress / 20)));
    stageCounts[idx] += 1;
  });

  const activeTrace = payloads.find((p) => p.id === selectedId) ?? payloads[0];

  return (
    <section
      ref={sectionRef}
      id="section-pipeline"
      className="max-w-7xl mx-auto px-6 lg:px-8 py-20 lg:py-28 border-t border-hairline"
    >
      <MotionReveal className="text-center max-w-3xl mx-auto mb-8">
        <h2 className="font-display text-3xl sm:text-[42px] font-bold tracking-[-0.03em] leading-[1.1] text-ink mb-5">
          From commit to verified production.
        </h2>

        {/* Interactive 5-Step Horizontal Arrow Stepper */}
        <div className="inline-flex flex-wrap items-center justify-center gap-y-2 gap-x-2 text-[13px] font-medium">
          {STEPPER_LABELS.map((label, idx) => {
            const active = idx === focusedStage;
            return (
              <div key={label} className="inline-flex items-center gap-2">
                <button
                  type="button"
                  onClick={() => setFocusedStage((prev) => (prev === idx ? -1 : idx))}
                  className={cn(
                    'px-2.5 py-1 rounded-md border transition-colors cursor-pointer',
                    active
                      ? 'text-ink font-semibold bg-subtle border-hairlineStrong'
                      : 'text-ink-muted hover:text-ink border-transparent',
                  )}
                >
                  {label}
                </button>
                {idx < STEPPER_LABELS.length - 1 && (
                  <span className="text-ink-muted font-mono text-xs">&rarr;</span>
                )}
              </div>
            );
          })}
        </div>
      </MotionReveal>

      {/* Elevated macOS-Styled Interactive Window */}
      <MotionReveal>
        <div className="rounded-2xl bg-surface border border-hairline float-card overflow-hidden">
          <div className="px-4 py-3 bg-subtle border-b border-hairline flex flex-wrap items-center justify-between gap-3">
            <div className="flex items-center gap-4">
              <div className="flex items-center gap-1.5" aria-hidden="true">
                <span className="w-2.5 h-2.5 rounded-full bg-[#EF4444]/85" />
                <span className="w-2.5 h-2.5 rounded-full bg-[#F59E0B]/85" />
                <span className="w-2.5 h-2.5 rounded-full bg-[#22C55E]/85" />
              </div>

              <div className="inline-flex items-center gap-1 bg-canvas border border-hairline rounded-md p-0.5 font-mono text-[11px]">
                {(['prod-us-east-1', 'edge-eu-west-1'] as const).map((c) => (
                  <button
                    key={c}
                    type="button"
                    onClick={() => {
                      setCluster(c);
                      showToast(`Live conveyor stream switched to ${c}.`);
                    }}
                    className={cn(
                      'px-2.5 py-1 rounded border cursor-pointer transition-colors',
                      cluster === c
                        ? 'bg-surface text-ink font-semibold border-hairline'
                        : 'text-ink-muted hover:text-ink border-transparent',
                    )}
                  >
                    {c}
                  </button>
                ))}
              </div>
            </div>

            <div className="flex items-center gap-2">
              <button
                type="button"
                onClick={() => setPaused((prev) => !prev)}
                className="px-3 py-1.5 rounded-md bg-surface hover:bg-muted border border-hairline text-xs font-medium text-ink transition-colors cursor-pointer flex items-center gap-1.5"
              >
                {paused ? <Play className="w-3 h-3 fill-current" /> : <Pause className="w-3 h-3" />}
                <span>{paused ? 'Resume Flow' : 'Pause Flow'}</span>
              </button>

              <MagneticButton
                onClick={() => triggerDeployment()}
                className="px-3.5 py-1.5 rounded-md bg-accent hover:bg-accent-hover text-white text-xs font-semibold transition-colors"
                innerClassName="gap-1.5"
              >
                <Plus className="w-3 h-3" />
                <span>Trigger Deployment</span>
              </MagneticButton>
            </div>
          </div>

          {/* 5-Stage Horizontal Conveyor Canvas */}
          <div className="overflow-x-auto custom-scroll dot-grid">
            <div className="min-w-[940px] relative">
              <div className="grid grid-cols-5 gap-3 p-4 border-b border-hairline bg-surface">
                {STAGE_HEADERS.map((stage, idx) => (
                  <button
                    key={stage.code}
                    type="button"
                    onClick={() => setFocusedStage((prev) => (prev === idx ? -1 : idx))}
                    style={{
                      borderColor:
                        focusedStage === idx ? 'var(--accent-primary)' : 'var(--border-hairline)',
                    }}
                    className="stage-header-card text-left bg-subtle border rounded-lg p-3 cursor-pointer"
                  >
                    <div className="flex items-center justify-between mb-1">
                      <span className={cn('font-mono text-[10px] font-semibold', stage.codeClass)}>
                        {stage.code}
                      </span>
                      <span className="font-mono text-[10px] text-ink-muted tabular-nums">
                        {stageCounts[idx]} active
                      </span>
                    </div>
                    <div className="text-xs font-semibold text-ink">{stage.title}</div>
                    <div className="flex items-end justify-between mt-2">
                      <span className="font-mono text-[10px] text-ink-muted tabular-nums">
                        {stage.avg}
                      </span>
                      <svg width="52" height="16" viewBox="0 0 52 16" fill="none" aria-hidden="true">
                        <polyline
                          points={stage.points}
                          stroke={stage.stroke}
                          className={stage.stroke === 'currentColor' ? 'text-ink-body' : undefined}
                          strokeWidth="1.5"
                          strokeLinecap="round"
                          strokeLinejoin="round"
                        />
                      </svg>
                    </div>
                  </button>
                ))}
              </div>

              {/* 3-Lane Track */}
              <div className="relative h-[236px] w-full overflow-hidden">
                <div className="absolute inset-0 grid grid-cols-5 pointer-events-none">
                  <div className="border-r border-dashed border-hairline" />
                  <div className="border-r border-dashed border-hairline" />
                  <div className="border-r border-dashed border-hairline" />
                  <div className="border-r border-dashed border-hairline" />
                  <div />
                </div>
                <div className="absolute left-0 right-0 top-[46px] h-[1px] bg-hairline pointer-events-none" />
                <div className="absolute left-0 right-0 top-[118px] h-[1px] bg-hairline pointer-events-none" />
                <div className="absolute left-0 right-0 top-[190px] h-[1px] bg-hairline pointer-events-none" />

                <div className="absolute inset-0">
                  {payloads.map((p) => {
                    const idx = Math.min(4, Math.max(0, Math.floor(p.progress / 20)));
                    const st = STAGE_META[idx];
                    const isSel = p.id === selectedId;
                    const dimmed = focusedStage !== -1 && idx !== focusedStage;
                    const pct =
                      idx === 4 ? 100 : Math.min(100, Math.round(((p.progress % 20) / 20) * 100));

                    return (
                      <button
                        key={p.id}
                        type="button"
                        onClick={() => setSelectedId(p.id)}
                        onMouseEnter={() => {
                          hoveredRef.current = true;
                        }}
                        onMouseLeave={() => {
                          hoveredRef.current = false;
                        }}
                        style={{
                          top: `${LANE_TOPS[p.lane]}px`,
                          left: `calc(${p.progress.toFixed(2)}% - 12px)`,
                          border: isSel
                            ? '1.5px solid #2563EB'
                            : '1px solid var(--border-hairline)',
                          opacity: dimmed ? 0.32 : 1,
                          zIndex: isSel ? 15 : 5,
                        }}
                        className="payload-card absolute w-[176px] text-left rounded-lg bg-surface p-2.5 cursor-pointer"
                      >
                        <div className="flex items-center justify-between gap-1 mb-1">
                          <span className="font-mono text-[11px] font-semibold text-ink truncate">
                            {p.name}
                          </span>
                          <span
                            className={cn(
                              st.badgeCls,
                              'font-mono text-[9px] px-1.5 py-0.5 rounded font-medium shrink-0',
                            )}
                          >
                            {st.label}
                          </span>
                        </div>
                        <div className="flex items-center justify-between font-mono text-[10px] text-ink-muted mb-1.5">
                          <span>#{p.sha}</span>
                          <span>{p.author}</span>
                        </div>
                        <div className="w-full h-1 bg-muted rounded-full overflow-hidden">
                          <div
                            className="h-full rounded-full"
                            style={{ width: `${pct}%`, background: st.bar }}
                          />
                        </div>
                      </button>
                    );
                  })}
                </div>
              </div>
            </div>
          </div>

          {/* Bottom Execution Trace Bar */}
          {activeTrace && (
            <div className="px-4 sm:px-6 py-3.5 bg-subtle border-t border-hairline flex flex-col lg:flex-row lg:items-center justify-between gap-3">
              <div className="flex flex-wrap items-center gap-x-6 gap-y-2 font-mono text-xs">
                <div>
                  <span className="text-ink-muted">SERVICE</span>
                  <span className="ml-1.5 font-semibold text-ink">{activeTrace.name}</span>
                </div>
                <div>
                  <span className="text-ink-muted">SHA</span>
                  <span className="ml-1.5 text-ink font-medium">{activeTrace.sha}</span>
                </div>
                <div>
                  <span className="text-ink-muted">AUTHOR</span>
                  <span className="ml-1.5 text-ink-body">{activeTrace.author}</span>
                </div>
                <div>
                  <span className="text-ink-muted">DIGEST</span>
                  <span className="ml-1.5 text-ink-body">{activeTrace.digest}</span>
                </div>
              </div>
              <div className="flex flex-wrap items-center gap-2.5 font-mono text-xs tabular-nums">
                <span className="badge-emerald px-2.5 py-1 rounded font-medium">
                  OPA: {activeTrace.opa}
                </span>
                <span className="badge-amber px-2.5 py-1 rounded font-medium">
                  Canary: {activeTrace.canary}
                </span>
                <span className="text-ink-muted font-medium pl-1">100% SLO</span>
              </div>
            </div>
          )}
        </div>
      </MotionReveal>
    </section>
  );
}
