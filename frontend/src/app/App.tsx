import { useEffect } from 'react';
import { QueryClientProvider } from '@tanstack/react-query';
import { MotionConfig } from 'framer-motion';
import { RouterProvider } from 'react-router-dom';
import { router } from '@/app/router';
import { ToastViewport } from '@/components/ui';
import { coordinateTokenRefresh, isTerminalRefreshError } from '@/lib/apiClient';
import { queryClient } from '@/lib/queryClient';
import { authService } from '@/services/authService';
import { useAuthStore } from '@/stores/authStore';

let hydrationPromise: Promise<void> | null = null;

export function ensureSessionHydrated(): Promise<void> {
  const { refreshToken, accessToken, updateTokens, clearSession, setHydrating } =
    useAuthStore.getState();

  if (!refreshToken || accessToken) {
    setHydrating(false);
    return Promise.resolve();
  }

  if (!hydrationPromise) {
    hydrationPromise = coordinateTokenRefresh(async () => {
      const data = await authService.refresh(refreshToken);
      updateTokens({
        accessToken: data.accessToken,
        refreshToken: data.refreshToken,
      });
      return data.accessToken;
    })
      .then(() => undefined)
      .catch((err: unknown) => {
        if (isTerminalRefreshError(err)) {
          clearSession();
        } else {
          setHydrating(false);
        }
      })
      .finally(() => {
        hydrationPromise = null;
      });
  }

  return hydrationPromise;
}

export function App() {
  useEffect(() => {
    void ensureSessionHydrated();
  }, []);

  return (
    <QueryClientProvider client={queryClient}>
      <MotionConfig reducedMotion="user">
        <RouterProvider router={router} />
        <ToastViewport />
      </MotionConfig>
    </QueryClientProvider>
  );
}
