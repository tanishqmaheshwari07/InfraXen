import { apiClient } from '@/lib/apiClient';
import type {
  CloudFindingResponse,
  CloudFindingSummaryResponse,
  FindingsQueryParams,
  PagedResponse,
  UpdateCloudFindingStatusRequest,
} from '@/types/findings';

export type {
  CloudFindingResponse,
  CloudFindingSeverity,
  CloudFindingSortField,
  CloudFindingStatus,
  CloudFindingSummaryResponse,
  CloudFindingType,
  FindingsQueryParams,
  PagedResponse,
  UpdateCloudFindingStatusRequest,
} from '@/types/findings';

export function buildFindingsQueryParams(
  params: FindingsQueryParams = {},
): Record<string, string | number> {
  const cleanParams: Record<string, string | number> = {
    page: params.page ?? 0,
    size: params.size ?? 20,
    sortBy: params.sortBy ?? 'lastDetectedAt',
    direction: params.direction ?? 'desc',
  };

  if (params.cloudConnectionId?.trim()) {
    cleanParams.cloudConnectionId = params.cloudConnectionId.trim();
  }
  if (params.resourceId?.trim()) {
    cleanParams.resourceId = params.resourceId.trim();
  }
  if (params.severity) {
    cleanParams.severity = params.severity;
  }
  if (params.status) {
    cleanParams.status = params.status;
  }
  if (params.findingType?.trim()) {
    cleanParams.findingType = params.findingType.trim();
  }
  if (params.ruleId?.trim()) {
    cleanParams.ruleId = params.ruleId.trim();
  }

  return cleanParams;
}

export const findingsService = {
  async getFindings(
    organizationId: string,
    params: FindingsQueryParams = {},
  ): Promise<PagedResponse<CloudFindingResponse>> {
    const cleanParams = buildFindingsQueryParams(params);
    const { data } = await apiClient.get<PagedResponse<CloudFindingResponse>>(
      `/organizations/${organizationId}/findings`,
      { params: cleanParams },
    );
    return data;
  },

  async getFindingsSummary(
    organizationId: string,
    cloudConnectionId?: string | null,
  ): Promise<CloudFindingSummaryResponse> {
    const trimmedConnId = cloudConnectionId?.trim();
    const { data } = await apiClient.get<CloudFindingSummaryResponse>(
      `/organizations/${organizationId}/findings/summary`,
      trimmedConnId ? { params: { cloudConnectionId: trimmedConnId } } : undefined,
    );
    return data;
  },

  async getFindingDetails(
    organizationId: string,
    findingId: string,
  ): Promise<CloudFindingResponse> {
    const { data } = await apiClient.get<CloudFindingResponse>(
      `/organizations/${organizationId}/findings/${findingId}`,
    );
    return data;
  },

  async updateFindingStatus(
    organizationId: string,
    findingId: string,
    payload: UpdateCloudFindingStatusRequest,
  ): Promise<CloudFindingResponse> {
    const { data } = await apiClient.patch<CloudFindingResponse>(
      `/organizations/${organizationId}/findings/${findingId}/status`,
      payload,
    );
    return data;
  },
};
