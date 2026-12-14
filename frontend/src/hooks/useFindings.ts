import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { healthKeys } from '@/hooks/useHealthOverview';
import { resourceRiskKeys } from '@/hooks/useResourceRiskFindings';
import { riskScoreKeys } from '@/hooks/useRiskScore';
import { topologyRiskKeys } from '@/hooks/useTopologyRiskFindings';
import { findingsService } from '@/services/findingsService';
import type {
  CloudFindingResponse,
  CloudFindingStatus,
  FindingsQueryParams,
  PagedResponse,
} from '@/types/findings';

export const findingsKeys = {
  all: (organizationId: string | null) => ['findings', organizationId] as const,
  list: (organizationId: string | null, params: FindingsQueryParams = {}) =>
    ['findings', organizationId, 'list', params] as const,
  summaryAll: (organizationId: string | null) => ['findings-summary', organizationId] as const,
  summary: (organizationId: string | null, cloudConnectionId: string | null = null) =>
    ['findings-summary', organizationId, cloudConnectionId] as const,
  detail: (organizationId: string | null, findingId: string | null) =>
    ['finding-detail', organizationId, findingId] as const,
};

export function useFindings(
  organizationId: string | null,
  params: FindingsQueryParams = {},
  enabled = true,
) {
  return useQuery({
    queryKey: findingsKeys.list(organizationId, params),
    queryFn: () => findingsService.getFindings(organizationId!, params),
    enabled: Boolean(organizationId && enabled),
    placeholderData: keepPreviousData,
  });
}

export function useFindingsSummary(
  organizationId: string | null,
  cloudConnectionId: string | null = null,
  enabled = true,
) {
  return useQuery({
    queryKey: findingsKeys.summary(organizationId, cloudConnectionId),
    queryFn: () => findingsService.getFindingsSummary(organizationId!, cloudConnectionId),
    enabled: Boolean(organizationId && enabled),
  });
}

export function useFindingDetails(
  organizationId: string | null,
  findingId: string | null,
  enabled = true,
) {
  return useQuery({
    queryKey: findingsKeys.detail(organizationId, findingId),
    queryFn: () => findingsService.getFindingDetails(organizationId!, findingId!),
    enabled: Boolean(organizationId && findingId && enabled),
  });
}

export interface UpdateFindingStatusVariables {
  findingId: string;
  status: CloudFindingStatus;
}

export function useUpdateFindingStatus(organizationId: string | null) {
  const queryClient = useQueryClient();

  return useMutation({
    mutationFn: ({ findingId, status }: UpdateFindingStatusVariables) => {
      if (!organizationId) {
        return Promise.reject(new Error('An active organization is required to update finding status'));
      }
      return findingsService.updateFindingStatus(organizationId, findingId, { status });
    },
    onSuccess: (updated: CloudFindingResponse) => {
      queryClient.setQueryData<CloudFindingResponse>(
        findingsKeys.detail(organizationId, updated.id),
        updated,
      );
      queryClient.setQueriesData<PagedResponse<CloudFindingResponse>>(
        { queryKey: findingsKeys.all(organizationId) },
        (existing) => {
          if (!existing) return existing;
          let changed = false;
          const nextContent = existing.content.map((item) => {
            if (item.id === updated.id) {
              changed = true;
              return updated;
            }
            return item;
          });
          return changed ? { ...existing, content: nextContent } : existing;
        },
      );
      void queryClient.invalidateQueries({
        queryKey: findingsKeys.all(organizationId),
      });
      void queryClient.invalidateQueries({
        queryKey: findingsKeys.summaryAll(organizationId),
      });
      void queryClient.invalidateQueries({
        queryKey: riskScoreKeys.all(organizationId),
      });
      void queryClient.invalidateQueries({
        queryKey: healthKeys.all(organizationId),
      });
      void queryClient.invalidateQueries({
        queryKey: topologyRiskKeys.all(organizationId),
      });
      void queryClient.invalidateQueries({
        queryKey: resourceRiskKeys.all(organizationId),
      });
    },
  });
}
