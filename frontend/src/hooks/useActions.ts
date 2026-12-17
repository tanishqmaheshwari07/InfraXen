import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { actionService } from '@/services/actionService';
import type {
  ActionRequestsQueryParams,
  InfrastructureActionApprovalDecisionRequest,
  InfrastructureActionDryRunRequest,
  RequestExecutionsQueryParams,
} from '@/types/actions';

export const actionKeys = {
  all: ['infrastructure-actions'] as const,
  org: (organizationId: string | null) => [...actionKeys.all, organizationId] as const,
  requestsAll: (organizationId: string | null) =>
    [...actionKeys.org(organizationId), 'requests'] as const,
  requestsList: (organizationId: string | null, params: ActionRequestsQueryParams = {}) =>
    [...actionKeys.requestsAll(organizationId), params] as const,
  request: (
    organizationId: string | null,
    cloudConnectionId: string | null,
    requestId: string | null,
  ) => [...actionKeys.org(organizationId), 'request', cloudConnectionId, requestId] as const,
  audit: (
    organizationId: string | null,
    cloudConnectionId: string | null,
    requestId: string | null,
    page = 0,
    size = 20,
  ) =>
    [
      ...actionKeys.request(organizationId, cloudConnectionId, requestId),
      'audit',
      page,
      size,
    ] as const,
  executionsAll: (organizationId: string | null) =>
    [...actionKeys.org(organizationId), 'executions'] as const,
  requestExecutions: (
    organizationId: string | null,
    requestId: string | null,
    params: RequestExecutionsQueryParams = {},
  ) => [...actionKeys.executionsAll(organizationId), 'request', requestId, params] as const,
  execution: (organizationId: string | null, executionId: string | null) =>
    [...actionKeys.executionsAll(organizationId), 'detail', executionId] as const,
};

export function useActionRequests(
  organizationId: string | null,
  params: ActionRequestsQueryParams = {},
  enabled = true,
) {
  return useQuery({
    queryKey: actionKeys.requestsList(organizationId, params),
    queryFn: () => actionService.getActionRequests(organizationId!, params),
    enabled: enabled && Boolean(organizationId),
    placeholderData: keepPreviousData,
    staleTime: 15_000,
  });
}

export function useActionRequest(
  organizationId: string | null,
  cloudConnectionId: string | null,
  requestId: string | null,
  enabled = true,
) {
  return useQuery({
    queryKey: actionKeys.request(organizationId, cloudConnectionId, requestId),
    queryFn: () => actionService.getActionRequest(organizationId!, cloudConnectionId!, requestId!),
    enabled: enabled && Boolean(organizationId) && Boolean(cloudConnectionId) && Boolean(requestId),
    staleTime: 15_000,
  });
}

export function useActionRequestAudit(
  organizationId: string | null,
  cloudConnectionId: string | null,
  requestId: string | null,
  page = 0,
  size = 20,
  enabled = true,
) {
  return useQuery({
    queryKey: actionKeys.audit(organizationId, cloudConnectionId, requestId, page, size),
    queryFn: () =>
      actionService.getActionRequestAudit(organizationId!, cloudConnectionId!, requestId!, page, size),
    enabled: enabled && Boolean(organizationId) && Boolean(cloudConnectionId) && Boolean(requestId),
    staleTime: 15_000,
  });
}

export function useDryRunAction() {
  return useMutation({
    mutationFn: ({
      organizationId,
      cloudConnectionId,
      payload,
    }: {
      organizationId: string;
      cloudConnectionId: string;
      payload: InfrastructureActionDryRunRequest;
    }) => actionService.dryRunAction(organizationId, cloudConnectionId, payload),
  });
}

export function useCreateActionRequest() {
  const queryClient = useQueryClient();

  return useMutation({
    mutationFn: ({
      organizationId,
      cloudConnectionId,
      payload,
    }: {
      organizationId: string;
      cloudConnectionId: string;
      payload: InfrastructureActionDryRunRequest;
    }) => actionService.createActionRequest(organizationId, cloudConnectionId, payload),
    onSuccess: (created, variables) => {
      queryClient.setQueryData(
        actionKeys.request(variables.organizationId, variables.cloudConnectionId, created.requestId),
        created,
      );
      void queryClient.invalidateQueries({
        queryKey: actionKeys.request(
          variables.organizationId,
          variables.cloudConnectionId,
          created.requestId,
        ),
      });
      void queryClient.invalidateQueries({
        queryKey: actionKeys.requestsAll(variables.organizationId),
      });
    },
  });
}

