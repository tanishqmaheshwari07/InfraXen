import { useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Boxes, RefreshCw } from 'lucide-react';
import { Link } from 'react-router-dom';
import { Skeleton } from '@/components/ui';
import { cn } from '@/lib/cn';
import {
  inventoryService,
  type CloudResourceItem,
  type LifecycleStatus,
} from '@/services/inventoryService';
import { useIsDesktopLg } from '@/hooks/useMediaQuery';
import { useUiStore } from '@/stores/uiStore';

type ExplorerLifecycleFilter = 'ALL' | LifecycleStatus;

const EXPLORER_LIFECYCLE_OPTIONS: Array<{ value: ExplorerLifecycleFilter; label: string }> = [
  { value: 'ACTIVE', label: 'Active' },
  { value: 'STALE', label: 'Stale' },
  { value: 'DELETED', label: 'Deleted' },
  { value: 'ALL', label: 'All' },
];

const GROUP_MAP: Record<string, 'Compute' | 'Network' | 'Data' | 'Security'> = {
  EC2_INSTANCE: 'Compute',
  VPC: 'Network',
  SUBNET: 'Network',
  NETWORK_INTERFACE: 'Network',
  ROUTE_TABLE: 'Network',
  INTERNET_GATEWAY: 'Network',
  NAT_GATEWAY: 'Network',
  EBS_VOLUME: 'Data',
  S3_BUCKET: 'Data',
  SECURITY_GROUP: 'Security',
};

const GROUPS: Array<'Compute' | 'Network' | 'Data' | 'Security'> = [
  'Compute',
  'Network',
  'Data',
  'Security',
];

function lifecycleDotClass(status: string): string {
  switch (status.toUpperCase()) {
    case 'ACTIVE':
      return 'bg-[#22C55E]';
    case 'STALE':
      return 'bg-[#F59E0B]';
    case 'DELETED':
      return 'bg-[#EF4444]';
    default:
      return 'bg-ink-muted';
  }
}

