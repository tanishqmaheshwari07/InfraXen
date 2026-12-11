import { AnimatePresence, motion } from 'framer-motion';
import { useToastStore } from '@/stores/toastStore';

const dotColor: Record<string, string> = {
  success: 'bg-[#22C55E]',
  info: 'bg-workspace',
  warning: 'bg-[#F59E0B]',
  danger: 'bg-[#EF4444]',
};

export function ToastViewport() {
  const { toasts, dismissToast } = useToastStore();

  return (
    <div
      aria-live="polite"
      className="fixed bottom-5 right-5 z-[120] flex flex-col gap-2 pointer-events-none max-w-[90vw]"
    >
      <AnimatePresence>
        {toasts.map((toast) => (
          <motion.button
            key={toast.id}
            type="button"
            onClick={() => dismissToast(toast.id)}
            initial={{ opacity: 0, y: 8, scale: 0.98 }}
            animate={{ opacity: 1, y: 0, scale: 1 }}
            exit={{ opacity: 0, y: 6, scale: 0.98 }}
            transition={{ duration: 0.2, ease: [0.22, 1, 0.36, 1] }}
            className="pointer-events-auto text-left px-3.5 py-2 rounded-md bg-surface border border-hairline-strong text-ink font-mono text-xs flex items-center gap-2 surface-card cursor-pointer focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-workspace/40"
          >
            <span
              className={`w-1.5 h-1.5 rounded-full shrink-0 ${dotColor[toast.tone ?? 'success']}`}
            />
            <span className="truncate">{toast.message}</span>
          </motion.button>
        ))}
      </AnimatePresence>
    </div>
  );
}
