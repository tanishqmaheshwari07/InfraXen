import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ExecutionHistorySection } from '@/components/insights/ExecutionHistorySection';
import { actionService } from '@/services/actionService';
import { renderWithProviders } from '@/test/testUtils';
import type {
  InfrastructureActionExecutionResponse,
  InfrastructureActionExecutionStatus,
  InfrastructureActionRequestResponse,
} from '@/types/actions';
import type { PagedResponse } from '@/types/findings';

function makeRequest(overrides: Partial<InfrastructureActionRequestResponse> = {}): InfrastructureActionRequestResponse {
  return {
    requestId: 'req-1',
    organizationId: 'org-1',
    cloudConnectionId: 'conn-1',
    targetResourceId: 'res-1',
    targetExternalResourceId: 'i-0123456789abcdef0',
    targetResourceType: 'EC2_INSTANCE',
    actionType: 'START_EC2_INSTANCE',
    requestedByUserId: 'user-1',
    lifecycleStatus: 'PLANNED',
    planStatus: 'VALIDATED_DRY_RUN',
    dryRun: true,
    executionSupported: false,
    approvalRequired: true,
    approvalStatus: 'APPROVED',
    minimumApproverRole: 'ADMIN',
    minimumExecutorRole: 'ADMIN',
    selfApprovalProhibited: true,
    destructive: false,
    disruptive: false,
    securitySensitive: true,
    sanitizedParameters: {},
    summary: 'Start EC2 instance',
    approvalReason: 'Approved',
    decidedByUserId: 'user-2',
    decidedAt: '2026-12-17T06:00:00Z',
    decisionReason: 'Looks good',
    expiresAt: '2026-12-18T06:00:00Z',
    createdAt: '2026-12-17T05:00:00Z',
    updatedAt: '2026-12-17T06:00:00Z',
    ...overrides,
  };
}

function makeExecution(
  status: InfrastructureActionExecutionStatus,
  overrides: Partial<InfrastructureActionExecutionResponse> = {},
): InfrastructureActionExecutionResponse {
  return {
    executionId: `exec-${status.toLowerCase()}`,
    organizationId: 'org-1',
    cloudConnectionId: 'conn-1',
    actionRequestId: 'req-1',
    triggeredByUserId: 'user-2',
    idempotencyKey: `idem-${status.toLowerCase()}`,
    actionType: 'START_EC2_INSTANCE',
    targetResourceId: 'res-1',
    targetExternalResourceId: 'i-0123456789abcdef0',
    targetResourceType: 'EC2_INSTANCE',
    executionStatus: status,
    attemptCount: 1,
    verificationStatus: status === 'SUCCEEDED' ? 'CONFIRMED_RUNNING' : null,
    failureCode: status === 'FAILED' ? 'EC2_ERROR' : null,
    failureMessage: status === 'FAILED' ? 'Instance state transition failed.' : null,
    resultMetadata: {},
    queuedAt: '2026-12-17T07:00:00Z',
    startedAt: status === 'QUEUED' ? null : '2026-12-17T07:00:05Z',
    completedAt: status === 'QUEUED' || status === 'RUNNING' || status === 'UNKNOWN'
      ? null
      : '2026-12-17T07:00:15Z',
    createdAt: '2026-12-17T07:00:00Z',
    updatedAt: '2026-12-17T07:00:15Z',
    ...overrides,
  };
}

function makePage(
  content: InfrastructureActionExecutionResponse[],
  overrides: Partial<PagedResponse<InfrastructureActionExecutionResponse>> = {},
): PagedResponse<InfrastructureActionExecutionResponse> {
  return {
    content,
    page: 0,
    size: 10,
    totalElements: content.length,
    totalPages: 1,
    first: true,
    last: true,
    hasNext: false,
    hasPrevious: false,
    ...overrides,
  };
}

