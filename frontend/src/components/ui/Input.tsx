import { forwardRef, useId, type InputHTMLAttributes, type ReactNode } from 'react';
import { cn } from '@/lib/cn';

export interface InputProps extends InputHTMLAttributes<HTMLInputElement> {
  label?: string;
  error?: string;
  hint?: string;
  leftIcon?: ReactNode;
  mono?: boolean;
}

export const Input = forwardRef<HTMLInputElement, InputProps>(function Input(
  { label, error, hint, leftIcon, mono = false, className, id, ...props },
  ref,
) {
  const generatedId = useId();
  const inputId = id ?? generatedId;
  const messageId = error ? `${inputId}-error` : hint ? `${inputId}-hint` : undefined;

  return (
    <div className="w-full space-y-1.5">
      {label && (
        <label htmlFor={inputId} className="block text-xs font-medium text-ink">
          {label}
        </label>
      )}
      <div className="relative flex items-center">
        {leftIcon && (
          <span
            aria-hidden="true"
            className="absolute left-3 text-ink-secondary pointer-events-none flex items-center"
          >
            {leftIcon}
          </span>
        )}
        <input
          ref={ref}
          id={inputId}
          aria-invalid={Boolean(error) || undefined}
          aria-describedby={messageId}
          className={cn(
            'w-full h-9 rounded-lg bg-surface border text-sm text-ink placeholder:text-ink-muted transition-colors',
            'focus:outline-none focus-visible:ring-2 focus-visible:ring-workspace/25 focus-visible:border-workspace',
            'disabled:bg-subtle disabled:text-ink-secondary disabled:cursor-not-allowed',
            leftIcon ? 'pl-9 pr-3' : 'px-3',
            mono ? 'font-mono text-xs' : 'font-sans',
            error ? 'border-danger focus-visible:border-danger focus-visible:ring-danger/20' : 'border-border',
            className,
          )}
          {...props}
        />
      </div>
      {error && (
        <p id={messageId} role="alert" className="text-xs text-danger">
          {error}
        </p>
      )}
      {!error && hint && (
        <p id={messageId} className="text-xs text-ink-secondary">
          {hint}
        </p>
      )}
    </div>
  );
});
