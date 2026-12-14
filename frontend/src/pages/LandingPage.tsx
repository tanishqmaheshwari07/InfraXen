import { lazy, Suspense, useRef, useState } from 'react';
import { motion } from 'framer-motion';
import { ArrowRight, Menu, X } from 'lucide-react';
import { Link, useNavigate } from 'react-router-dom';
import { BrandMark } from '@/components/BrandMark';
import { ConveyorPipelineSection } from '@/components/landing/ConveyorPipelineSection';
import { FeatureAccordionSection } from '@/components/landing/FeatureAccordionSection';
import { GovernanceSection } from '@/components/landing/GovernanceSection';
import { WorkflowStoriesSection } from '@/components/landing/WorkflowStoriesSection';
import { MagneticButton, MotionReveal } from '@/components/motion/MotionPrimitives';
import { SafeErrorBoundary } from '@/components/ui/RouteErrorBoundary';
import { useToastStore } from '@/stores/toastStore';

const HeroOrbitalScene = lazy(() =>
  import('@/components/three/HeroOrbitalScene').then((m) => ({
    default: m.HeroOrbitalScene,
  })),
);

const NAV_LINKS = [
  { href: '#section-pipeline', label: 'Pipeline' },
  { href: '#section-workflow', label: 'Workflow' },
  { href: '#section-architecture', label: 'Architecture' },
  { href: '#section-governance', label: 'Governance' },
] as const;

const KPI_ITEMS = [
  { val: '< 8.4s', label: 'Median Deploy' },
  { val: '99.98%', label: 'SLO Health' },
  { val: '0', label: 'Unaudited Mutations' },
  { val: '42', label: 'OPA Policies' },
  { val: '142', label: 'Managed Nodes', spanClass: 'col-span-2 sm:col-span-1' },
] as const;

const INTENT_SUGGESTIONS = [
  {
    label: 'Multi-AZ EKS + RDS',
    prompt:
      'Deploy a multi-AZ EKS 1.31 cluster with encrypted RDS Postgres 16 and private VPC endpoints',
    svc: 'eks-rds-stack',
  },
  {
    label: 'Zero-Downtime Canary',
    prompt:
      'Configure progressive 10% -> 50% -> 100% canary rollout with automatic SLO rollback',
    svc: 'canary-router',
  },
  {
    label: 'OPA Drift Audit',
    prompt:
      'Run continuous OPA Rego policy evaluation and auto-reconcile out-of-band AWS console edits',
    svc: 'opa-drift-guard',
  },
  {
    label: 'VPC Peering Mesh',
    prompt:
      'Provision cross-region VPC peering mesh between us-east-1 and eu-west-1 with strict security groups',
    svc: 'vpc-mesh-core',
  },
  {
    label: 'SOC 2 Guardrails',
    prompt: 'Enforce SOC 2 Type II & EU DORA compliance gates with immutable WORM audit logging',
    svc: 'soc2-enforcer',
  },
  {
    label: 'Redis Cluster Failover',
    prompt:
      'Deploy multi-AZ ElastiCache Redis cluster with in-transit TLS and sub-second failover',
    svc: 'redis-ha-sync',
  },
  {
    label: 'WAF Edge Rules',
    prompt: 'Attach AWS WAFv2 OWASP core rule sets to global ALB ingress with rate-limiting',
    svc: 'edge-waf-rules',
  },
] as const;

