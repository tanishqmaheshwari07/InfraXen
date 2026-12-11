import { useState, type FormEvent } from 'react';
import { useMutation } from '@tanstack/react-query';
import { motion, useReducedMotion } from 'framer-motion';
import { AlertCircle, CheckCircle2, Eye, EyeOff } from 'lucide-react';
import { Link, useNavigate } from 'react-router-dom';
import { BrandMark } from '@/components/BrandMark';
import {
  MagneticButton,
  SPRING_EASE,
  TiltSpotlightCard,
} from '@/components/motion/MotionPrimitives';
import { SignInLiquidScene } from '@/components/three/SignInLiquidScene';
import type { NormalizedApiError } from '@/lib/apiClient';
import { authService } from '@/services/authService';

interface RegisterFieldErrors {
  name?: string;
  email?: string;
  password?: string;
  confirmPassword?: string;
}

export function RegisterPage() {
  const navigate = useNavigate();
  const prefersReduced = useReducedMotion();

  const [name, setName] = useState('');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [confirmPassword, setConfirmPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [showConfirmPassword, setShowConfirmPassword] = useState(false);
  const [fieldErrors, setFieldErrors] = useState<RegisterFieldErrors>({});
  const [apiError, setApiError] = useState<string | null>(null);
  const [registeredEmail, setRegisteredEmail] = useState<string | null>(null);

  const registerMutation = useMutation({
    mutationFn: authService.register,
    onSuccess: (data) => {
      setRegisteredEmail(data.email);
      setPassword('');
      setConfirmPassword('');
    },
    onError: (error: NormalizedApiError) => {
      if (error.validationErrors) {
        setFieldErrors({
          name: error.validationErrors.name,
          email: error.validationErrors.email,
          password: error.validationErrors.password,
        });
      }
      setApiError(error.message);
    },
  });

  function validateForm(): boolean {
    const errors: RegisterFieldErrors = {};
    const trimmedName = name.trim();
    const trimmedEmail = email.trim();

    if (!trimmedName) {
      errors.name = 'Full name is required';
    } else if (trimmedName.length < 2 || trimmedName.length > 100) {
      errors.name = 'Name must be between 2 and 100 characters';
    }

    if (!trimmedEmail) {
      errors.email = 'Email is required';
    } else if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(trimmedEmail)) {
      errors.email = 'Please provide a valid email address';
    }

    if (!password) {
      errors.password = 'Password is required';
    } else if (password.length < 8 || password.length > 72) {
      errors.password = 'Password must be between 8 and 72 characters';
    }

    if (!confirmPassword) {
      errors.confirmPassword = 'Please confirm your password';
    } else if (confirmPassword !== password) {
      errors.confirmPassword = 'Passwords do not match';
    }

    setFieldErrors(errors);
    return Object.keys(errors).length === 0;
  }

  function handleSubmit(event: FormEvent) {
    event.preventDefault();
    setApiError(null);
    if (!validateForm()) return;

    registerMutation.mutate({
      name: name.trim(),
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
          className="w-full max-w-[420px]"
        >
          <TiltSpotlightCard className="rounded-2xl bg-surface border border-hairline float-card p-8">
            <div className="relative z-10">
              <div className="text-center mb-6">
                <h1 className="font-display text-2xl font-bold tracking-[-0.03em] text-ink mb-2">
                  Create Workspace
                </h1>
                <p className="text-[13.5px] text-ink-body leading-relaxed">
                  Register to manage organizations, AWS connections, and cloud resource topology.
                </p>
              </div>

              {registeredEmail ? (
                <div className="space-y-5">
                  <div className="rounded-xl badge-emerald p-4 flex items-start gap-3">
                    <CheckCircle2 className="w-5 h-5 shrink-0 mt-0.5" />
                    <div className="space-y-1">
                      <div className="text-sm font-semibold text-ink">Registration complete</div>
                      <p className="text-xs text-ink-body leading-relaxed">
                        Your account for{' '}
                        <span className="font-mono text-ink">{registeredEmail}</span> has been
                        created. Continue to sign in and access your workspace.
                      </p>
                    </div>
                  </div>
                  <MagneticButton
                    onClick={() => navigate('/login', { state: { registeredEmail } })}
                    className="w-full py-2.5 px-4 rounded-lg bg-accent hover:bg-accent-hover text-white text-sm font-semibold transition-colors"
                  >
                    Continue to Sign In
                  </MagneticButton>
                </div>
              ) : (
                <>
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
                      <label htmlFor="reg-name" className="block text-xs font-medium text-ink mb-1">
                        Full Name
                      </label>
                      <input
                        id="reg-name"
                        type="text"
                        autoComplete="name"
                        value={name}
                        onChange={(e) => {
                          setName(e.target.value);
                          if (fieldErrors.name) {
                            setFieldErrors((prev) => ({ ...prev, name: undefined }));
                          }
                        }}
                        placeholder="Alex Morgan"
                        className="w-full px-3.5 py-2.5 rounded-lg bg-canvas border border-hairline focus:border-hairline-strong text-sm text-ink placeholder:text-ink-muted outline-none transition-colors"
                      />
                      {fieldErrors.name && (
                        <p className="text-xs text-danger mt-1">{fieldErrors.name}</p>
                      )}
                    </div>

                    <div>
                      <label htmlFor="reg-email" className="block text-xs font-medium text-ink mb-1">
                        Work Email
                      </label>
                      <input
                        id="reg-email"
                        type="email"
                        autoComplete="email"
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
                      <label htmlFor="reg-pass" className="block text-xs font-medium text-ink mb-1">
                        Password
                      </label>
                      <div className="relative">
                        <input
                          id="reg-pass"
                          type={showPassword ? 'text' : 'password'}
                          autoComplete="new-password"
                          value={password}
                          onChange={(e) => {
                            setPassword(e.target.value);
                            if (fieldErrors.password) {
                              setFieldErrors((prev) => ({ ...prev, password: undefined }));
                            }
                          }}
                          placeholder="Minimum 8 characters"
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
                      {fieldErrors.password ? (
                        <p className="text-xs text-danger mt-1">{fieldErrors.password}</p>
                      ) : (
                        <p className="text-[11px] text-ink-muted mt-1">
                          Must be between 8 and 72 characters.
                        </p>
                      )}
                    </div>

                    <div>
                      <label
                        htmlFor="reg-confirm"
                        className="block text-xs font-medium text-ink mb-1"
                      >
                        Confirm Password
                      </label>
                      <div className="relative">
                        <input
                          id="reg-confirm"
                          type={showConfirmPassword ? 'text' : 'password'}
                          autoComplete="new-password"
                          value={confirmPassword}
                          onChange={(e) => {
                            setConfirmPassword(e.target.value);
                            if (fieldErrors.confirmPassword) {
                              setFieldErrors((prev) => ({ ...prev, confirmPassword: undefined }));
                            }
                          }}
                          placeholder="Re-enter your password"
                          className="w-full pl-3.5 pr-10 py-2.5 rounded-lg bg-canvas border border-hairline focus:border-hairline-strong text-sm text-ink placeholder:text-ink-muted outline-none transition-colors"
                        />
                        <button
                          type="button"
                          onClick={() => setShowConfirmPassword((prev) => !prev)}
                          aria-label={
                            showConfirmPassword ? 'Hide confirm password' : 'Show confirm password'
                          }
                          className="absolute right-2.5 top-1/2 -translate-y-1/2 w-7 h-7 rounded-md text-ink-muted hover:text-ink hover:bg-subtle flex items-center justify-center transition-colors cursor-pointer"
                        >
                          {showConfirmPassword ? (
                            <EyeOff className="w-3.5 h-3.5" />
                          ) : (
                            <Eye className="w-3.5 h-3.5" />
                          )}
                        </button>
                      </div>
                      {fieldErrors.confirmPassword && (
                        <p className="text-xs text-danger mt-1">{fieldErrors.confirmPassword}</p>
                      )}
                    </div>

                    <MagneticButton
                      type="submit"
                      disabled={registerMutation.isPending}
                      className="w-full py-2.5 px-4 rounded-lg bg-accent hover:bg-accent-hover text-white text-sm font-semibold transition-colors mt-1"
                    >
                      {registerMutation.isPending ? 'Creating account...' : 'Create Account'}
                    </MagneticButton>
                  </form>

                  <div className="mt-6 pt-5 border-t border-hairline text-center text-xs text-ink-muted">
                    Already have an account?{' '}
                    <Link to="/login" className="font-semibold text-ink hover:underline">
                      Sign In
                    </Link>
                  </div>
                </>
              )}
            </div>
          </TiltSpotlightCard>
        </motion.div>
      </main>
    </div>
  );
}
