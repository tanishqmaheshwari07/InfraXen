import type { SetURLSearchParams } from 'react-router-dom';

export function parseEnumParam<T extends string>(
  raw: string | null,
  allowed: readonly T[],
  fallback: T,
): T {
  if (!raw) return fallback;
  const normalized = raw.trim().toUpperCase();
  return (allowed as readonly string[]).includes(normalized) ? (normalized as T) : fallback;
}

export function parseAllowedStringParam(
  raw: string | null,
  allowed: readonly string[],
): string {
  if (!raw) return '';
  const normalized = raw.trim().toUpperCase();
  return allowed.includes(normalized) ? normalized : '';
}

export function syncUrlSearchParams(
  setSearchParams: SetURLSearchParams,
  updates: Record<string, string | null | undefined>,
) {
  setSearchParams(
    (prev) => {
      const next = new URLSearchParams(prev);
      for (const [key, value] of Object.entries(updates)) {
        const clean = value?.trim();
        if (clean) {
          next.set(key, clean);
        } else {
          next.delete(key);
        }
      }
      return next.toString() === prev.toString() ? prev : next;
    },
    { replace: true },
  );
}
