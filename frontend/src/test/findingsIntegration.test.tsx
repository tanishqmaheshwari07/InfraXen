import { act, renderHook, waitFor } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import type { ReactNode } from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { apiClient } from '@/lib/apiClient';
import { buildFindingsQueryParams, findingsService } from '@/services/findingsService';
import {
  findingsKeys,
  useFindingDetails,
  useFindings,
  useFindingsSummary,
  useUpdateFindingStatus,
} from '@/hooks/useFindings';
import type {
  CloudFindingResponse,
  CloudFindingSummaryResponse,
  PagedResponse,
} from '@/types/findings';

function createWrapper(queryClient: QueryClient) {
  return function Wrapper({ children }: { children: ReactNode }) {
    return <QueryClientProvider client={queryClient}>{children}</QueryClientProvider>;
  };
}

const sampleFinding: CloudFindingResponse = {
  id: 'finding-1',
  organizationId: 'org-1',
  cloudConnectionId: 'conn-1',
  resourceId: 'res-1',
  ruleId: 'EBS_POTENTIALLY_UNATTACHED',
  findingType: 'COST_OBSERVATION',
  severity: 'MEDIUM',
  title: 'Potentially unattached EBS volume: vol-123',
  description: 'Review volume before manual action.',
  status: 'OPEN',
  evidence: { volumeId: 'vol-123', sizeGiB: 50 },
  firstDetectedAt: '2026-01-01T00:00:00Z',
  lastDetectedAt: '2026-01-02T00:00:00Z',
  lastEvaluatedAt: '2026-01-02T00:00:00Z',
  resolvedAt: null,
  createdAt: '2026-01-01T00:00:00Z',
  updatedAt: '2026-01-02T00:00:00Z',
};

const samplePage: PagedResponse<CloudFindingResponse> = {
  content: [sampleFinding],
  page: 0,
  size: 20,
  totalElements: 1,
  totalPages: 1,
  first: true,
  last: true,
  hasNext: false,
  hasPrevious: false,
};

const sampleSummary: CloudFindingSummaryResponse = {
  organizationId: 'org-1',
  cloudConnectionId: 'conn-1',
  totalFindings: 1,
  countsByStatus: { OPEN: 1, ACKNOWLEDGED: 0, RESOLVED: 0 },
  countsBySeverity: { INFO: 0, LOW: 0, MEDIUM: 1, HIGH: 0, CRITICAL: 0 },
};

