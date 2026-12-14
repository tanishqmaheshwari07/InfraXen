import { StrictMode } from 'react';
import { render, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { App, ensureSessionHydrated } from '@/app/App';
import { authService } from '@/services/authService';
import { useAuthStore } from '@/stores/authStore';
import { useUiStore } from '@/stores/uiStore';

describe('Auth session hydration under React StrictMode', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
    useAuthStore.setState({
      accessToken: null,
      refreshToken: 'initial-refresh-token',
      user: { id: 'user-1', name: 'Tanishq', email: 'tanishq@gmail.com' },
      activeOrganizationId: 'org-1',
      rememberSession: true,
      isHydrating: true,
    });
    useUiStore.setState({
      selectedInspectorResourceId: null,
      mobileInspectorOpen: false,
      mobileNavOpen: false,
    });
  });

  it('invokes /auth/refresh only once under StrictMode and preserves rotated tokens', async () => {
    const refreshSpy = vi.spyOn(authService, 'refresh').mockResolvedValue({
      accessToken: 'new-access-token',
      refreshToken: 'rotated-refresh-token',
      tokenType: 'Bearer',
      expiresIn: 900,
    });

    render(
      <StrictMode>
        <App />
      </StrictMode>,
    );

    await waitFor(() => {
      expect(useAuthStore.getState().isHydrating).toBe(false);
    });

    expect(refreshSpy).toHaveBeenCalledTimes(1);
    expect(refreshSpy).toHaveBeenCalledWith('initial-refresh-token');
    expect(useAuthStore.getState().accessToken).toBe('new-access-token');
    expect(useAuthStore.getState().refreshToken).toBe('rotated-refresh-token');
  });

  it('preserves persisted refresh session on transient 503 refresh failure and clears uiStore on clearSession', async () => {
    vi.spyOn(authService, 'refresh').mockRejectedValueOnce({
      status: 503,
      message: 'Service temporarily unavailable',
    });

    await ensureSessionHydrated();

    expect(useAuthStore.getState().isHydrating).toBe(false);
    expect(useAuthStore.getState().refreshToken).toBe('initial-refresh-token');
    expect(useAuthStore.getState().user?.email).toBe('tanishq@gmail.com');

    useUiStore.getState().selectResource('res-from-previous-user', true);
    expect(useUiStore.getState().selectedInspectorResourceId).toBe('res-from-previous-user');

    useAuthStore.getState().clearSession();
    expect(useUiStore.getState().selectedInspectorResourceId).toBeNull();
    expect(useUiStore.getState().mobileInspectorOpen).toBe(false);
  });
});
