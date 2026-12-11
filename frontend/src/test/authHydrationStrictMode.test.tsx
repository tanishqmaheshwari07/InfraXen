import { StrictMode } from 'react';
import { render, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { App } from '@/app/App';
import { authService } from '@/services/authService';
import { useAuthStore } from '@/stores/authStore';

describe('Auth session hydration under React StrictMode', () => {
  beforeEach(() => {
    useAuthStore.setState({
      accessToken: null,
      refreshToken: 'initial-refresh-token',
      user: { id: 'user-1', name: 'Tanishq', email: 'tanishq@gmail.com' },
      activeOrganizationId: 'org-1',
      rememberSession: true,
      isHydrating: true,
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
});
