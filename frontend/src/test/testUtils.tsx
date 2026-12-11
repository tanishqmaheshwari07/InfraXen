import type { ReactNode } from 'react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render } from '@testing-library/react';
import { MemoryRouter, type MemoryRouterProps } from 'react-router-dom';
import { useAuthStore } from '@/stores/authStore';
import { useUiStore } from '@/stores/uiStore';

export function createTestQueryClient() {
  return new QueryClient({
    defaultOptions: {
      queries: {
        retry: false,
        gcTime: 0,
      },
      mutations: {
        retry: false,
      },
    },
  });
}

export function seedAuthenticatedSession(organizationId = 'org-1', userId = 'user-1') {
  useAuthStore.setState({
    accessToken: 'test-access-token',
    refreshToken: 'test-refresh-token',
    user: { id: userId, name: 'Tanishq', email: 'tanishq@example.com' },
    activeOrganizationId: organizationId,
    rememberSession: true,
    isHydrating: false,
  });
  useUiStore.setState({
    sidebarCollapsed: false,
    mobileNavOpen: false,
    explorerOpen: true,
    inspectorOpen: true,
    mobileInspectorOpen: false,
    selectedInspectorResourceId: null,
  });
}

export function renderWithProviders(
  ui: ReactNode,
  options?: {
    initialEntries?: MemoryRouterProps['initialEntries'];
    queryClient?: QueryClient;
  },
) {
  const client = options?.queryClient ?? createTestQueryClient();
  return {
    queryClient: client,
    ...render(
      <QueryClientProvider client={client}>
        <MemoryRouter initialEntries={options?.initialEntries ?? ['/app']}>{ui}</MemoryRouter>
      </QueryClientProvider>,
    ),
  };
}