describe('findingsService and useFindings hooks', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
  });

  it('serializes query parameters cleanly and omits empty optional filters', () => {
    expect(buildFindingsQueryParams({})).toEqual({
      page: 0,
      size: 20,
      sortBy: 'lastDetectedAt',
      direction: 'desc',
    });

    expect(
      buildFindingsQueryParams({
        cloudConnectionId: ' conn-1 ',
        resourceId: '   ',
        severity: 'HIGH',
        status: 'OPEN',
        findingType: ' TOPOLOGY_GAP ',
        ruleId: '',
        page: 2,
        size: 50,
        sortBy: 'severity',
        direction: 'asc',
      }),
    ).toEqual({
      page: 2,
      size: 50,
      sortBy: 'severity',
      direction: 'asc',
      cloudConnectionId: 'conn-1',
      severity: 'HIGH',
      status: 'OPEN',
      findingType: 'TOPOLOGY_GAP',
    });
  });

  it('constructs exact backend endpoints for list, summary, detail, and status patch', async () => {
    const getSpy = vi
      .spyOn(apiClient, 'get')
      .mockResolvedValueOnce({ data: samplePage })
      .mockResolvedValueOnce({ data: sampleSummary })
      .mockResolvedValueOnce({ data: sampleSummary })
      .mockResolvedValueOnce({ data: sampleFinding });

    const acknowledgedFinding: CloudFindingResponse = {
      ...sampleFinding,
      status: 'ACKNOWLEDGED',
    };
    const patchSpy = vi
      .spyOn(apiClient, 'patch')
      .mockResolvedValueOnce({ data: acknowledgedFinding });

    const page = await findingsService.getFindings('org-1', {
      cloudConnectionId: 'conn-1',
      severity: 'MEDIUM',
    });
    expect(page.content[0].id).toBe('finding-1');
    expect(getSpy).toHaveBeenNthCalledWith(1, '/organizations/org-1/findings', {
      params: {
        page: 0,
        size: 20,
        sortBy: 'lastDetectedAt',
        direction: 'desc',
        cloudConnectionId: 'conn-1',
        severity: 'MEDIUM',
      },
    });

    const summaryScoped = await findingsService.getFindingsSummary('org-1', 'conn-1');
    expect(summaryScoped.totalFindings).toBe(1);
    expect(getSpy).toHaveBeenNthCalledWith(2, '/organizations/org-1/findings/summary', {
      params: { cloudConnectionId: 'conn-1' },
    });

    await findingsService.getFindingsSummary('org-1');
    expect(getSpy).toHaveBeenNthCalledWith(3, '/organizations/org-1/findings/summary', undefined);

    const detail = await findingsService.getFindingDetails('org-1', 'finding-1');
    expect(detail.ruleId).toBe('EBS_POTENTIALLY_UNATTACHED');
    expect(getSpy).toHaveBeenNthCalledWith(4, '/organizations/org-1/findings/finding-1');

    const updated = await findingsService.updateFindingStatus('org-1', 'finding-1', {
      status: 'ACKNOWLEDGED',
    });
    expect(updated.status).toBe('ACKNOWLEDGED');
    expect(patchSpy).toHaveBeenCalledWith('/organizations/org-1/findings/finding-1/status', {
      status: 'ACKNOWLEDGED',
    });
  });

  it('fetches queries and updates/invalidates findings and summary caches on status mutation', async () => {
    const queryClient = new QueryClient({
      defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
    });
    const invalidateSpy = vi.spyOn(queryClient, 'invalidateQueries');
    const setQueriesSpy = vi.spyOn(queryClient, 'setQueriesData');
    const wrapper = createWrapper(queryClient);

    const updatedFinding: CloudFindingResponse = {
      ...sampleFinding,
      status: 'RESOLVED',
      resolvedAt: '2026-01-03T00:00:00Z',
    };
    vi.spyOn(findingsService, 'getFindings')
      .mockResolvedValueOnce(samplePage)
      .mockResolvedValue({ ...samplePage, content: [updatedFinding] });
    vi.spyOn(findingsService, 'getFindingsSummary').mockResolvedValue(sampleSummary);
    vi.spyOn(findingsService, 'getFindingDetails').mockResolvedValue(sampleFinding);
    vi.spyOn(findingsService, 'updateFindingStatus').mockResolvedValue(updatedFinding);

    const listHook = renderHook(() => useFindings('org-1', { status: 'OPEN' }), { wrapper });
    const summaryHook = renderHook(() => useFindingsSummary('org-1', 'conn-1'), { wrapper });
    const detailHook = renderHook(() => useFindingDetails('org-1', 'finding-1'), { wrapper });
    const mutationHook = renderHook(() => useUpdateFindingStatus('org-1'), { wrapper });

    await waitFor(() => {
      expect(listHook.result.current.isSuccess).toBe(true);
      expect(summaryHook.result.current.isSuccess).toBe(true);
      expect(detailHook.result.current.isSuccess).toBe(true);
    });

    await act(async () => {
      await mutationHook.result.current.mutateAsync({
        findingId: 'finding-1',
        status: 'RESOLVED',
      });
    });

    expect(
      queryClient.getQueryData<CloudFindingResponse>(findingsKeys.detail('org-1', 'finding-1'))?.status,
    ).toBe('RESOLVED');
    expect(
      queryClient.getQueryData<PagedResponse<CloudFindingResponse>>(
        findingsKeys.list('org-1', { status: 'OPEN' }),
      )?.content[0]?.status,
    ).toBe('RESOLVED');
    expect(setQueriesSpy).toHaveBeenCalledWith(
      { queryKey: findingsKeys.all('org-1') },
      expect.any(Function),
    );
    expect(invalidateSpy).toHaveBeenCalledWith({
      queryKey: findingsKeys.all('org-1'),
    });
    expect(invalidateSpy).toHaveBeenCalledWith({
      queryKey: findingsKeys.summaryAll('org-1'),
    });
  });
});
