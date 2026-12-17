import { apiClient } from '@/lib/apiClient';
import type {
  ActionRequestsQueryParams,
  InfrastructureActionApprovalDecisionRequest,
  InfrastructureActionAuditEventResponse,
  InfrastructureActionDryRunRequest,
  InfrastructureActionExecutionResponse,
  InfrastructureActionPlanResponse,
  InfrastructureActionRequestResponse,
  RequestExecutionsQueryParams,
} from '@/types/actions';
import type { PagedResponse } from '@/types/findings';

function basePath(organizationId: string, cloudConnectionId: string): string {
  return `/organizations/${organizationId}/cloud-connections/${cloudConnectionId}/actions`;
}

export const actionService = {
  async getActionRequests(
    organizationId: string,
    params: ActionRequestsQueryParams = {},
  ): Promise<PagedResponse<InfrastructureActionRequestResponse>> {
    const cleanParams = Object.fromEntries(
      Object.entries(params).filter(([, value]) => value !== undefined && value !== null && value !== ''),
    );
    const response = await apiClient.get<PagedResponse<InfrastructureActionRequestResponse>>(
      `/organizations/${organizationId}/actions/requests`,
      { params: cleanParams },
    );
    return response.data;
  },

  async dryRunAction(
    organizationId: string,
    cloudConnectionId: string,
    payload: InfrastructureActionDryRunRequest,
  ): Promise<InfrastructureActionPlanResponse> {
    const response = await apiClient.post<InfrastructureActionPlanResponse>(
      `${basePath(organizationId, cloudConnectionId)}/dry-run`,
      payload,
    );
    return response.data;
  },

  async createActionRequest(
    organizationId: string,
    cloudConnectionId: string,
    payload: InfrastructureActionDryRunRequest,
  ): Promise<InfrastructureActionRequestResponse> {
    const response = await apiClient.post<InfrastructureActionRequestResponse>(
      `${basePath(organizationId, cloudConnectionId)}/requests`,
      payload,
    );
    return response.data;
  },

  async getActionRequest(
    organizationId: string,
    cloudConnectionId: string,
    requestId: string,
  ): Promise<InfrastructureActionRequestResponse> {
    const response = await apiClient.get<InfrastructureActionRequestResponse>(
      `${basePath(organizationId, cloudConnectionId)}/requests/${requestId}`,
    );
    return response.data;
  },

  async getActionRequestAudit(
    organizationId: string,
    cloudConnectionId: string,
    requestId: string,
    page = 0,
    size = 20,
  ): Promise<PagedResponse<InfrastructureActionAuditEventResponse>> {
    const response = await apiClient.get<PagedResponse<InfrastructureActionAuditEventResponse>>(
      `${basePath(organizationId, cloudConnectionId)}/requests/${requestId}/audit`,
      { params: { page, size } },
    );
    return response.data;
  },

  async decideActionRequestApproval(
    organizationId: string,
    cloudConnectionId: string,
    requestId: string,
    payload: InfrastructureActionApprovalDecisionRequest,
  ): Promise<InfrastructureActionRequestResponse> {
    const response = await apiClient.post<InfrastructureActionRequestResponse>(
      `${basePath(organizationId, cloudConnectionId)}/requests/${requestId}/approval`,
      payload,
    );
    return response.data;
  },

  async cancelActionRequest(
    organizationId: string,
    cloudConnectionId: string,
    requestId: string,
  ): Promise<InfrastructureActionRequestResponse> {
    const response = await apiClient.post<InfrastructureActionRequestResponse>(
      `${basePath(organizationId, cloudConnectionId)}/requests/${requestId}/cancel`,
    );
    return response.data;
  },

  async getExecution(
    organizationId: string,
    executionId: string,
  ): Promise<InfrastructureActionExecutionResponse> {
    const response = await apiClient.get<InfrastructureActionExecutionResponse>(
      `/organizations/${organizationId}/executions/${executionId}`,
    );
    return response.data;
  },

  async getRequestExecutions(
    organizationId: string,
    requestId: string,
    params: RequestExecutionsQueryParams = {},
  ): Promise<PagedResponse<InfrastructureActionExecutionResponse>> {
    const cleanParams = Object.fromEntries(
      Object.entries(params).filter(([, value]) => value !== undefined && value !== null && value !== ''),
    );
    const response = await apiClient.get<PagedResponse<InfrastructureActionExecutionResponse>>(
      `/organizations/${organizationId}/action-requests/${requestId}/executions`,
      { params: cleanParams },
    );
    return response.data;
  },

  async reconcileExecution(
    organizationId: string,
    executionId: string,
  ): Promise<InfrastructureActionExecutionResponse> {
    const response = await apiClient.post<InfrastructureActionExecutionResponse>(
      `/organizations/${organizationId}/executions/${executionId}/reconcile`,
    );
    return response.data;
  },
};
