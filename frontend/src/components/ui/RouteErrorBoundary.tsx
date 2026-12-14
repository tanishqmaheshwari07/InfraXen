import { Component, type ErrorInfo, type ReactNode } from 'react';
import { AlertCircle, RefreshCw } from 'lucide-react';
import { isRouteErrorResponse, useRouteError } from 'react-router-dom';

interface ErrorBoundaryProps {
  children: ReactNode;
  fallback?: ReactNode;
}

interface ErrorBoundaryState {
  hasError: boolean;
}

/**
 * Lightweight React ErrorBoundary for isolating decorative or lazy-loaded UI failures.
 */
export class SafeErrorBoundary extends Component<ErrorBoundaryProps, ErrorBoundaryState> {
  state: ErrorBoundaryState = { hasError: false };

  static getDerivedStateFromError(): ErrorBoundaryState {
    return { hasError: true };
  }

  componentDidCatch(_error: Error, _info: ErrorInfo) {
    // Error details intentionally suppressed in client production logs
  }

  render() {
    if (this.state.hasError) {
      return this.props.fallback ?? null;
    }
    return this.props.children;
  }
}

/**
 * React Router errorElement displaying a light-mode recovery card without crashing the app shell.
 */
export function RouteErrorBoundary() {
  const error = useRouteError();

  let title = 'Something went wrong';
  let message = 'This view encountered an unexpected rendering or loading error.';

  if (isRouteErrorResponse(error)) {
    title = `${error.status} · ${error.statusText || 'Route Error'}`;
    message = typeof error.data === 'string' && error.data ? error.data : message;
  }

  return (
    <div className="min-h-[320px] flex items-center justify-center p-6 bg-canvas">
      <div className="max-w-md w-full rounded-xl bg-surface border border-border p-6 text-center space-y-3 surface-card">
        <AlertCircle className="w-7 h-7 text-danger mx-auto" />
        <h2 className="font-display text-lg font-semibold text-ink">{title}</h2>
        <p className="text-xs text-ink-secondary leading-relaxed">{message}</p>
        <div className="pt-1 flex items-center justify-center gap-2">
          <button
            type="button"
            onClick={() => window.location.reload()}
            className="inline-flex items-center gap-1.5 px-3.5 py-2 rounded-lg bg-accent hover:bg-accent-hover text-white text-xs font-medium transition-colors cursor-pointer"
          >
            <RefreshCw className="w-3.5 h-3.5" />
            <span>Reload Page</span>
          </button>
        </div>
      </div>
    </div>
  );
}
