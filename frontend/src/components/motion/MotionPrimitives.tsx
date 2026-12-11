import { useRef, type ButtonHTMLAttributes, type HTMLAttributes, type MouseEvent, type ReactNode } from 'react';
import { motion, useMotionValue, useReducedMotion, useSpring } from 'framer-motion';
import { cn } from '@/lib/cn';

export const SPRING_EASE = [0.22, 1, 0.36, 1] as const;

export const SPRING_TRANSITION = {
  duration: 0.42,
  ease: SPRING_EASE,
} as const;

interface MagneticButtonProps extends Omit<ButtonHTMLAttributes<HTMLButtonElement>, 'children'> {
  children: ReactNode;
  innerClassName?: string;
}

/**
 * Magnetic pointer-reactive button matching the flagship prototype spring physics.
 */
export function MagneticButton({
  children,
  className,
  innerClassName,
  onClick,
  disabled,
  type = 'button',
  ...props
}: MagneticButtonProps) {
  const prefersReduced = useReducedMotion();
  const ref = useRef<HTMLButtonElement | null>(null);

  const rawX = useMotionValue(0);
  const rawY = useMotionValue(0);
  const x = useSpring(rawX, { stiffness: 320, damping: 22 });
  const y = useSpring(rawY, { stiffness: 320, damping: 22 });

  const innerRawX = useMotionValue(0);
  const innerRawY = useMotionValue(0);
  const innerX = useSpring(innerRawX, { stiffness: 320, damping: 22 });
  const innerY = useSpring(innerRawY, { stiffness: 320, damping: 22 });

  function handleMouseMove(e: MouseEvent<HTMLButtonElement>) {
    if (prefersReduced || disabled || !ref.current) return;
    const rect = ref.current.getBoundingClientRect();
    const dx = (e.clientX - (rect.left + rect.width / 2)) / (rect.width / 2 || 1);
    const dy = (e.clientY - (rect.top + rect.height / 2)) / (rect.height / 2 || 1);
    rawX.set(dx * 5.5);
    rawY.set(dy * 4.5);
    innerRawX.set(dx * 5.5 * 0.3);
    innerRawY.set(dy * 4.5 * 0.3);
  }

  function handleMouseLeave() {
    rawX.set(0);
    rawY.set(0);
    innerRawX.set(0);
    innerRawY.set(0);
  }

  return (
    <motion.button
      ref={ref}
      type={type}
      disabled={disabled}
      onClick={onClick}
      onMouseMove={handleMouseMove}
      onMouseLeave={handleMouseLeave}
      whileTap={prefersReduced || disabled ? undefined : { scale: 0.975 }}
      style={prefersReduced ? undefined : { x, y }}
      className={cn(
        'relative cursor-pointer focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-accent disabled:opacity-60 disabled:cursor-not-allowed',
        className,
      )}
      {...(props as Record<string, unknown>)}
    >
      <motion.span
        style={prefersReduced ? undefined : { x: innerX, y: innerY }}
        className={cn('inline-flex items-center justify-center pointer-events-none', innerClassName)}
      >
        {children}
      </motion.span>
    </motion.button>
  );
}

interface TiltSpotlightCardProps extends HTMLAttributes<HTMLDivElement> {
  children: ReactNode;
}

/**
 * 3D perspective tilt + monochrome hairline radial spotlight container.
 */
export function TiltSpotlightCard({
  children,
  className,
  onMouseMove,
  onMouseLeave,
  ...props
}: TiltSpotlightCardProps) {
  const prefersReduced = useReducedMotion();
  const ref = useRef<HTMLDivElement | null>(null);

  const rawRx = useMotionValue(0);
  const rawRy = useMotionValue(0);
  const rotateX = useSpring(rawRx, { stiffness: 260, damping: 24 });
  const rotateY = useSpring(rawRy, { stiffness: 260, damping: 24 });

  function handleMouseMove(e: MouseEvent<HTMLDivElement>) {
    if (ref.current) {
      const rect = ref.current.getBoundingClientRect();
      const px = e.clientX - rect.left;
      const py = e.clientY - rect.top;
      ref.current.style.setProperty('--mx', `${px.toFixed(1)}px`);
      ref.current.style.setProperty('--my', `${py.toFixed(1)}px`);
      if (!prefersReduced) {
        const nx = (px / (rect.width || 1) - 0.5) * 2;
        const ny = (py / (rect.height || 1) - 0.5) * 2;
        rawRx.set(-ny * 2.4);
        rawRy.set(nx * 2.4);
      }
    }
    onMouseMove?.(e);
  }

  function handleMouseLeave(e: MouseEvent<HTMLDivElement>) {
    rawRx.set(0);
    rawRy.set(0);
    onMouseLeave?.(e);
  }

  return (
    <motion.div
      ref={ref}
      data-tilt-card
      onMouseMove={handleMouseMove}
      onMouseLeave={handleMouseLeave}
      style={
        prefersReduced
          ? undefined
          : {
              transformPerspective: 1000,
              rotateX,
              rotateY,
            }
      }
      className={cn(className)}
      {...(props as Record<string, unknown>)}
    >
      {children}
    </motion.div>
  );
}

export function MotionReveal({
  children,
  className,
  delay = 0,
}: {
  children: ReactNode;
  className?: string;
  delay?: number;
}) {
  const prefersReduced = useReducedMotion();

  if (prefersReduced) {
    return <div className={className}>{children}</div>;
  }

  return (
    <motion.div
      initial={{ opacity: 0, y: 22 }}
      whileInView={{ opacity: 1, y: 0 }}
      viewport={{ once: true, amount: 0.12 }}
      transition={{ duration: 0.65, delay, ease: SPRING_EASE }}
      className={className}
    >
      {children}
    </motion.div>
  );
}
