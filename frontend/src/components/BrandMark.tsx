import { cn } from '@/lib/cn';

interface BrandMarkProps {
  size?: 'sm' | 'md';
  showText?: boolean;
  className?: string;
}

export function BrandMark({ size = 'md', showText = true, className }: BrandMarkProps) {
  const boxSize = size === 'sm' ? 'w-7 h-7' : 'w-8 h-8';
  const iconSize = size === 'sm' ? 14 : 16;

  return (
    <span className={cn('inline-flex items-center gap-2.5 shrink-0 group', className)}>
      <span
        className={cn(
          boxSize,
          'rounded-md bg-surface border border-hairline group-hover:border-hairlineStrong surface-card flex items-center justify-center text-ink transition-colors',
        )}
      >
        <svg width={iconSize} height={iconSize} viewBox="0 0 24 24" fill="none" aria-hidden="true">
          <path
            d="M12 2.5L20.5 7.25V16.75L12 21.5L3.5 16.75V7.25L12 2.5Z"
            stroke="currentColor"
            strokeWidth="1.8"
          />
          <path
            d="M12 7.5L16.5 10.1V15.3L12 17.9L7.5 15.3V10.1L12 7.5Z"
            fill="currentColor"
          />
        </svg>
      </span>
      {showText && (
        <span className="font-display font-bold tracking-[-0.025em] text-base text-ink">
          InfraXen
        </span>
      )}
    </span>
  );
}