export function ResourceExplorerPane({ organizationId }: { organizationId: string | null }) {
  const [search, setSearch] = useState('');
  const [lifecycle, setLifecycle] = useState<ExplorerLifecycleFilter>('ACTIVE');
  const isDesktopLg = useIsDesktopLg();
  const { selectedInspectorResourceId, selectResource } = useUiStore();

  const { data, isLoading, isError, refetch } = useQuery({
    queryKey: ['explorer-resources', organizationId, lifecycle],
    queryFn: () =>
      inventoryService.getResources(organizationId!, {
        page: 0,
        size: 100,
        lifecycleStatus: lifecycle === 'ALL' ? undefined : lifecycle,
        sortBy: 'discoveredAt',
        direction: 'desc',
      }),
    enabled: Boolean(organizationId),
  });

  const resources = data?.content ?? [];
  const totalElements = data?.totalElements ?? 0;
  const viewAllTo =
    lifecycle === 'ALL'
      ? '/app/resources'
      : `/app/resources?lifecycleStatus=${encodeURIComponent(lifecycle)}`;

  const loadedTypeCounts = useMemo(() => {
    const counts = new Map<string, number>();
    resources.forEach((r) => counts.set(r.resourceType, (counts.get(r.resourceType) ?? 0) + 1));
    return Array.from(counts.entries()).sort((a, b) => b[1] - a[1]);
  }, [resources]);

  const filtered = useMemo(() => {
    const q = search.trim().toLowerCase();
    if (!q) return resources;
    return resources.filter((r) => {
      const name = (r.resourceName ?? '').toLowerCase();
      const type = r.resourceType.toLowerCase();
      const extId = r.externalResourceId.toLowerCase();
      return name.includes(q) || type.includes(q) || extId.includes(q);
    });
  }, [resources, search]);

  const grouped = useMemo(() => {
    const map = new Map<string, CloudResourceItem[]>();
    GROUPS.forEach((g) => map.set(g, []));
    filtered.forEach((r) => {
      const grp = GROUP_MAP[r.resourceType] ?? 'Compute';
      map.get(grp)?.push(r);
    });
    return map;
  }, [filtered]);

  return (
    <div className="flex flex-col h-full min-h-0">
      <div className="p-3 border-b border-hairline space-y-2">
        <div className="flex items-center justify-between">
          <span className="text-xs font-semibold text-ink">Resource Explorer</span>
          <span className="font-mono text-[10px] text-ink-muted tabular-nums">
            {organizationId ? `${totalElements} assets` : 'No org'}
          </span>
        </div>

        <input
          type="text"
          aria-label="Search explorer resources"
          value={search}
          onChange={(e) => setSearch(e.target.value)}
          placeholder="Filter loaded slice (max 100)..."
          className="w-full bg-canvas border border-hairline focus:border-hairline-strong rounded px-2.5 py-1.5 text-xs text-ink placeholder:text-ink-muted outline-none transition-colors"
        />

        {search.trim() && organizationId && !isLoading && (
          <div className="font-mono text-[10px] text-ink-muted">
            Matched {filtered.length} of {resources.length} loaded ({totalElements} total)
          </div>
        )}

        {/* Scoped strictly to Explorer list */}
        <div
          role="group"
          aria-label="Explorer lifecycle filter"
          className="grid grid-cols-4 gap-0.5 bg-canvas border border-hairline rounded p-0.5 font-mono text-[10px]"
        >
          {EXPLORER_LIFECYCLE_OPTIONS.map((opt) => (
            <button
              key={opt.value}
              type="button"
              onClick={() => setLifecycle(opt.value)}
              className={cn(
                'py-0.5 rounded text-center transition-colors cursor-pointer',
                lifecycle === opt.value
                  ? 'bg-accent text-white font-semibold'
                  : 'text-ink-muted hover:text-ink',
              )}
            >
              {opt.label}
            </button>
          ))}
        </div>
      </div>

      <div className="flex-1 overflow-y-auto custom-scroll p-2 space-y-3">
        {!organizationId ? (
          <div className="p-3 text-center space-y-2">
            <Boxes className="w-5 h-5 text-ink-muted mx-auto" />
            <p className="text-[11px] text-ink-muted">Select an organization to browse resources.</p>
          </div>
        ) : isLoading ? (
          <div className="space-y-2 p-1">
            <Skeleton className="h-6 w-full" />
            <Skeleton className="h-6 w-full" />
            <Skeleton className="h-6 w-full" />
            <Skeleton className="h-6 w-full" />
          </div>
        ) : isError ? (
          <div className="p-3 rounded-lg bg-danger-bg border border-danger-border space-y-2 text-center">
            <p className="text-[11px] text-danger">Failed to load explorer resources.</p>
            <button
              type="button"
              onClick={() => void refetch()}
              className="inline-flex items-center gap-1 px-2.5 py-1 rounded bg-surface border border-hairline text-[11px] text-ink cursor-pointer"
            >
              <RefreshCw className="w-3 h-3" />
              <span>Retry</span>
            </button>
          </div>
        ) : filtered.length === 0 ? (
          <div className="p-3 text-center space-y-2">
            <p className="text-[11px] text-ink-muted">
              {resources.length === 0
                ? `No ${lifecycle === 'ALL' ? '' : lifecycle + ' '}resources discovered.`
                : 'No matching resources in loaded slice.'}
            </p>
            {resources.length === 0 && (
              <Link
                to="/app/connections"
                className="inline-block font-mono text-[10.5px] text-workspace hover:underline"
              >
                Open Cloud Connections &rarr;
              </Link>
            )}
          </div>
        ) : (
          GROUPS.map((groupName) => {
            const items = grouped.get(groupName) ?? [];
            if (items.length === 0) return null;
            return (
              <div key={groupName}>
                <div className="flex items-center justify-between px-2 py-1 font-mono text-[10px] uppercase tracking-wider text-ink-muted">
                  <span>{groupName}</span>
                  <span className="tabular-nums">{items.length}</span>
                </div>
                <div className="space-y-0.5 mt-0.5">
                  {items.map((r) => {
                    const active = r.id === selectedInspectorResourceId;
                    const displayLabel = r.resourceName || r.externalResourceId;
                    return (
                      <button
                        key={r.id}
                        type="button"
                        onClick={() => selectResource(r.id, isDesktopLg)}
                        className={cn(
                          'explorer-row w-full text-left px-2.5 py-1.5 rounded font-mono text-[11px] flex items-center justify-between cursor-pointer transition-colors',
                          active
                            ? 'active-row bg-subtle text-ink font-semibold border border-hairline'
                            : 'text-ink-body hover:bg-subtle hover:text-ink border border-transparent',
                        )}
                        title={`${displayLabel} (${r.resourceType})`}
                      >
                        <span className="flex items-center gap-2 truncate">
                          <span
                            className={cn(
                              'w-1.5 h-1.5 rounded-full shrink-0',
                              lifecycleDotClass(r.lifecycleStatus),
                            )}
                          />
                          <span className="truncate">{displayLabel}</span>
                        </span>
                        <span className="text-[10px] text-ink-muted ml-1 shrink-0">
                          {r.region.slice(0, 9)}
                        </span>
                      </button>
                    );
                  })}
                </div>
              </div>
            );
          })
        )}
      </div>

      {organizationId && loadedTypeCounts.length > 0 && (
        <div className="px-2.5 py-1.5 border-t border-hairline bg-surface flex flex-wrap gap-1">
          {loadedTypeCounts.slice(0, 4).map(([type, count]) => (
            <span
              key={type}
              className="px-1.5 py-0.5 rounded bg-canvas border border-hairline font-mono text-[9.5px] text-ink-secondary"
              title={`${count} in loaded Explorer slice`}
            >
              {type}: {count}
            </span>
          ))}
        </div>
      )}

      {organizationId && resources.length > 0 && (
        <div className="p-2.5 border-t border-hairline bg-canvas text-center">
          <Link to={viewAllTo} className="font-mono text-[10px] text-workspace hover:underline">
            {totalElements > resources.length
              ? `Showing ${resources.length} of ${totalElements} · View all →`
              : `${resources.length} loaded · View all in Inventory →`}
          </Link>
        </div>
      )}
    </div>
  );
}
