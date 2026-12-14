import { lazy, Suspense, type ComponentType, type ReactNode } from 'react';
import { createBrowserRouter } from 'react-router-dom';
import { GuestRoute, ProtectedRoute } from '@/components/auth/RouteGuards';
import { PageLoader } from '@/components/ui';
import { RouteErrorBoundary } from '@/components/ui/RouteErrorBoundary';
import { AppShell } from '@/layouts/AppShell';
import { LandingPage } from '@/pages/LandingPage';

function lazyNamed<T extends ComponentType<Record<string, never>>>(
  loader: () => Promise<Record<string, unknown>>,
  exportName: string,
) {
  return lazy(async () => {
    const mod = await loader();
    return { default: mod[exportName] as T };
  });
}

const LoginPage = lazyNamed(() => import('@/pages/LoginPage'), 'LoginPage');
const RegisterPage = lazyNamed(() => import('@/pages/RegisterPage'), 'RegisterPage');
const NotFoundPage = lazyNamed(() => import('@/pages/NotFoundPage'), 'NotFoundPage');
const ConsoleOverviewPage = lazyNamed(
  () => import('@/pages/ConsoleOverviewPage'),
  'ConsoleOverviewPage',
);
const CloudConnectionsPage = lazyNamed(
  () => import('@/pages/CloudConnectionsPage'),
  'CloudConnectionsPage',
);
const CloudInventoryPage = lazyNamed(
  () => import('@/pages/CloudInventoryPage'),
  'CloudInventoryPage',
);
const TopologyPage = lazyNamed(() => import('@/pages/TopologyPage'), 'TopologyPage');
const GraphValidationPage = lazyNamed(
  () => import('@/pages/GraphValidationPage'),
  'GraphValidationPage',
);
const InfrastructureInsightsPage = lazyNamed(
  () => import('@/pages/InfrastructureInsightsPage'),
  'InfrastructureInsightsPage',
);
const SyncHistoryPage = lazyNamed(() => import('@/pages/SyncHistoryPage'), 'SyncHistoryPage');
const OrganizationSettingsPage = lazyNamed(
  () => import('@/pages/OrganizationSettingsPage'),
  'OrganizationSettingsPage',
);

function FullScreenFallback({ label }: { label: string }) {
  return (
    <div className="min-h-screen bg-canvas flex items-center justify-center p-6">
      <PageLoader label={label} />
    </div>
  );
}

function withSuspense(node: ReactNode, fullScreen = false, label = 'Loading view...') {
  return (
    <Suspense
      fallback={fullScreen ? <FullScreenFallback label={label} /> : <PageLoader label={label} />}
    >
      {node}
    </Suspense>
  );
}

export const router = createBrowserRouter([
  {
    path: '/',
    element: <LandingPage />,
    errorElement: <RouteErrorBoundary />,
  },
  {
    element: <GuestRoute />,
    errorElement: <RouteErrorBoundary />,
    children: [
      {
        path: '/login',
        element: withSuspense(<LoginPage />, true, 'Loading sign-in...'),
      },
      {
        path: '/register',
        element: withSuspense(<RegisterPage />, true, 'Loading registration...'),
      },
    ],
  },
  {
    element: <ProtectedRoute />,
    errorElement: <RouteErrorBoundary />,
    children: [
      {
        path: '/app',
        element: <AppShell />,
        errorElement: <RouteErrorBoundary />,
        children: [
          {
            index: true,
            element: withSuspense(<ConsoleOverviewPage />, false, 'Loading overview...'),
          },
          {
            path: 'connections',
            element: withSuspense(<CloudConnectionsPage />, false, 'Loading cloud connections...'),
          },
          {
            path: 'resources',
            element: withSuspense(<CloudInventoryPage />, false, 'Loading resource inventory...'),
          },
          {
            path: 'topology',
            element: withSuspense(<TopologyPage />, false, 'Loading topology workspace...'),
          },
          {
            path: 'validation',
            element: withSuspense(<GraphValidationPage />, false, 'Loading graph validation...'),
          },
          {
            path: 'insights',
            element: withSuspense(
              <InfrastructureInsightsPage />,
              false,
              'Loading infrastructure insights...',
            ),
          },
          {
            path: 'sync-history',
            element: withSuspense(<SyncHistoryPage />, false, 'Loading sync history...'),
          },
          {
            path: 'settings',
            element: withSuspense(
              <OrganizationSettingsPage />,
              false,
              'Loading organization settings...',
            ),
          },
        ],
      },
    ],
  },
  {
    path: '*',
    element: withSuspense(<NotFoundPage />, true),
  },
]);
