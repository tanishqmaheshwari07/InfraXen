import { useEffect, useMemo, useRef, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Activity,
  Bell,
  Boxes,
  Building2,
  ChevronDown,
  CloudCog,
  History,
  LayoutDashboard,
  Lightbulb,
  LogOut,
  Menu,
  Network,
  PanelLeft,
  PanelRight,
  Settings,
  ShieldCheck,
  X,
} from 'lucide-react';
import { Link, NavLink, Outlet, useLocation, useNavigate } from 'react-router-dom';
import { ResourceExplorerPane } from '@/components/ide/ResourceExplorerPane';
import { ResourceInspectorPane } from '@/components/ide/ResourceInspectorPane';
import { ResourceDetailsDrawer } from '@/components/inventory/ResourceDetailsDrawer';
import { Badge, type BadgeVariant } from '@/components/ui';
import { useDialogFocusTrap } from '@/hooks/useDialogFocusTrap';
import { useIsDesktopLg } from '@/hooks/useMediaQuery';
import { useOrganizationRole } from '@/hooks/useOrganizationRole';
import { useOrganizationSyncStatuses } from '@/hooks/useOrganizationSyncStatuses';
import { cn } from '@/lib/cn';
import { authService } from '@/services/authService';
import { cloudConnectionService } from '@/services/cloudConnectionService';
import { dashboardService, type CloudConnectionSummary } from '@/services/dashboardService';
import { organizationService } from '@/services/organizationService';
import { useAuthStore } from '@/stores/authStore';
import { useToastStore } from '@/stores/toastStore';
import { useUiStore } from '@/stores/uiStore';

const RAIL_ITEMS = [
  { to: '/app', label: 'Console & CLI', icon: LayoutDashboard, end: true },
  { to: '/app/topology', label: 'Topology', icon: Network },
  { to: '/app/resources', label: 'Inventory', icon: Boxes },
  { to: '/app/connections', label: 'Cloud Connections', icon: CloudCog },
  { to: '/app/validation', label: 'Graph Validation', icon: ShieldCheck },
  { to: '/app/insights', label: 'Insights', icon: Lightbulb },
  { to: '/app/sync-history', label: 'Sync History', icon: History },
  { to: '/app/settings', label: 'Organization Settings', icon: Settings },
] as const;

function syncBadgeVariant(status: string): BadgeVariant {
  switch (status.toUpperCase()) {
    case 'SUCCESS':
      return 'success';
    case 'QUEUED':
    case 'IN_PROGRESS':
      return 'warning';
    case 'FAILED':
      return 'danger';
    default:
      return 'neutral';
  }
}

