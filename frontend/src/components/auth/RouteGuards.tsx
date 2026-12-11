import { Navigate, Outlet, useLocation } from 'react-router-dom';
import { PageLoader } from '@/components/ui';
import { useAuthStore } from '@/stores/authStore';

export function ProtectedRoute() {
  const { accessToken, isHydrating } = useAuthStore();
  const location = useLocation();

  if (isHydrating) {
    return (
      <div className="min-h-screen bg-canvas flex items-center justify-center p-6">
        <PageLoader label="Restoring secure workspace session..." />
      </div>
    );
  }

  if (!accessToken) {
    return <Navigate to="/login" replace state={{ from: location }} />;
  }

  return <Outlet />;
}

export function GuestRoute() {
  const { accessToken, isHydrating } = useAuthStore();

  if (isHydrating) {
    return (
      <div className="min-h-screen bg-canvas flex items-center justify-center p-6">
        <PageLoader label="Checking active session..." />
      </div>
    );
  }

  if (accessToken) {
    return <Navigate to="/app" replace />;
  }

  return <Outlet />;
}