describe('ExecutionHistorySection', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
  });

  it('renders execution history across all supported statuses and keeps execution initiation unavailable', async () => {
    const statuses: InfrastructureActionExecutionStatus[] = [
      'QUEUED',
      'RUNNING',
      'SUCCEEDED',
      'FAILED',
      'TIMED_OUT',
      'UNKNOWN',
      'CANCELLED',
    ];
    const items = statuses.map((s) => makeExecution(s));

    vi.spyOn(actionService, 'getRequestExecutions').mockResolvedValue(makePage(items));
    vi.spyOn(actionService, 'getExecution').mockResolvedValue(items[0]);

    renderWithProviders(
      <ExecutionHistorySection
        organizationId="org-1"
        persistedRequest={makeRequest({ executionSupported: false })}
        canManageCloud={true}
        orgRoleLoading={false}
        formatDateTime={(iso) => iso ?? 'N/A'}
      />,
    );

    await waitFor(() => {
      expect(screen.getByText('exec-queued')).toBeInTheDocument();
    });

    for (const status of statuses) {
      expect(screen.getAllByText(status).length).toBeGreaterThan(0);
    }

    expect(screen.getByText(/Execution initiation is unavailable/i)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Execute Action/i })).not.toBeInTheDocument();
    // QUEUED is selected by default -> Reconcile Outcome must NOT be visible for non-UNKNOWN
    expect(screen.queryByRole('button', { name: /Reconcile Outcome/i })).not.toBeInTheDocument();
  });

  it('renders empty state and handles API error with retry', async () => {
    const getHistorySpy = vi
      .spyOn(actionService, 'getRequestExecutions')
      .mockRejectedValueOnce({ status: 500, message: 'Server unavailable' })
      .mockResolvedValueOnce(makePage([]));

    renderWithProviders(
      <ExecutionHistorySection
        organizationId="org-1"
        persistedRequest={makeRequest()}
        canManageCloud={true}
        orgRoleLoading={false}
        formatDateTime={(iso) => iso ?? 'N/A'}
      />,
    );

    await waitFor(() => {
      expect(screen.getByText('Server unavailable')).toBeInTheDocument();
    });

    fireEvent.click(screen.getByRole('button', { name: /Retry/i }));

    await waitFor(() => {
      expect(
        screen.getByText(/No execution attempts recorded for this action request/i),
      ).toBeInTheDocument();
    });
    expect(getHistorySpy).toHaveBeenCalledTimes(2);
  });

  it('supports pagination and sorting controls', async () => {
    const page0 = makePage([makeExecution('SUCCEEDED', { executionId: 'exec-page-0' })], {
      page: 0,
      totalElements: 2,
      totalPages: 2,
      first: true,
      last: false,
      hasNext: true,
      hasPrevious: false,
    });
    const page1 = makePage([makeExecution('FAILED', { executionId: 'exec-page-1' })], {
      page: 1,
      totalElements: 2,
      totalPages: 2,
      first: false,
      last: true,
      hasNext: false,
      hasPrevious: true,
    });

    const getHistorySpy = vi
      .spyOn(actionService, 'getRequestExecutions')
      .mockResolvedValueOnce(page0)
      .mockResolvedValueOnce(page1)
      .mockResolvedValueOnce(page0);

    vi.spyOn(actionService, 'getExecution').mockResolvedValue(page0.content[0]);

    renderWithProviders(
      <ExecutionHistorySection
        organizationId="org-1"
        persistedRequest={makeRequest()}
        canManageCloud={true}
        orgRoleLoading={false}
        formatDateTime={(iso) => iso ?? 'N/A'}
      />,
    );

    await waitFor(() => {
      expect(screen.getByText('exec-page-0')).toBeInTheDocument();
    });

    fireEvent.click(screen.getByRole('button', { name: /Next executions page/i }));

    await waitFor(() => {
      expect(getHistorySpy).toHaveBeenCalledWith('org-1', 'req-1', {
        page: 1,
        size: 10,
        sortBy: 'createdAt',
        direction: 'desc',
      });
    });

    fireEvent.change(screen.getByLabelText(/Sort executions by/i), {
      target: { value: 'executionStatus' },
    });

    await waitFor(() => {
      expect(getHistorySpy).toHaveBeenCalledWith('org-1', 'req-1', {
        page: 0,
        size: 10,
        sortBy: 'executionStatus',
        direction: 'desc',
      });
    });
  });

  it('restricts UNKNOWN reconciliation for MEMBER role', async () => {
    const unknownExec = makeExecution('UNKNOWN');
    vi.spyOn(actionService, 'getRequestExecutions').mockResolvedValue(makePage([unknownExec]));
    vi.spyOn(actionService, 'getExecution').mockResolvedValue(unknownExec);

    renderWithProviders(
      <ExecutionHistorySection
        organizationId="org-1"
        persistedRequest={makeRequest()}
        canManageCloud={false}
        orgRoleLoading={false}
        formatDateTime={(iso) => iso ?? 'N/A'}
      />,
    );

    await waitFor(() => {
      expect(
        screen.getByText(/ADMIN or OWNER role is required to reconcile UNKNOWN executions/i),
      ).toBeInTheDocument();
    });
    expect(screen.queryByRole('button', { name: /Reconcile Outcome/i })).not.toBeInTheDocument();
  });

  it('allows ADMIN/OWNER to confirm and reconcile UNKNOWN execution and refreshes status', async () => {
    const unknownExec = makeExecution('UNKNOWN');
    const reconciledExec = makeExecution('SUCCEEDED', {
      executionId: unknownExec.executionId,
      verificationStatus: 'CONFIRMED_RUNNING',
    });

    const getHistorySpy = vi
      .spyOn(actionService, 'getRequestExecutions')
      .mockResolvedValueOnce(makePage([unknownExec]))
      .mockResolvedValue(makePage([reconciledExec]));

    vi.spyOn(actionService, 'getExecution')
      .mockResolvedValueOnce(unknownExec)
      .mockResolvedValue(reconciledExec);

    const reconcileSpy = vi
      .spyOn(actionService, 'reconcileExecution')
      .mockResolvedValue(reconciledExec);

    renderWithProviders(
      <ExecutionHistorySection
        organizationId="org-1"
        persistedRequest={makeRequest()}
        canManageCloud={true}
        orgRoleLoading={false}
        formatDateTime={(iso) => iso ?? 'N/A'}
      />,
    );

    await waitFor(() => {
      expect(screen.getByRole('button', { name: /Reconcile Outcome/i })).toBeInTheDocument();
    });

    fireEvent.click(screen.getByRole('button', { name: /Reconcile Outcome/i }));

    expect(
      screen.getByText(/Confirm Execution Outcome Reconciliation/i),
    ).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: /Confirm Reconcile/i }));

    await waitFor(() => {
      expect(reconcileSpy).toHaveBeenCalledWith('org-1', unknownExec.executionId);
      expect(getHistorySpy.mock.calls.length).toBeGreaterThanOrEqual(2);
    });
  });

  it('displays clear error messages on 403/404/409 reconciliation failures', async () => {
    const unknownExec = makeExecution('UNKNOWN');
    vi.spyOn(actionService, 'getRequestExecutions').mockResolvedValue(makePage([unknownExec]));
    vi.spyOn(actionService, 'getExecution').mockResolvedValue(unknownExec);
    vi.spyOn(actionService, 'reconcileExecution')
      .mockRejectedValueOnce({ status: 403, message: 'Forbidden' })
      .mockRejectedValueOnce({ status: 404, message: 'Not found' })
      .mockRejectedValueOnce({ status: 409, message: 'Only UNKNOWN executions can be reconciled' });

    renderWithProviders(
      <ExecutionHistorySection
        organizationId="org-1"
        persistedRequest={makeRequest()}
        canManageCloud={true}
        orgRoleLoading={false}
        formatDateTime={(iso) => iso ?? 'N/A'}
      />,
    );

    await waitFor(() => {
      expect(screen.getByRole('button', { name: /Reconcile Outcome/i })).toBeInTheDocument();
    });

    fireEvent.click(screen.getByRole('button', { name: /Reconcile Outcome/i }));
    fireEvent.click(screen.getByRole('button', { name: /Confirm Reconcile/i }));

    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent(/Forbidden: ADMIN or OWNER role/i);
    });

    fireEvent.click(screen.getByRole('button', { name: /Confirm Reconcile/i }));
    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent(/not found in the active organization/i);
    });

    fireEvent.click(screen.getByRole('button', { name: /Confirm Reconcile/i }));
    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent(/Only UNKNOWN executions can be reconciled/i);
    });
  });

  it('resets selected execution and fetches scoped data when organizationId changes', async () => {
    const org1Exec = makeExecution('SUCCEEDED', { executionId: 'exec-org-1', organizationId: 'org-1' });
    const org2Exec = makeExecution('FAILED', { executionId: 'exec-org-2', organizationId: 'org-2' });

    const getHistorySpy = vi
      .spyOn(actionService, 'getRequestExecutions')
      .mockImplementation(async (orgId) =>
        orgId === 'org-1' ? makePage([org1Exec]) : makePage([org2Exec]),
      );
    vi.spyOn(actionService, 'getExecution').mockImplementation(async (orgId) =>
      orgId === 'org-1' ? org1Exec : org2Exec,
    );

    const { rerender, queryClient } = renderWithProviders(
      <ExecutionHistorySection
        organizationId="org-1"
        persistedRequest={makeRequest({ organizationId: 'org-1', requestId: 'req-1' })}
        canManageCloud={true}
        orgRoleLoading={false}
        formatDateTime={(iso) => iso ?? 'N/A'}
      />,
    );

    await waitFor(() => {
      expect(screen.getByText('exec-org-1')).toBeInTheDocument();
    });

    rerender(
      <QueryClientProvider client={queryClient}>
        <ExecutionHistorySection
          organizationId="org-2"
          persistedRequest={makeRequest({ organizationId: 'org-2', requestId: 'req-2' })}
          canManageCloud={true}
          orgRoleLoading={false}
          formatDateTime={(iso) => iso ?? 'N/A'}
        />
      </QueryClientProvider>,
    );

    await waitFor(() => {
      expect(screen.getByText('exec-org-2')).toBeInTheDocument();
      expect(screen.queryByText('exec-org-1')).not.toBeInTheDocument();
    });
    expect(getHistorySpy).toHaveBeenCalledWith('org-2', 'req-2', expect.any(Object));
  });

  it('polls at 5s interval for QUEUED and RUNNING and cleans up timers on unmount', async () => {
    vi.useFakeTimers();
    try {
      const queued = makeExecution('QUEUED', { executionId: 'exec-poll' });
      const running = makeExecution('RUNNING', { executionId: 'exec-poll' });

      const getHistorySpy = vi
        .spyOn(actionService, 'getRequestExecutions')
        .mockResolvedValueOnce(makePage([queued]))
        .mockResolvedValueOnce(makePage([running]))
        .mockResolvedValue(makePage([running]));

      const getDetailSpy = vi
        .spyOn(actionService, 'getExecution')
        .mockResolvedValueOnce(queued)
        .mockResolvedValueOnce(running)
        .mockResolvedValue(running);

      const { unmount } = renderWithProviders(
        <ExecutionHistorySection
          organizationId="org-1"
          persistedRequest={makeRequest()}
          canManageCloud={true}
          orgRoleLoading={false}
          formatDateTime={(iso) => iso ?? 'N/A'}
        />,
      );

      await act(async () => {
        await vi.advanceTimersByTimeAsync(0);
      });
      expect(getHistorySpy).toHaveBeenCalledTimes(1);
      expect(getDetailSpy).toHaveBeenCalledTimes(1);

      await act(async () => {
        await vi.advanceTimersByTimeAsync(5_000);
      });
      expect(getHistorySpy).toHaveBeenCalledTimes(2);
      expect(getDetailSpy).toHaveBeenCalledTimes(2);

      await act(async () => {
        await vi.advanceTimersByTimeAsync(5_000);
      });
      expect(getHistorySpy).toHaveBeenCalledTimes(3);
      expect(getDetailSpy).toHaveBeenCalledTimes(3);

      unmount();

      await act(async () => {
        await vi.advanceTimersByTimeAsync(15_000);
      });
      expect(getHistorySpy).toHaveBeenCalledTimes(3);
      expect(getDetailSpy).toHaveBeenCalledTimes(3);
    } finally {
      vi.useRealTimers();
    }
  });

  it('stops polling on SUCCEEDED, FAILED, TIMED_OUT, CANCELLED, and UNKNOWN', async () => {
    const nonPollingStatuses: InfrastructureActionExecutionStatus[] = [
      'SUCCEEDED',
      'FAILED',
      'TIMED_OUT',
      'CANCELLED',
      'UNKNOWN',
    ];

    vi.useFakeTimers();
    try {
      for (const status of nonPollingStatuses) {
        const exec = makeExecution(status, { executionId: `exec-${status.toLowerCase()}` });
        const getHistorySpy = vi
          .spyOn(actionService, 'getRequestExecutions')
          .mockResolvedValue(makePage([exec]));
        const getDetailSpy = vi
          .spyOn(actionService, 'getExecution')
          .mockResolvedValue(exec);

        const { unmount } = renderWithProviders(
          <ExecutionHistorySection
            organizationId="org-1"
            persistedRequest={makeRequest()}
            canManageCloud={true}
            orgRoleLoading={false}
            formatDateTime={(iso) => iso ?? 'N/A'}
          />,
        );

        await act(async () => {
          await vi.advanceTimersByTimeAsync(0);
        });
        expect(getHistorySpy).toHaveBeenCalledTimes(1);
        expect(getDetailSpy).toHaveBeenCalledTimes(1);

        await act(async () => {
          await vi.advanceTimersByTimeAsync(15_000);
        });
        expect(getHistorySpy).toHaveBeenCalledTimes(1);
        expect(getDetailSpy).toHaveBeenCalledTimes(1);

        unmount();
        vi.restoreAllMocks();
      }
    } finally {
      vi.useRealTimers();
    }
  });

  it('ignores stale delayed org-1 response after switching to org-2', async () => {
    const org1Exec = makeExecution('SUCCEEDED', { executionId: 'exec-org-1-stale', organizationId: 'org-1' });
    const org2Exec = makeExecution('FAILED', { executionId: 'exec-org-2-fresh', organizationId: 'org-2' });

    let resolveOrg1!: (value: PagedResponse<InfrastructureActionExecutionResponse>) => void;
    const org1Promise = new Promise<PagedResponse<InfrastructureActionExecutionResponse>>((resolve) => {
      resolveOrg1 = resolve;
    });

    vi.spyOn(actionService, 'getRequestExecutions').mockImplementation((orgId) => {
      if (orgId === 'org-1') {
        return org1Promise;
      }
      return Promise.resolve(makePage([org2Exec]));
    });
    vi.spyOn(actionService, 'getExecution').mockImplementation(async (orgId) =>
      orgId === 'org-1' ? org1Exec : org2Exec,
    );

    const { rerender, queryClient } = renderWithProviders(
      <ExecutionHistorySection
        organizationId="org-1"
        persistedRequest={makeRequest({ organizationId: 'org-1', requestId: 'req-1' })}
        canManageCloud={true}
        orgRoleLoading={false}
        formatDateTime={(iso) => iso ?? 'N/A'}
      />,
    );

    rerender(
      <QueryClientProvider client={queryClient}>
        <ExecutionHistorySection
          organizationId="org-2"
          persistedRequest={makeRequest({ organizationId: 'org-2', requestId: 'req-2' })}
          canManageCloud={true}
          orgRoleLoading={false}
          formatDateTime={(iso) => iso ?? 'N/A'}
        />
      </QueryClientProvider>,
    );

    await waitFor(() => {
      expect(screen.getByText('exec-org-2-fresh')).toBeInTheDocument();
    });

    await act(async () => {
      resolveOrg1(makePage([org1Exec]));
      await Promise.resolve();
    });

    expect(screen.getByText('exec-org-2-fresh')).toBeInTheDocument();
    expect(screen.queryByText('exec-org-1-stale')).not.toBeInTheDocument();
  });

  it('hides reconciliation while orgRoleLoading is true and gates availability on resolved role', async () => {
    const unknownExec = makeExecution('UNKNOWN');
    vi.spyOn(actionService, 'getRequestExecutions').mockResolvedValue(makePage([unknownExec]));
    vi.spyOn(actionService, 'getExecution').mockResolvedValue(unknownExec);

    const { rerender, queryClient } = renderWithProviders(
      <ExecutionHistorySection
        organizationId="org-1"
        persistedRequest={makeRequest()}
        canManageCloud={false}
        orgRoleLoading={true}
        formatDateTime={(iso) => iso ?? 'N/A'}
      />,
    );

    await waitFor(() => {
      expect(screen.getByText(/Checking organization permissions/i)).toBeInTheDocument();
    });
    expect(screen.queryByRole('button', { name: /Reconcile Outcome/i })).not.toBeInTheDocument();

    rerender(
      <QueryClientProvider client={queryClient}>
        <ExecutionHistorySection
          organizationId="org-1"
          persistedRequest={makeRequest()}
          canManageCloud={false}
          orgRoleLoading={false}
          formatDateTime={(iso) => iso ?? 'N/A'}
        />
      </QueryClientProvider>,
    );

    expect(
      screen.getByText(/ADMIN or OWNER role is required to reconcile UNKNOWN executions/i),
    ).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Reconcile Outcome/i })).not.toBeInTheDocument();

    rerender(
      <QueryClientProvider client={queryClient}>
        <ExecutionHistorySection
          organizationId="org-1"
          persistedRequest={makeRequest()}
          canManageCloud={true}
          orgRoleLoading={false}
          formatDateTime={(iso) => iso ?? 'N/A'}
        />
      </QueryClientProvider>,
    );

    expect(screen.getByRole('button', { name: /Reconcile Outcome/i })).toBeInTheDocument();
  });

  it('handles 400 BAD_REQUEST for invalid sort field cleanly and supports retry', async () => {
    const exec = makeExecution('SUCCEEDED');
    vi.spyOn(actionService, 'getRequestExecutions')
      .mockResolvedValueOnce(makePage([exec]))
      .mockRejectedValueOnce({ status: 400, message: 'Unsupported sort field: executionStatus' })
      .mockResolvedValueOnce(makePage([exec]));
    vi.spyOn(actionService, 'getExecution').mockResolvedValue(exec);

    renderWithProviders(
      <ExecutionHistorySection
        organizationId="org-1"
        persistedRequest={makeRequest()}
        canManageCloud={true}
        orgRoleLoading={false}
        formatDateTime={(iso) => iso ?? 'N/A'}
      />,
    );

    await waitFor(() => {
      expect(screen.getByText('exec-succeeded')).toBeInTheDocument();
    });

    fireEvent.change(screen.getByLabelText(/Sort executions by/i), {
      target: { value: 'executionStatus' },
    });

    await waitFor(() => {
      expect(screen.getByText('Unsupported sort field: executionStatus')).toBeInTheDocument();
    });

    fireEvent.click(screen.getByRole('button', { name: /Retry/i }));

    await waitFor(() => {
      expect(screen.getByText('exec-succeeded')).toBeInTheDocument();
    });
  });

  it('does not fetch old executionId for new organization or action request while keepPreviousData is active', async () => {
    const org1Exec = {
      ...makeExecution('SUCCEEDED'),
      executionId: 'exec-org1-req1',
      organizationId: 'org-1',
      actionRequestId: 'req-1',
    };
    const org1Req2Exec = {
      ...makeExecution('FAILED'),
      executionId: 'exec-org1-req2',
      organizationId: 'org-1',
      actionRequestId: 'req-2',
    };
    const org2Exec = {
      ...makeExecution('SUCCEEDED'),
      executionId: 'exec-org2-req3',
      organizationId: 'org-2',
      actionRequestId: 'req-3',
    };

    let resolveReq2!: (value: ReturnType<typeof makePage>) => void;
    let resolveOrg2!: (value: ReturnType<typeof makePage>) => void;

    vi.spyOn(actionService, 'getRequestExecutions').mockImplementation((orgId, reqId) => {
      if (orgId === 'org-1' && reqId === 'req-1') {
        return Promise.resolve(makePage([org1Exec]));
      }
      if (orgId === 'org-1' && reqId === 'req-2') {
        return new Promise((resolve) => {
          resolveReq2 = resolve;
        });
      }
      return new Promise((resolve) => {
        resolveOrg2 = resolve;
      });
    });

    const getExecutionSpy = vi.spyOn(actionService, 'getExecution').mockImplementation((orgId, execId) => {
      if (orgId === 'org-1' && execId === 'exec-org1-req1') {
        return Promise.resolve(org1Exec);
      }
      if (orgId === 'org-1' && execId === 'exec-org1-req2') {
        return Promise.resolve(org1Req2Exec);
      }
      if (orgId === 'org-2' && execId === 'exec-org2-req3') {
        return Promise.resolve(org2Exec);
      }
      return Promise.reject({ status: 404, message: 'Unexpected cross-context fetch' });
    });

    const queryClient = new QueryClient({
      defaultOptions: { queries: { retry: false } },
    });

    const { rerender } = render(
      <QueryClientProvider client={queryClient}>
        <ExecutionHistorySection
          organizationId="org-1"
          persistedRequest={{ ...makeRequest(), requestId: 'req-1' }}
          canManageCloud={true}
          orgRoleLoading={false}
          formatDateTime={(iso) => iso ?? 'N/A'}
        />
      </QueryClientProvider>,
    );

    await waitFor(() => {
      expect(getExecutionSpy).toHaveBeenCalledWith('org-1', 'exec-org1-req1');
    });

    // Switch action request within same org -> must not call getExecution('org-1', 'exec-org1-req1') for req-2
    rerender(
      <QueryClientProvider client={queryClient}>
        <ExecutionHistorySection
          organizationId="org-1"
          persistedRequest={{ ...makeRequest(), requestId: 'req-2' }}
          canManageCloud={true}
          orgRoleLoading={false}
          formatDateTime={(iso) => iso ?? 'N/A'}
        />
      </QueryClientProvider>,
    );

    expect(screen.queryByText('exec-org1-req1')).not.toBeInTheDocument();
    resolveReq2(makePage([org1Req2Exec]));

    await waitFor(() => {
      expect(getExecutionSpy).toHaveBeenCalledWith('org-1', 'exec-org1-req2');
    });

    // Switch organization -> must NEVER call getExecution('org-2', 'exec-org1-req2')
    rerender(
      <QueryClientProvider client={queryClient}>
        <ExecutionHistorySection
          organizationId="org-2"
          persistedRequest={{ ...makeRequest(), requestId: 'req-3' }}
          canManageCloud={true}
          orgRoleLoading={false}
          formatDateTime={(iso) => iso ?? 'N/A'}
        />
      </QueryClientProvider>,
    );

    expect(getExecutionSpy).not.toHaveBeenCalledWith('org-2', 'exec-org1-req2');
    expect(getExecutionSpy).not.toHaveBeenCalledWith('org-2', 'exec-org1-req1');

    resolveOrg2(makePage([org2Exec]));
    await waitFor(() => {
      expect(getExecutionSpy).toHaveBeenCalledWith('org-2', 'exec-org2-req3');
    });
  });
});
