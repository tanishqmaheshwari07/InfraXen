import { useEffect } from 'react';
import { QueryClientProvider } from '@tanstack/react-query';
import { MotionConfig } from 'framer-motion';
import { RouterProvider } from 'react-router-dom';
import { router } from '@/app/router';
import { ToastViewport } from '@/components/ui';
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
    hydrationPromise = authService
      .refresh(refreshToken)
      .then((data) => {
        updateTokens({
          accessToken: data.accessToken,
          refreshToken: data.refreshToken,
        });
      })
      .catch(() => {
        clearSession();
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