export function LandingPage() {
  const navigate = useNavigate();
  const showToast = useToastStore((s) => s.showToast);
  const heroSectionRef = useRef<HTMLElement | null>(null);

  const [mobileMenuOpen, setMobileMenuOpen] = useState(false);
  const [hoveredNav, setHoveredNav] = useState<string | null>(null);
  const [hoveredKpi, setHoveredKpi] = useState<number | null>(null);

  const [intentText, setIntentText] = useState('');
  const [lastIntentSvc, setLastIntentSvc] = useState('eks-rds-stack');
  const [externalTrigger, setExternalTrigger] = useState<{
    serviceName: string;
    seq: number;
  } | null>(null);

  function executeIntentToConveyor() {
    setExternalTrigger((prev) => ({
      serviceName: lastIntentSvc,
      seq: (prev?.seq ?? 0) + 1,
    }));
    document.getElementById('section-pipeline')?.scrollIntoView({
      behavior: 'smooth',
      block: 'start',
    });
  }

  return (
    <div className="min-h-screen w-full bg-canvas text-ink antialiased">
      {/* A. STICKY MINIMALIST NAVBAR WITH SHARED-ELEMENT SPRING HOVER PILL */}
      <header className="sticky top-0 z-40 w-full glass-surface border-b">
        <div className="max-w-7xl mx-auto px-6 lg:px-8 h-16 flex items-center justify-between gap-4">
          <Link
            to="/"
            className="focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-accent rounded-md"
          >
            <BrandMark />
          </Link>

          <nav
            className="hidden md:flex items-center relative p-1 text-[13.5px] font-medium tracking-[-0.01em] text-ink-body"
            onMouseLeave={() => setHoveredNav(null)}
          >
            {NAV_LINKS.map((link) => (
              <a
                key={link.href}
                href={link.href}
                onMouseEnter={() => setHoveredNav(link.href)}
                className="relative px-3.5 py-1.5 rounded-full hover:text-ink transition-colors"
              >
                {hoveredNav === link.href && (
                  <motion.span
                    layoutId="nav-hover-pill"
                    transition={{ type: 'spring', stiffness: 360, damping: 30 }}
                    className="absolute inset-0 rounded-full pointer-events-none"
                    style={{
                      backgroundColor: 'var(--hover-pill-bg)',
                      border: '1px solid var(--hover-pill-border)',
                    }}
                  />
                )}
                <span className="relative z-10">{link.label}</span>
              </a>
            ))}
          </nav>

          <div className="flex items-center gap-2.5">
            <MagneticButton
              onClick={() => navigate('/login')}
              className="hidden sm:inline-flex px-4 py-2 rounded-full bg-surface hover:bg-subtle border border-hairline hover:border-hairline-strong text-[13px] font-medium text-ink transition-colors"
            >
              Sign In
            </MagneticButton>

            <MagneticButton
              onClick={() => navigate('/app')}
              className="group hidden sm:inline-flex px-4 py-2 rounded-full bg-accent hover:bg-accent-hover text-white text-[13px] font-semibold tracking-[-0.01em] transition-colors"
              innerClassName="gap-1.5"
            >
              <span>Open Console IDE</span>
              <ArrowRight className="w-3.5 h-3.5 group-hover:translate-x-0.5 transition-transform" />
            </MagneticButton>

            <button
              type="button"
              onClick={() => setMobileMenuOpen((prev) => !prev)}
              aria-label="Toggle navigation menu"
              className="md:hidden w-9 h-9 rounded-lg bg-surface border border-hairline text-ink-body hover:text-ink flex items-center justify-center cursor-pointer"
            >
              {mobileMenuOpen ? <X className="w-4 h-4" /> : <Menu className="w-4 h-4" />}
            </button>
          </div>
        </div>

        {mobileMenuOpen && (
          <div className="md:hidden border-t border-hairline bg-surface px-6 py-4 space-y-3">
            <nav className="flex flex-col space-y-2 text-sm font-medium text-ink-body">
              {NAV_LINKS.map((link) => (
                <a
                  key={link.href}
                  href={link.href}
                  onClick={() => setMobileMenuOpen(false)}
                  className="py-1.5 hover:text-ink transition-colors"
                >
                  {link.label}
                </a>
              ))}
            </nav>
            <div className="pt-3 border-t border-hairline flex items-center gap-2.5">
              <Link
                to="/login"
                onClick={() => setMobileMenuOpen(false)}
                className="flex-1 py-2 rounded-full bg-surface border border-hairline text-center text-xs font-medium text-ink"
              >
                Sign In
              </Link>
              <Link
                to="/app"
                onClick={() => setMobileMenuOpen(false)}
                className="flex-1 py-2 rounded-full bg-accent text-center text-xs font-semibold text-white"
              >
                Open Console IDE
              </Link>
            </div>
          </div>
        )}
      </header>

      {/* B. HERO SECTION WITH THREE.JS RAYCASTED ORBITAL SPHERES */}
      <section
        id="hero-section"
        ref={heroSectionRef}
        className="relative overflow-hidden border-b border-hairline"
      >
        <SafeErrorBoundary fallback={null}>
          <Suspense fallback={null}>
            <HeroOrbitalScene containerRef={heroSectionRef} />
          </Suspense>
        </SafeErrorBoundary>
        <div className="hero-vignette absolute inset-0 pointer-events-none z-[1]" />

        <div className="relative z-10 max-w-7xl mx-auto px-6 lg:px-8 pt-28 pb-20 sm:pt-36 sm:pb-24">
          <div className="max-w-3xl mx-auto text-center">
            <div className="inline-flex items-center gap-2 px-3.5 py-1 rounded-full bg-surface border border-hairline surface-card mb-7">
              <span className="w-1.5 h-1.5 rounded-full bg-[#22C55E]" />
              <span className="font-mono text-[11px] font-medium text-ink-body tracking-[0.06em]">
                INFRAXEN CONTROL PLANE · V2.4.2
              </span>
            </div>

            <h1 className="font-display text-4xl sm:text-[56px] lg:text-[66px] font-bold tracking-[-0.035em] leading-[1.04] text-ink text-balance mb-6">
              A control plane for deterministic cloud delivery.
            </h1>

            <p className="text-base sm:text-[18px] text-ink-body leading-[1.6] tracking-[-0.01em] max-w-[580px] mx-auto text-pretty mb-10">
              Unify multi-region Kubernetes topology, declarative Terraform state, and OPA-gated
              CI/CD pipelines inside one calm engineering workspace.
            </p>

            <div className="flex flex-col items-center justify-center gap-4">
              <MagneticButton
                onClick={() => navigate('/app')}
                className="group px-7 py-3.5 rounded-full bg-accent hover:bg-accent-hover text-white text-sm font-semibold tracking-[-0.01em] transition-colors inline-flex items-center"
                innerClassName="gap-2"
              >
                <span>Launch Console IDE</span>
                <ArrowRight className="w-3.5 h-3.5 group-hover:translate-x-0.5 transition-transform" />
              </MagneticButton>
              <a
                href="#section-workflow"
                className="footer-link text-[13px] font-medium text-ink-muted hover:text-ink transition-colors"
              >
                See How It Works
              </a>
            </div>
          </div>

          {/* 5-Column Hairline-Bordered Telemetry KPI Bento Bar */}
          <MotionReveal>
            <div
              className="mt-20 sm:mt-24 rounded-xl border border-hairline bg-surface surface-card overflow-hidden divide-y sm:divide-y-0 sm:divide-x divide-hairline grid grid-cols-2 sm:grid-cols-3 lg:grid-cols-5"
              onMouseLeave={() => setHoveredKpi(null)}
            >
              {KPI_ITEMS.map((kpi, idx) => (
                <div
                  key={kpi.label}
                  onMouseEnter={() => setHoveredKpi(idx)}
                  className={`relative p-5 group ${'spanClass' in kpi ? kpi.spanClass : ''}`}
                >
                  {hoveredKpi === idx && (
                    <motion.div
                      layoutId="kpi-hover-highlight"
                      transition={{ type: 'spring', stiffness: 340, damping: 28 }}
                      className="absolute inset-0 pointer-events-none z-0"
                      style={{ backgroundColor: 'var(--hover-pill-bg)' }}
                    />
                  )}
                  <div className="relative z-10 font-mono text-2xl font-semibold text-ink tabular-nums tracking-[-0.02em] group-hover:-translate-y-0.5 transition-transform">
                    {kpi.val}
                  </div>
                  <div className="relative z-10 text-xs font-medium text-ink-muted mt-1.5">
                    {kpi.label}
                  </div>
                </div>
              ))}
            </div>
          </MotionReveal>
        </div>
      </section>

      {/* C. INTERACTIVE INFRASTRUCTURE INTENT SANDBOX */}
      <section id="section-workflow" className="max-w-4xl mx-auto px-6 lg:px-8 py-24 lg:py-32">
        <MotionReveal>
          <h2 className="font-display text-3xl sm:text-[40px] font-bold tracking-[-0.03em] leading-[1.12] text-ink mb-3">
            What infrastructure do you want to ship?
          </h2>
          <p className="text-[15.5px] text-ink-body leading-[1.6] max-w-xl mb-8">
            Describe the cluster topology, rollout policy, or cloud workflow you want to provision
            and govern.
          </p>

          <div className="border-b border-hairline focus-within:border-hairline-strong pb-4 transition-colors">
            <textarea
              id="intent-textarea"
              rows={2}
              value={intentText}
              onChange={(e) => setIntentText(e.target.value)}
              placeholder="e.g. Deploy a multi-AZ EKS cluster with RDS Postgres and strict OPA egress policies"
              className="w-full bg-transparent font-display text-xl sm:text-2xl font-medium tracking-[-0.02em] text-ink placeholder:text-ink-muted/65 outline-none resize-none leading-snug"
            />

            {intentText.trim().length > 0 && (
              <div className="mt-4 flex flex-wrap items-center justify-between gap-3">
                <span className="font-mono text-[11px] text-ink-muted">
                  Deterministic HCL + OPA Rego validation ready
                </span>
                <div className="flex items-center gap-3">
                  <Link
                    to="/app/resources"
                    className="footer-link text-xs font-medium text-ink-body hover:text-ink transition-colors"
                  >
                    Open Spec in IDE
                  </Link>
                  <MagneticButton
                    onClick={executeIntentToConveyor}
                    className="group px-4 py-2 rounded-full bg-accent hover:bg-accent-hover text-white text-xs font-semibold transition-colors inline-flex items-center"
                    innerClassName="gap-1.5"
                  >
                    <span>Generate Spec &amp; Trigger Pipeline</span>
                    <ArrowRight className="w-3 h-3 group-hover:translate-x-0.5 transition-transform" />
                  </MagneticButton>
                </div>
              </div>
            )}
          </div>

          <div className="mt-6 flex flex-wrap gap-2.5">
            {INTENT_SUGGESTIONS.map((item) => (
              <button
                key={item.label}
                type="button"
                onClick={() => {
                  setIntentText(item.prompt);
                  setLastIntentSvc(item.svc);
                  document.getElementById('intent-textarea')?.focus();
                }}
                className="tactile-chip px-4 py-2 rounded-full bg-surface hover:bg-subtle border border-hairline text-xs font-medium text-ink-body hover:text-ink cursor-pointer surface-card"
              >
                {item.label}
              </button>
            ))}
          </div>
        </MotionReveal>
      </section>

      {/* D. 5-STAGE LIFECYCLE STEPPER & LIVE CONTINUOUS DELIVERY CONVEYOR */}
      <ConveyorPipelineSection externalTrigger={externalTrigger} />

      {/* E. SYNCHRONIZED 5-ITEM SPLIT FEATURE ACCORDION */}
      <FeatureAccordionSection />

      {/* F. THREE TWO-TONE EDITORIAL WORKFLOW STORIES */}
      <WorkflowStoriesSection />

      {/* G. GOVERNANCE & GUARDRAILS */}
      <GovernanceSection />

      {/* H. FINAL CENTERED CONVERSION CTA */}
      <section className="border-t border-hairline bg-canvas py-24 lg:py-32">
        <MotionReveal className="max-w-2xl mx-auto px-6 text-center">
          <div className="w-11 h-11 rounded-xl bg-surface border border-hairline surface-card flex items-center justify-center mx-auto mb-6 text-ink">
            <svg width="20" height="20" viewBox="0 0 24 24" fill="none" aria-hidden="true">
              <path
                d="M12 2.5L20.5 7.25V16.75L12 21.5L3.5 16.75V7.25L12 2.5Z"
                stroke="currentColor"
                strokeWidth="1.8"
              />
              <path d="M12 7.5L16.5 10.1V15.3L12 17.9L7.5 15.3V10.1L12 7.5Z" fill="currentColor" />
            </svg>
          </div>
          <h2 className="font-display text-3xl sm:text-[44px] font-bold tracking-[-0.03em] leading-[1.1] text-ink mb-4">
            Ready to ship deterministically?
          </h2>
          <p className="text-[15.5px] text-ink-body leading-[1.6] max-w-md mx-auto mb-9">
            Connect your cloud accounts, verify every Terraform plan against OPA policies, and
            deploy with confidence.
          </p>
          <div className="flex flex-wrap items-center justify-center gap-3">
            <MagneticButton
              onClick={() => navigate('/app')}
              className="px-7 py-3.5 rounded-full bg-accent hover:bg-accent-hover text-white text-sm font-semibold transition-colors"
            >
              Launch Console IDE
            </MagneticButton>
            <MagneticButton
              onClick={() => navigate('/login')}
              className="px-7 py-3.5 rounded-full bg-surface hover:bg-subtle border border-hairline hover:border-hairline-strong text-ink text-sm font-medium transition-colors"
            >
              Sign In
            </MagneticButton>
          </div>
        </MotionReveal>
      </section>

      {/* ARCHITECTURAL 12-COLUMN FOOTER */}
      <footer className="border-t border-hairline bg-surface pt-16 pb-12 sm:pt-20 sm:pb-14">
        <div className="max-w-7xl mx-auto px-6 lg:px-8">
          <div className="grid grid-cols-1 lg:grid-cols-12 gap-12 lg:gap-8">
            <div className="lg:col-span-4 max-w-sm">
              <Link to="/" className="inline-flex items-center gap-2.5">
                <BrandMark />
              </Link>
              <p className="text-sm leading-relaxed text-ink-body mt-4 text-pretty">
                Deterministic cloud delivery, live topology control, and policy-bounded automation
                for modern infrastructure teams.
              </p>
              <button
                type="button"
                onClick={() =>
                  showToast('All 3 regional control planes operational · 99.98% 30-day uptime.')
                }
                className="tactile-chip mt-6 inline-flex items-center gap-2 px-3 py-1.5 rounded-md bg-canvas hover:bg-subtle border border-hairline font-mono text-[11px] text-ink-body cursor-pointer"
              >
                <span className="w-1.5 h-1.5 rounded-full bg-[#22C55E] shrink-0" />
                <span>All Control Planes Operational</span>
                <span className="text-ink-muted tabular-nums ml-1">99.98%</span>
              </button>
            </div>

            <div className="lg:col-span-8 grid grid-cols-2 sm:grid-cols-4 gap-8">
              <div>
                <h4 className="font-mono text-[11px] font-semibold uppercase tracking-[0.12em] text-ink-muted mb-4">
                  Platform
                </h4>
                <ul className="space-y-2.5 text-[13.5px] text-ink-body">
                  <li>
                    <a href="#section-pipeline" className="footer-link hover:text-ink">
                      Delivery Pipeline
                    </a>
                  </li>
                  <li>
                    <Link to="/app/topology" className="footer-link hover:text-ink">
                      Topology Graph
                    </Link>
                  </li>
                  <li>
                    <Link to="/app/resources" className="footer-link hover:text-ink">
                      Resource Inventory
                    </Link>
                  </li>
                  <li>
                    <Link to="/app" className="footer-link hover:text-ink">
                      Console IDE
                    </Link>
                  </li>
                </ul>
              </div>

              <div>
                <h4 className="font-mono text-[11px] font-semibold uppercase tracking-[0.12em] text-ink-muted mb-4">
                  Governance
                </h4>
                <ul className="space-y-2.5 text-[13.5px] text-ink-body">
                  <li>
                    <a href="#section-governance" className="footer-link hover:text-ink">
                      Policy Engine (OPA)
                    </a>
                  </li>
                  <li>
                    <a href="#section-governance" className="footer-link hover:text-ink">
                      Autonomy Tiers
                    </a>
                  </li>
                  <li>
                    <Link to="/app/validation" className="footer-link hover:text-ink">
                      Graph Validation
                    </Link>
                  </li>
                  <li>
                    <Link to="/app/sync-history" className="footer-link hover:text-ink">
                      Sync Audit History
                    </Link>
                  </li>
                </ul>
              </div>

              <div>
                <h4 className="font-mono text-[11px] font-semibold uppercase tracking-[0.12em] text-ink-muted mb-4">
                  Architecture
                </h4>
                <ul className="space-y-2.5 text-[13.5px] text-ink-body">
                  <li>
                    <a href="#section-architecture" className="footer-link hover:text-ink">
                      Core Architecture
                    </a>
                  </li>
                  <li>
                    <Link to="/app/connections" className="footer-link hover:text-ink">
                      Cloud Connections
                    </Link>
                  </li>
                  <li>
                    <Link to="/app/settings" className="footer-link hover:text-ink">
                      Tenant &amp; RBAC
                    </Link>
                  </li>
                </ul>
              </div>

              <div>
                <h4 className="font-mono text-[11px] font-semibold uppercase tracking-[0.12em] text-ink-muted mb-4">
                  Systems
                </h4>
                <ul className="space-y-2.5 text-[13.5px] text-ink-body">
                  <li>
                    <button
                      type="button"
                      onClick={() =>
                        showToast('Release v2.4.2: OPA Rego v0.68, Cosign v2, EU DORA pack.')
                      }
                      className="footer-link hover:text-ink cursor-pointer"
                    >
                      Release v2.4.2
                    </button>
                  </li>
                  <li>
                    <a href="#section-governance" className="footer-link hover:text-ink">
                      Security &amp; SOC 2
                    </a>
                  </li>
                  <li>
                    <Link to="/login" className="footer-link hover:text-ink">
                      Sign In
                    </Link>
                  </li>
                </ul>
              </div>
            </div>
          </div>

          <div className="mt-14 pt-7 border-t border-hairline flex flex-col sm:flex-row items-start sm:items-center justify-between gap-4">
            <div className="flex flex-wrap items-center gap-x-3 gap-y-1.5 text-xs text-ink-muted">
              <span>&copy; 2026 InfraXen Systems Inc. All rights reserved.</span>
              <span className="text-hairline-strong hidden sm:inline">&middot;</span>
              <button
                type="button"
                onClick={() => showToast('Privacy: Customer state remains strictly in-VPC.')}
                className="footer-link hover:text-ink cursor-pointer"
              >
                Privacy
              </button>
              <span className="text-hairline-strong">&middot;</span>
              <button
                type="button"
                onClick={() => showToast('Terms: Enterprise 99.98% uptime SLA.')}
                className="footer-link hover:text-ink cursor-pointer"
              >
                Terms
              </button>
              <span className="text-hairline-strong">&middot;</span>
              <button
                type="button"
                onClick={() =>
                  showToast('Security: SOC 2 Type II, ISO 27001, FedRAMP & EU DORA.')
                }
                className="footer-link hover:text-ink cursor-pointer"
              >
                Security
              </button>
            </div>
            <div className="font-mono text-[11px] text-ink-muted tabular-nums flex items-center gap-3">
              <span>us-east-1 &middot; eu-west-1 &middot; ap-south-1</span>
              <span className="h-3 w-[1px] bg-hairline" />
              <span className="text-ink-body font-medium">v2.4.2</span>
            </div>
          </div>
        </div>
      </footer>
    </div>
  );
}
