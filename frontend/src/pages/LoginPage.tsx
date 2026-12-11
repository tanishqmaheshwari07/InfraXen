import { useState, type FormEvent } from 'react';
import { useMutation } from '@tanstack/react-query';
import { motion, useReducedMotion } from 'framer-motion';
import { AlertCircle, Eye, EyeOff } from 'lucide-react';
import { Link, useLocation, useNavigate } from 'react-router-dom';
import { BrandMark } from '@/components/BrandMark';
import {
  MagneticButton,
  SPRING_EASE,
  TiltSpotlightCard,
} from '@/components/motion/MotionPrimitives';
import { SignInLiquidScene } from '@/components/three/SignInLiquidScene';
import type { NormalizedApiError } from '@/lib/apiClient';
import { authService } from '@/services/authService';
import { useAuthStore } from '@/stores/authStore';
import { useToastStore } from '@/stores/toastStore';

interface LocationState {
  from?: { pathname?: string };
  registeredEmail?: string;
}

export function LoginPage() {
  const navigate = useNavigate();
  const location = useLocation();
  const prefersReduced = useReducedMotion();
  const state = (location.state as LocationState | null) ?? null;

  const setSession = useAuthStore((s) => s.setSession);
  const showToast = useToastStore((s) => s.showToast);

  const [email, setEmail] = useState(state?.registeredEmail ?? '');
  const [password, setPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [rememberSession, setRememberSession] = useState(true);
  const [fieldErrors, setFieldErrors] = useState<{ email?: string; password?: string }>({});
  const [apiError, setApiError] = useState<string | null>(null);

  const loginMutation = useMutation({
    mutationFn: authService.login,
    onSuccess: (data) => {
      setSession({
        accessToken: data.accessToken,
        refreshToken: data.refreshToken,
        user: {
          id: data.id,
          name: data.name,
          email: data.email,
        },
        rememberSession,
      });

      showToast(`Signed in as ${data.email}`);
      const redirectTo = state?.from?.pathname || '/app';
      navigate(redirectTo, { replace: true });
    },
    onError: (error: NormalizedApiError) => {
      if (error.validationErrors) {
        setFieldErrors({
          email: error.validationErrors.email,
          password: error.validationErrors.password,
        });
      }
      setApiError(error.message);
    },
  });

  function validateForm(): boolean {
    const errors: { email?: string; password?: string } = {};
    const trimmedEmail = email.trim();

    if (!trimmedEmail) {
      errors.email = 'Email is required';
    } else if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(trimmedEmail)) {
      errors.email = 'Please provide a valid email address';
    }

    if (!password) {
      errors.password = 'Password is required';
    }

    setFieldErrors(errors);
    return Object.keys(errors).length === 0;
  }

  function handleSubmit(event: FormEvent) {
    event.preventDefault();
    setApiError(null);
    if (!validateForm()) return;

    loginMutation.mutate({
      email: email.trim(),
      password,
    });
  }

  return (
    <div className="min-h-screen w-full bg-canvas text-ink flex flex-col relative overflow-hidden">
      <SignInLiquidScene />

      <header className="relative z-10 h-16 px-6 lg:px-8 flex items-center justify-between">
        <Link
          to="/"
          className="focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-accent rounded-md"
        >
          <BrandMark />
        </Link>

        <Link
          to="/"
          className="px-3.5 py-2 rounded-full bg-surface hover:bg-subtle border border-hairline text-xs font-medium text-ink transition-colors"
        >
          &larr; Back to Overview
        </Link>
      </header>

      <main className="relative z-10 flex-1 flex items-center justify-center p-6">
        <motion.div
          initial={prefersReduced ? false : { opacity: 0, scale: 0.97, y: 8 }}
          animate={{ opacity: 1, scale: 1, y: 0 }}
          transition={{ duration: 0.45, ease: SPRING_EASE }}
          className="w-full max-w-[400px]"
        >
          <TiltSpotlightCard className="rounded-2xl bg-surface border border-hairline float-card p-8">
            <div className="relative z-10">
              <div className="text-center mb-7">
                <h1 className="font-display text-2xl font-bold tracking-[-0.03em] text-ink mb-2">
                  Welcome to InfraXen
                </h1>
                <p className="text-[13.5px] text-ink-body leading-relaxed">
                  Sign in to inspect topology, reconcile drift, and govern deployments.
                </p>
              </div>

              {state?.registeredEmail && !apiError && (
                <div className="mb-4 rounded-lg badge-emerald px-3.5 py-2.5 text-xs">
                  Account created successfully. Sign in with your new credentials.
                </div>
              )}

              {apiError && (
                <div
                  role="alert"
                  className="mb-4 rounded-lg badge-crimson px-3.5 py-2.5 text-xs flex items-start gap-2"
                >
                  <AlertCircle className="w-4 h-4 shrink-0 mt-0.5" />
                  <span>{apiError}</span>
                </div>
              )}

              <form onSubmit={handleSubmit} noValidate className="space-y-3.5">
                <div>
                  <label htmlFor="auth-email" className="block text-xs font-medium text-ink mb-1">
                    Work Email
                  </label>
                  <input
                    id="auth-email"
                    type="email"
                    autoComplete="email"
                    required
                    value={email}
                    onChange={(e) => {
                      setEmail(e.target.value);
                      if (fieldErrors.email) {
                        setFieldErrors((prev) => ({ ...prev, email: undefined }));
                      }
                    }}
                    placeholder="engineer@company.com"
                    className="w-full px-3.5 py-2.5 rounded-lg bg-canvas border border-hairline focus:border-hairline-strong text-sm text-ink placeholder:text-ink-muted outline-none transition-colors"
                  />
                  {fieldErrors.email && (
                    <p className="text-xs text-danger mt-1">{fieldErrors.email}</p>
                  )}
                </div>

                <div>
                  <label htmlFor="auth-pass" className="block text-xs font-medium text-ink mb-1">
                    Password
                  </label>
                  <div className="relative">
                    <input
                      id="auth-pass"
                      type={showPassword ? 'text' : 'password'}
                      autoComplete="current-password"
                      required
                      value={password}
                      onChange={(e) => {
                        setPassword(e.target.value);
                        if (fieldErrors.password) {
                          setFieldErrors((prev) => ({ ...prev, password: undefined }));
                        }
                      }}
                      placeholder="Enter your password"
                      className="w-full pl-3.5 pr-10 py-2.5 rounded-lg bg-canvas border border-hairline focus:border-hairline-strong text-sm text-ink placeholder:text-ink-muted outline-none transition-colors"
                    />
                    <button
                      type="button"
                      onClick={() => setShowPassword((prev) => !prev)}
                      aria-label={showPassword ? 'Hide password' : 'Show password'}
                      className="absolute right-2.5 top-1/2 -translate-y-1/2 w-7 h-7 rounded-md text-ink-muted hover:text-ink hover:bg-subtle flex items-center justify-center transition-colors cursor-pointer"
                    >
                      {showPassword ? (
                        <EyeOff className="w-3.5 h-3.5" />
                      ) : (
                        <Eye className="w-3.5 h-3.5" />
                      )}
                    </button>
                  </div>
                  {fieldErrors.password && (
                    <p className="text-xs text-danger mt-1">{fieldErrors.password}</p>
                  )}
                </div>

                <label className="flex items-center gap-2 pt-0.5 text-xs text-ink-body cursor-pointer select-none">
                  <input
                    type="checkbox"
                    checked={rememberSession}
                    onChange={(e) => setRememberSession(e.target.checked)}
                    className="w-3.5 h-3.5 rounded border-hairline text-accent"
                  />
                  <span>Remember session across browser restarts</span>
                </label>

                <MagneticButton
                  type="submit"
                  disabled={loginMutation.isPending}
                  className="w-full py-2.5 px-4 rounded-lg bg-accent hover:bg-accent-hover text-white text-sm font-semibold transition-colors mt-1"
                >
                  {loginMutation.isPending ? 'Authenticating...' : 'Sign In'}
                </MagneticButton>
              </form>

              <div className="mt-6 pt-5 border-t border-hairline text-center text-xs text-ink-muted">
                Don&apos;t have an account?{' '}
                <Link to="/register" className="font-semibold text-ink hover:underline">
                  Create workspace account
                </Link>
              </div>
            </div>
          </TiltSpotlightCard>
        </motion.div>
      </main>
    </div>
  );
}