export function AppShell() {
  const {
    mobileNavOpen,
    setMobileNavOpen,
    explorerOpen,
    toggleExplorer,
    inspectorOpen,
    toggleInspector,
    mobileInspectorOpen,
    setMobileInspectorOpen,
    selectedInspectorResourceId,
    setSelectedInspectorResourceId,
  } = useUiStore();

  const isDesktopLg = useIsDesktopLg();
  const { user, activeOrganizationId, setActiveOrganizationId, refreshToken, clearSession } =
    useAuthStore();
  const showToast = useToastStore((s) => s.showToast);
  const location = useLocation();
  const navigate = useNavigate();
  const queryClient = useQueryClient();

  const [activityOpen, setActivityOpen] = useState(false);
  const [profileOpen, setProfileOpen] = useState(false);
  const [switchingOrg, setSwitchingOrg] = useState(false);
  const activityRef = useRef<HTMLDivElement | null>(null);
  const profileRef = useRef<HTMLDivElement | null>(null);
  const pendingOrgSwitchRef = useRef<string | null>(null);
  const mobileNavDialogRef = useDialogFocusTrap(mobileNavOpen, () => setMobileNavOpen(false));

  const {
    data: organizations = [],
    isLoading: orgsLoading,
    isError: orgsError,
    refetch: refetchOrgs,
  } = useQuery({
    queryKey: ['organizations'],
    queryFn: dashboardService.getOrganizations,
  });

  const activeOrg = organizations.find((o) => o.id === activeOrganizationId) ?? null;
  const { role } = useOrganizationRole(activeOrg?.id ?? null);

  const { data: connections = [] } = useQuery({
    queryKey: ['cloud-connections', activeOrg?.id ?? null],
    queryFn: () => cloudConnectionService.getConnections(activeOrg!.id),
    enabled: Boolean(activeOrg?.id),
    retry: false,
  });

  const connectionsById = useMemo(() => {
    const map = new Map<string, CloudConnectionSummary>();
    connections.forEach((c) => map.set(c.id, c));
    return map;
  }, [connections]);

  const {
    alerts: syncAlerts,
    activeSyncs,
    failedSyncs,
    isLoadingAny: syncActivityLoading,
    errorCount: syncStatusErrorCount,
    refetchAll: refetchSyncActivity,
  } = useOrganizationSyncStatuses(activeOrg?.id ?? null, connections);

  const hasActiveSync = activeSyncs.length > 0;
  const hasFailedSync = failedSyncs.length > 0;

  const currentSection = RAIL_ITEMS.find((item) =>
    'end' in item && item.end
      ? location.pathname === item.to
      : location.pathname.startsWith(item.to),
  );

  async function handleOrganizationChange(nextOrgId: string) {
    if (!nextOrgId || nextOrgId === activeOrganizationId) return;
    setSwitchingOrg(true);
    try {
      const switched = await organizationService.switchOrganization(nextOrgId);
      setSelectedInspectorResourceId(null);
      setMobileInspectorOpen(false);
      if (location.search) {
        pendingOrgSwitchRef.current = switched.organizationId;
        navigate(location.pathname, { replace: true });
      } else {
        pendingOrgSwitchRef.current = null;
        setActiveOrganizationId(switched.organizationId);
      }
      void queryClient.invalidateQueries({ queryKey: ['organizations'] });
      showToast(`Environment switched to ${switched.name}`);
    } catch {
      void refetchOrgs();
    } finally {
      setSwitchingOrg(false);
    }
  }

  useEffect(() => {
    if (pendingOrgSwitchRef.current && !location.search) {
      const nextOrgId = pendingOrgSwitchRef.current;
      pendingOrgSwitchRef.current = null;
      setActiveOrganizationId(nextOrgId);
    }
  }, [location.search, setActiveOrganizationId]);

  useEffect(() => {
    if (organizations.length > 0) {
      const exists = organizations.some((o) => o.id === activeOrganizationId);
      if (!activeOrganizationId || !exists) {
        setActiveOrganizationId(organizations[0].id);
      }
    }
  }, [organizations, activeOrganizationId, setActiveOrganizationId]);

  // If viewport crosses lg upward while mobile drawer was open, hand off cleanly to desktop Inspector
  useEffect(() => {
    if (isDesktopLg && mobileInspectorOpen) {
      setMobileInspectorOpen(false);
    }
  }, [isDesktopLg, mobileInspectorOpen, setMobileInspectorOpen]);

  useEffect(() => {
    function handleOutsideClick(event: MouseEvent) {
      if (activityRef.current && !activityRef.current.contains(event.target as Node)) {
        setActivityOpen(false);
      }
      if (profileRef.current && !profileRef.current.contains(event.target as Node)) {
        setProfileOpen(false);
      }
    }
    function handleEscape(event: KeyboardEvent) {
      if (event.key === 'Escape') {
        setActivityOpen(false);
        setProfileOpen(false);
        setMobileNavOpen(false);
      }
    }
    document.addEventListener('mousedown', handleOutsideClick);
    window.addEventListener('keydown', handleEscape);
    return () => {
      document.removeEventListener('mousedown', handleOutsideClick);
      window.removeEventListener('keydown', handleEscape);
    };
  }, [setMobileNavOpen]);

  async function handleLogout() {
    const tokenToRevoke = refreshToken;
    clearSession();
    navigate('/login', { replace: true });
    if (tokenToRevoke) {
      try {
        await authService.logout(tokenToRevoke);
      } catch {
        // Local session already cleared
      }
    }
  }

  return (
    <div className="h-screen w-screen bg-canvas text-ink flex flex-col overflow-hidden">
      {/* TOP 44px STATUS BAR — Single uncluttered workspace header */}
      <header className="h-11 bg-surface border-b border-hairline px-3 flex items-center justify-between gap-3 shrink-0 z-40">
        <div className="flex items-center gap-2.5 min-w-0">
          <button
            type="button"
            onClick={() => setMobileNavOpen(true)}
            aria-label="Open navigation menu"
            className="md:hidden w-7 h-7 rounded bg-subtle border border-hairline text-ink-body hover:text-ink flex items-center justify-center cursor-pointer shrink-0"
          >
            <Menu className="w-3.5 h-3.5" />
          </button>

          <Link
            to="/"
            className="px-2.5 py-1 rounded bg-subtle hover:bg-muted border border-hairline text-xs font-medium text-ink transition-colors shrink-0"
          >
            &larr; Landing
          </Link>

          <div className="h-4 w-[1px] bg-hairline hidden sm:block shrink-0" />

          {/* Active Organization Selector */}
          <div className="hidden sm:flex items-center gap-1.5 bg-subtle border border-hairline rounded px-2 py-1">
            <Building2 className="w-3 h-3 text-ink-muted shrink-0" />
            {orgsLoading ? (
              <span className="font-mono text-[11px] text-ink-muted px-1">Loading...</span>
            ) : orgsError ? (
              <button
                type="button"
                onClick={() => void refetchOrgs()}
                className="font-mono text-[11px] text-danger hover:underline cursor-pointer"
              >
                Retry orgs
              </button>
            ) : organizations.length > 0 ? (
              <select
                aria-label="Select organization"
                disabled={switchingOrg}
                value={activeOrganizationId ?? ''}
                onChange={(e) => void handleOrganizationChange(e.target.value)}
                className="bg-transparent font-mono text-[11px] font-medium text-ink outline-none cursor-pointer max-w-[175px] truncate disabled:opacity-60"
              >
                {organizations.map((org) => (
                  <option key={org.id} value={org.id}>
                    {org.name}
                  </option>
                ))}
              </select>
            ) : (
              <Link to="/app/settings" className="font-mono text-[11px] text-workspace hover:underline">
                Create org
              </Link>
            )}
          </div>

          <div className="h-4 w-[1px] bg-hairline hidden md:block shrink-0" />

          {/* Context Breadcrumb */}
          <div className="hidden md:flex items-center gap-1.5 font-mono text-[11px] min-w-0">
            <span className="text-ink-muted truncate">{activeOrg?.slug ?? 'workspace'}</span>
            <span className="text-ink-muted">/</span>
            <h1 className="text-ink font-semibold truncate">
              {currentSection?.label ?? 'Console'}
            </h1>
            {role && (
              <span className="ml-1 px-1.5 py-0.5 rounded bg-canvas border border-hairline text-[9.5px] text-ink-body uppercase">
                {role}
              </span>
            )}
          </div>
        </div>

        {/* Right Controls */}
        <div className="flex items-center gap-2 shrink-0">
          {!isDesktopLg && selectedInspectorResourceId && (
            <button
              type="button"
              onClick={() => setMobileInspectorOpen(true)}
              className="lg:hidden px-2.5 py-1 rounded bg-subtle hover:bg-muted border border-hairline font-mono text-[10.5px] text-ink cursor-pointer"
            >
              Inspector
            </button>
          )}

          {/* Real Sync Activity Popover (Replaces static 0-unread bell stub) */}
          <div ref={activityRef} className="relative">
            <button
              type="button"
              onClick={() => {
                setActivityOpen((prev) => !prev);
                setProfileOpen(false);
              }}
              aria-label="Sync activity status"
              aria-expanded={activityOpen}
              className="relative w-7 h-7 rounded bg-subtle hover:bg-muted border border-hairline text-ink-body hover:text-ink flex items-center justify-center transition-colors cursor-pointer"
            >
              <Bell className="w-3.5 h-3.5" />
              {(hasActiveSync || hasFailedSync) && (
                <span
                  className={cn(
                    'absolute -top-0.5 -right-0.5 w-2 h-2 rounded-full ring-2 ring-surface',
                    hasActiveSync ? 'bg-[#F59E0B]' : 'bg-[#DC2626]',
                  )}
                />
              )}
            </button>

            {activityOpen && (
              <div className="absolute right-0 mt-2 w-80 rounded-xl bg-surface border border-hairline float-card p-3.5 z-50 space-y-2.5">
                <div className="flex items-center justify-between pb-2 border-b border-hairline">
                  <span className="font-display text-xs font-semibold text-ink flex items-center gap-1.5">
                    <Activity className="w-3.5 h-3.5 text-ink-muted" />
                    <span>Live Sync Activity</span>
                  </span>
                  <Link
                    to="/app/sync-history"
                    onClick={() => setActivityOpen(false)}
                    className="font-mono text-[10px] text-workspace hover:underline"
                  >
                    History &rarr;
                  </Link>
                </div>

                {syncActivityLoading && syncAlerts.length === 0 ? (
                  <p className="text-xs text-ink-muted py-2 text-center">
                    Checking connection sync statuses...
                  </p>
                ) : syncStatusErrorCount > 0 && syncAlerts.length === 0 ? (
                  <div className="rounded-lg bg-warning-bg border border-warning-border p-2.5 flex items-center justify-between gap-2">
                    <span className="text-[11px] text-warning">
                      Could not check {syncStatusErrorCount} connection status
                      {syncStatusErrorCount === 1 ? '' : 'es'}.
                    </span>
                    <button
                      type="button"
                      onClick={() => refetchSyncActivity()}
                      className="font-mono text-[10.5px] text-ink underline cursor-pointer shrink-0"
                    >
                      Retry
                    </button>
                  </div>
                ) : syncAlerts.length === 0 ? (
                  <p className="text-xs text-ink-body py-2 text-center">
                    All connected syncs idle — no active or failed discovery jobs.
                  </p>
                ) : (
                  <div className="space-y-1.5 max-h-56 overflow-y-auto custom-scroll">
                    {syncAlerts.map(({ connection, sync }) => (
                      <Link
                        key={connection.id}
                        to={`/app/sync-history?cloudConnectionId=${encodeURIComponent(connection.id)}`}
                        onClick={() => setActivityOpen(false)}
                        className="block rounded-lg bg-canvas border border-hairline hover:border-hairline-strong p-2.5 space-y-1 transition-colors"
                      >
                        <div className="flex items-center justify-between gap-2">
                          <span className="text-xs font-medium text-ink truncate">
                            {connection.connectionName}
                          </span>
                          <Badge variant={syncBadgeVariant(sync?.syncStatus ?? '')} dot>
                            {sync?.syncStatus}
                          </Badge>
                        </div>
                        {sync?.syncError && (
                          <p className="text-[11px] text-danger line-clamp-2">{sync.syncError}</p>
                        )}
                      </Link>
                    ))}
                  </div>
                )}

                {syncStatusErrorCount > 0 && syncAlerts.length > 0 && (
                  <div className="pt-1 flex items-center justify-between text-[10.5px] text-warning">
                    <span>
                      {syncStatusErrorCount} connection status check
                      {syncStatusErrorCount === 1 ? '' : 's'} unavailable
                    </span>
                    <button
                      type="button"
                      onClick={() => refetchSyncActivity()}
                      className="font-mono underline cursor-pointer"
                    >
                      Retry
                    </button>
                  </div>
                )}
              </div>
            )}
          </div>

          {/* Account Menu */}
          <div ref={profileRef} className="relative">
            <button
              type="button"
              onClick={() => {
                setProfileOpen((prev) => !prev);
                setActivityOpen(false);
              }}
              aria-label="Account menu"
              aria-expanded={profileOpen}
              className="flex items-center gap-1.5 pl-1.5 pr-2 h-7 rounded bg-subtle hover:bg-muted border border-hairline transition-colors cursor-pointer"
            >
              <div className="w-5 h-5 rounded-full bg-accent text-white font-display text-[10px] font-semibold flex items-center justify-center">
                {user?.name ? user.name.charAt(0).toUpperCase() : 'I'}
              </div>
              <span className="hidden md:inline font-mono text-[11px] font-medium text-ink max-w-[115px] truncate">
                {user?.name ?? 'Engineer'}
              </span>
              <ChevronDown className="w-3 h-3 text-ink-muted" />
            </button>

            {profileOpen && (
              <div className="absolute right-0 mt-2 w-56 rounded-xl bg-surface border border-hairline float-card p-2 z-50">
                <div className="px-2.5 py-2 border-b border-hairline mb-1">
                  <div className="text-xs font-semibold text-ink truncate">
                    {user?.name ?? 'Authenticated User'}
                  </div>
                  <div className="font-mono text-[10.5px] text-ink-muted truncate">
                    {user?.email ?? ''}
                  </div>
                </div>
                <Link
                  to="/app/settings"
                  onClick={() => setProfileOpen(false)}
                  className="flex items-center gap-2 px-2.5 py-1.5 rounded-lg text-xs text-ink-body hover:text-ink hover:bg-subtle transition-colors"
                >
                  <Settings className="w-3.5 h-3.5" />
                  <span>Organization Settings</span>
                </Link>
                <button
                  type="button"
                  onClick={handleLogout}
                  className="w-full flex items-center gap-2 px-2.5 py-1.5 rounded-lg text-xs text-danger hover:bg-danger-bg transition-colors cursor-pointer mt-0.5"
                >
                  <LogOut className="w-3.5 h-3.5" />
                  <span>Sign Out</span>
                </button>
              </div>
            )}
          </div>
        </div>
      </header>

      {/* MAIN IDE BODY */}
      <div className="flex-1 flex min-h-0 overflow-hidden">
        {/* LEFT 48px FLAT MONOCHROME ICON RAIL (Primary Console Navigation) */}
        <aside className="hidden md:flex w-12 bg-surface border-r border-hairline flex-col items-center justify-between py-2 shrink-0 z-30">
          <nav aria-label="Console workspaces" className="flex flex-col items-center w-full gap-1">
            {RAIL_ITEMS.map((item) => {
              const Icon = item.icon;
              return (
                <NavLink
                  key={item.to}
                  to={item.to}
                  end={'end' in item ? item.end : false}
                  aria-label={item.label}
                  className={({ isActive }) =>
                    cn(
                      'rail-btn w-full h-10 flex items-center justify-center border-l-2 transition-colors',
                      isActive
                        ? 'border-accent text-ink bg-subtle'
                        : 'border-transparent text-ink-muted hover:text-ink hover:bg-subtle',
                    )
                  }
                >
                  <Icon className="w-4 h-4" />
                  <span className="rail-tooltip">{item.label}</span>
                </NavLink>
              );
            })}
          </nav>

          <div className="flex flex-col items-center gap-1.5">
            <button
              type="button"
              onClick={toggleExplorer}
              aria-label="Toggle Explorer"
              aria-pressed={explorerOpen}
              className={cn(
                'rail-btn w-8 h-8 rounded flex items-center justify-center cursor-pointer transition-colors',
                explorerOpen
                  ? 'text-ink bg-subtle'
                  : 'text-ink-muted hover:text-ink hover:bg-subtle',
              )}
            >
              <PanelLeft className="w-3.5 h-3.5" />
              <span className="rail-tooltip">Explorer</span>
            </button>
            <button
              type="button"
              onClick={toggleInspector}
              aria-label="Toggle Inspector"
              aria-pressed={inspectorOpen}
              className={cn(
                'rail-btn w-8 h-8 rounded flex items-center justify-center cursor-pointer transition-colors',
                inspectorOpen
                  ? 'text-ink bg-subtle'
                  : 'text-ink-muted hover:text-ink hover:bg-subtle',
              )}
            >
              <PanelRight className="w-3.5 h-3.5" />
              <span className="rail-tooltip">Inspector</span>
            </button>
          </div>
        </aside>

        {/* LEFT COLLAPSIBLE RESOURCE EXPLORER (250px) */}
        {explorerOpen && (
          <aside className="w-[250px] bg-surface border-r border-hairline flex-col shrink-0 hidden md:flex min-h-0">
            <ResourceExplorerPane
              key={activeOrganizationId ?? 'no-org'}
              organizationId={activeOrganizationId}
            />
          </aside>
        )}

        {/* CENTER WORKSPACE (Freed vertical height: no redundant route ribbon) */}
        <main className="flex-1 min-w-0 min-h-0 overflow-y-auto custom-scroll p-4 lg:p-6 bg-canvas">
          <Outlet key={activeOrganizationId ?? 'no-org'} />
        </main>

        {/* RIGHT RESOURCE INSPECTOR DRAWER (300px desktop lg+ only) */}
        {inspectorOpen && (
          <aside className="w-[300px] bg-surface border-l border-hairline flex-col shrink-0 hidden lg:flex min-h-0 overflow-hidden">
            <ResourceInspectorPane
              key={activeOrganizationId ?? 'no-org'}
              organizationId={activeOrganizationId}
            />
          </aside>
        )}
      </div>

      {/* MOBILE NAVIGATION DRAWER */}
      {mobileNavOpen && (
        <div className="fixed inset-0 z-50 md:hidden flex">
          <div
            onClick={() => setMobileNavOpen(false)}
            aria-hidden="true"
            className="fixed inset-0 bg-slate-900/25 backdrop-blur-[2px]"
          />
          <aside
            ref={mobileNavDialogRef}
            role="dialog"
            aria-modal="true"
            aria-label="Workspace navigation"
            tabIndex={-1}
            className="relative z-10 w-72 bg-surface border-r border-hairline flex flex-col outline-none"
          >
            <div className="h-12 px-4 border-b border-hairline flex items-center justify-between">
              <span className="font-display text-sm font-bold text-ink">InfraXen Console</span>
              <button
                type="button"
                onClick={() => setMobileNavOpen(false)}
                aria-label="Close navigation menu"
                className="w-7 h-7 rounded text-ink-muted hover:text-ink hover:bg-subtle flex items-center justify-center cursor-pointer"
              >
                <X className="w-4 h-4" />
              </button>
            </div>

            <div className="px-3 pt-3 pb-2 border-b border-hairline space-y-2">
              <div className="font-mono text-[10px] font-semibold uppercase tracking-wider text-ink-muted">
                Active Organization
              </div>
              {organizations.length > 0 ? (
                <select
                  aria-label="Select organization (mobile)"
                  disabled={switchingOrg}
                  value={activeOrganizationId ?? ''}
                  onChange={(e) => {
                    void handleOrganizationChange(e.target.value);
                    setMobileNavOpen(false);
                  }}
                  className="w-full h-9 rounded-lg bg-canvas border border-hairline px-2.5 text-xs font-medium text-ink outline-none"
                >
                  {organizations.map((org) => (
                    <option key={org.id} value={org.id}>
                      {org.name}
                    </option>
                  ))}
                </select>
              ) : (
                <Link
                  to="/app/settings"
                  onClick={() => setMobileNavOpen(false)}
                  className="block text-xs font-medium text-workspace hover:underline"
                >
                  Create organization
                </Link>
              )}
            </div>

            <nav className="flex-1 p-3 space-y-1 overflow-y-auto">
              {RAIL_ITEMS.map((item) => {
                const Icon = item.icon;
                return (
                  <NavLink
                    key={item.to}
                    to={item.to}
                    end={'end' in item ? item.end : false}
                    onClick={() => setMobileNavOpen(false)}
                    className={({ isActive }) =>
                      cn(
                        'flex items-center gap-2.5 px-3 py-2 rounded-lg text-xs font-medium transition-colors',
                        isActive
                          ? 'bg-subtle text-ink border border-hairline font-semibold'
                          : 'text-ink-body hover:text-ink hover:bg-subtle border border-transparent',
                      )
                    }
                  >
                    <Icon className="w-4 h-4 shrink-0" />
                    <span>{item.label}</span>
                  </NavLink>
                );
              })}
            </nav>

            <div className="p-3 border-t border-hairline">
              <button
                type="button"
                onClick={handleLogout}
                className="w-full flex items-center gap-2.5 px-3 py-2 rounded-lg text-xs font-medium text-danger hover:bg-danger-bg transition-colors cursor-pointer"
              >
                <LogOut className="w-4 h-4" />
                <span>Sign Out</span>
              </button>
            </div>
          </aside>
        </div>
      )}

      {/* UNIFIED MOBILE / TABLET RESOURCE DRAWER (Only below lg; never renders alongside lg+ inspector) */}
      {!isDesktopLg && activeOrganizationId && (
        <ResourceDetailsDrawer
          open={mobileInspectorOpen && Boolean(selectedInspectorResourceId)}
          organizationId={activeOrganizationId}
          resourceId={selectedInspectorResourceId}
          connectionsById={connectionsById}
          onClose={() => setMobileInspectorOpen(false)}
        />
      )}
    </div>
  );
}