export function useDecideActionRequestApproval() {
  const queryClient = useQueryClient();

  return useMutation({
    mutationFn: ({
      organizationId,
      cloudConnectionId,
      requestId,
      payload,
    }: {
      organizationId: string;
      cloudConnectionId: string;
      requestId: string;
      payload: InfrastructureActionApprovalDecisionRequest;
    }) =>
      actionService.decideActionRequestApproval(organizationId, cloudConnectionId, requestId, payload),
    onSuccess: (updated, variables) => {
      queryClient.setQueryData(
        actionKeys.request(variables.organizationId, variables.cloudConnectionId, variables.requestId),
        updated,
      );
      void queryClient.invalidateQueries({
        queryKey: actionKeys.request(
          variables.organizationId,
          variables.cloudConnectionId,
          variables.requestId,
        ),
      });
      void queryClient.invalidateQueries({
        queryKey: actionKeys.requestsAll(variables.organizationId),
      });
    },
  });
}

export function useCancelActionRequest() {
  const queryClient = useQueryClient();

  return useMutation({
    mutationFn: ({
      organizationId,
      cloudConnectionId,
      requestId,
    }: {
      organizationId: string;
      cloudConnectionId: string;
      requestId: string;
    }) => actionService.cancelActionRequest(organizationId, cloudConnectionId, requestId),
    onSuccess: (updated, variables) => {
      queryClient.setQueryData(
        actionKeys.request(variables.organizationId, variables.cloudConnectionId, variables.requestId),
        updated,
      );
      void queryClient.invalidateQueries({
        queryKey: actionKeys.request(
          variables.organizationId,
          variables.cloudConnectionId,
          variables.requestId,
        ),
      });
      void queryClient.invalidateQueries({
        queryKey: actionKeys.requestsAll(variables.organizationId),
      });
    },
  });
}

export function useRequestExecutions(
  organizationId: string | null,
  requestId: string | null,
  params: RequestExecutionsQueryParams = {},
  enabled = true,
) {
  return useQuery({
    queryKey: actionKeys.requestExecutions(organizationId, requestId, params),
    queryFn: () => actionService.getRequestExecutions(organizationId!, requestId!, params),
    enabled: enabled && Boolean(organizationId) && Boolean(requestId),
    placeholderData: keepPreviousData,
    staleTime: 15_000,
    refetchInterval: (query) => {
      const items = query.state.data?.content ?? [];
      return items.some((item) => item.executionStatus === 'QUEUED' || item.executionStatus === 'RUNNING')
        ? 5_000
        : false;
    },
  });
}

export function useExecution(
  organizationId: string | null,
  executionId: string | null,
  enabled = true,
) {
  return useQuery({
    queryKey: actionKeys.execution(organizationId, executionId),
    queryFn: () => actionService.getExecution(organizationId!, executionId!),
    enabled: enabled && Boolean(organizationId) && Boolean(executionId),
    staleTime: 15_000,
    refetchInterval: (query) => {
      const status = query.state.data?.executionStatus;
      return status === 'QUEUED' || status === 'RUNNING' ? 5_000 : false;
    },
  });
}

export function useReconcileExecution() {
  const queryClient = useQueryClient();

  return useMutation({
    mutationFn: ({
      organizationId,
      executionId,
    }: {
      organizationId: string;
      executionId: string;
    }) => actionService.reconcileExecution(organizationId, executionId),
    onSuccess: (updated, variables) => {
      queryClient.setQueryData(
        actionKeys.execution(variables.organizationId, variables.executionId),
        updated,
      );
      void queryClient.invalidateQueries({
        queryKey: actionKeys.execution(variables.organizationId, variables.executionId),
      });
      void queryClient.invalidateQueries({
        queryKey: actionKeys.executionsAll(variables.organizationId),
      });
      void queryClient.invalidateQueries({
        queryKey: actionKeys.org(variables.organizationId),
      });
    },
  });
}
