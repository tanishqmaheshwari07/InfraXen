import { Loader2 } from 'lucide-react';
import { cn } from '@/lib/cn';

export function Spinner({ className }: { className?: string }) {
  return <Loader2 className={cn('w-5 h-5 animate-spin text-accent', className)} />;
}

export function Skeleton({ className }: { className?: string }) {
  return <div className={cn('animate-pulse rounded-lg bg-subtle', className)} />;
}

export function PageLoader({ label = 'Loading workspace...' }: { label?: string }) {
  return (
    <div className="min-h-[260px] w-full flex flex-col items-center justify-center gap-3 text-center">
      <div className="w-10 h-10 rounded-xl bg-surface border border-border surface-card flex items-center justify-center">
        <Spinner className="w-5 h-5" />
      </div>
      <p className="font-mono text-xs text-ink-secondary">{label}</p>
    </div>
  );
}
