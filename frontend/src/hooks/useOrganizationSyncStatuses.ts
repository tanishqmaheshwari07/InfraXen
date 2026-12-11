import { useMemo } from 'react';
import { useQueries } from '@tanstack/react-query';
import { cloudConnectionService } from '@/services/cloudConnectionService';
import type { CloudConnectionSummary, SyncStatusSummary } from '@/services/dashboardService';

export interface ConnectionSyncEntry {
  connection: CloudConnectionSummary;
  sync: SyncStatusSummary | undefined;
  isLoading: boolean;
  isError: boolean;
}

export function useOrganizationSyncStatuses(
  organizationId: string | null,
  connections: CloudConnectionSummary[],
) {
  const queries = useQueries({
    queries: connections.map((conn) => ({
      queryKey: ['sync-status', organizationId, conn.id] as const,
      queryFn: () => cloudConnectionService.getSyncStatus(organizationId!, conn.id),
      enabled: Boolean(organizationId),
      retry: false,
      refetchInterval: (query: { state: { data?: SyncStatusSummary } }) => {
        const s = query.state.data?.syncStatus;
        return s === 'QUEUED' || s === 'IN_PROGRESS' ? 2500 : false;
      },
    })),
  });

  const entries: ConnectionSyncEntry[] = useMemo(
    () =>
      connections.map((conn, idx) => ({
        connection: conn,
        sync: queries[idx]?.data,
        isLoading: Boolean(queries[idx]?.isLoading),
        isError: Boolean(queries[idx]?.isError),
      })),
    [connections, queries],
  );

  const activeSyncs = useMemo(
    () =>
      entries.filter(
        (e) => e.sync?.syncStatus === 'QUEUED' || e.sync?.syncStatus === 'IN_PROGRESS',
      ),
    [entries],
  );

  const failedSyncs = useMemo(
    () => entries.filter((e) => e.sync?.syncStatus === 'FAILED'),
    [entries],
  );

  const alerts = useMemo(
    () =>
      entries.filter(
        (e) =>
          e.sync &&
          (e.sync.syncStatus === 'QUEUED' ||
            e.sync.syncStatus === 'IN_PROGRESS' ||
            e.sync.syncStatus === 'FAILED'),
      ),
    [entries],
  );

  const latestSuccessfulSync = useMemo(() => {
    let best: { timestamp: string; ms: number; connection: CloudConnectionSummary } | null = null;
    for (const entry of entries) {
      const ts = entry.sync?.lastSuccessfulSyncAt;
      if (!ts) continue;
      const ms = new Date(ts).getTime();
      if (Number.isNaN(ms)) continue;
      if (!best || ms > best.ms) {
        best = { timestamp: ts, ms, connection: entry.connection };
      }
    }
    return best;
  }, [entries]);

  const isLoadingAny = entries.some((e) => e.isLoading);
  const errorCount = entries.filter((e) => e.isError).length;

  function refetchAll() {
    queries.forEach((q) => {
      void q.refetch();
    });
  }

  return {
    entries,
    activeSyncs,
    failedSyncs,
    alerts,
    latestSuccessfulSync,
    isLoadingAny,
    errorCount,
    refetchAll,
  };
}
