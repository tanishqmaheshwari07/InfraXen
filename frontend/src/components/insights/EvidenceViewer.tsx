import { useMemo, useState } from 'react';
import { ChevronDown, ChevronRight } from 'lucide-react';

const MAX_COLLECTION_ITEMS = 50;
const MAX_RAW_JSON_CHARS = 50_000;

interface EvidenceViewerProps {
  evidence: unknown;
}

function safeJsonStringify(value: unknown, pretty = false): string {
  try {
    const serialized = JSON.stringify(value ?? {}, null, pretty ? 2 : undefined);
    return serialized ?? 'null';
  } catch {
    return '[Unserializable evidence payload]';
  }
}

function isPlainObject(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function renderPrimitive(value: unknown): string {
  if (value === null) return 'null';
  if (value === undefined) return '—';
  if (typeof value === 'boolean') return value ? 'true' : 'false';
  if (typeof value === 'number') return String(value);
  if (typeof value === 'string') return value === '' ? '(empty)' : value;
  return String(value);
}

function EvidenceNode({
  label,
  value,
  depth = 0,
}: {
  label: string;
  value: unknown;
  depth?: number;
}) {
  if (depth >= 6) {
    return (
      <div className="flex items-start justify-between gap-3 py-1.5 text-xs border-b border-hairline last:border-b-0">
        <span className="font-mono text-[11px] text-ink-secondary shrink-0">{label}</span>
        <span className="font-mono text-[11px] text-ink break-all text-right">
          {safeJsonStringify(value)}
        </span>
      </div>
    );
  }

  if (isPlainObject(value)) {
    const entries = Object.entries(value);
    const visibleEntries = entries.slice(0, MAX_COLLECTION_ITEMS);
    const omittedCount = entries.length - visibleEntries.length;
    return (
      <div className="py-1.5 border-b border-hairline last:border-b-0 space-y-1">
        <div className="font-mono text-[11px] font-semibold text-ink-secondary">{label}</div>
        {entries.length === 0 ? (
          <div className="pl-3 font-mono text-[11px] text-ink-muted">(empty object)</div>
        ) : (
          <div className="pl-3 border-l border-border space-y-0.5">
            {visibleEntries.map(([k, v]) => (
              <EvidenceNode key={k} label={k} value={v} depth={depth + 1} />
            ))}
            {omittedCount > 0 && (
              <div className="py-1 font-mono text-[10.5px] text-ink-muted">
                ... {omittedCount} more field{omittedCount === 1 ? '' : 's'} omitted (see Raw
                Evidence)
              </div>
            )}
          </div>
        )}
      </div>
    );
  }

  if (Array.isArray(value)) {
    const visibleItems = value.slice(0, MAX_COLLECTION_ITEMS);
    const omittedCount = value.length - visibleItems.length;
    return (
      <div className="py-1.5 border-b border-hairline last:border-b-0 space-y-1">
        <div className="flex items-center justify-between gap-2">
          <span className="font-mono text-[11px] font-semibold text-ink-secondary">{label}</span>
          <span className="font-mono text-[10px] text-ink-muted">{value.length} items</span>
        </div>
        {value.length === 0 ? (
          <div className="pl-3 font-mono text-[11px] text-ink-muted">(empty list)</div>
        ) : (
          <div className="pl-3 border-l border-border space-y-0.5">
            {visibleItems.map((item, idx) => (
              <EvidenceNode key={idx} label={`[${idx}]`} value={item} depth={depth + 1} />
            ))}
            {omittedCount > 0 && (
              <div className="py-1 font-mono text-[10.5px] text-ink-muted">
                ... {omittedCount} more item{omittedCount === 1 ? '' : 's'} omitted (see Raw Evidence)
              </div>
            )}
          </div>
        )}
      </div>
    );
  }

  return (
    <div className="flex items-start justify-between gap-3 py-1.5 text-xs border-b border-hairline last:border-b-0">
      <span className="font-mono text-[11px] text-ink-secondary shrink-0">{label}</span>
      <span className="font-mono text-[11px] text-ink break-all text-right">
        {renderPrimitive(value)}
      </span>
    </div>
  );
}

export function EvidenceViewer({ evidence }: EvidenceViewerProps) {
  const [rawExpanded, setRawExpanded] = useState(false);

  const normalized = useMemo(() => {
    if (!isPlainObject(evidence)) {
      return null;
    }
    return Object.entries(evidence);
  }, [evidence]);

  const rawJson = useMemo(() => {
    const serialized = safeJsonStringify(evidence ?? {}, true);
    if (serialized.length > MAX_RAW_JSON_CHARS) {
      return `${serialized.slice(0, MAX_RAW_JSON_CHARS)}\n... [truncated at ${MAX_RAW_JSON_CHARS.toLocaleString()} characters]`;
    }
    return serialized;
  }, [evidence]);

  if (!normalized || normalized.length === 0) {
    return (
      <div className="rounded-lg bg-canvas border border-border p-3 text-xs text-ink-secondary">
        No structured evidence recorded for this finding.
      </div>
    );
  }

  const visibleTopLevel = normalized.slice(0, MAX_COLLECTION_ITEMS);
  const omittedTopLevel = normalized.length - visibleTopLevel.length;

  return (
    <div className="space-y-2">
      <div
        role="region"
        aria-label="Structured finding evidence"
        className="rounded-lg bg-canvas border border-border px-3 py-1.5"
      >
        {visibleTopLevel.map(([key, val]) => (
          <EvidenceNode key={key} label={key} value={val} />
        ))}
        {omittedTopLevel > 0 && (
          <div className="py-1.5 font-mono text-[10.5px] text-ink-muted">
            ... {omittedTopLevel} more field{omittedTopLevel === 1 ? '' : 's'} omitted (see Raw
            Evidence)
          </div>
        )}
      </div>

      <div>
        <button
          type="button"
          onClick={() => setRawExpanded((prev) => !prev)}
          aria-expanded={rawExpanded}
          aria-controls="finding-raw-evidence-json"
          className="font-mono text-[10.5px] uppercase tracking-wider text-ink-secondary hover:text-ink inline-flex items-center gap-1 cursor-pointer"
        >
          {rawExpanded ? (
            <ChevronDown className="w-3 h-3" />
          ) : (
            <ChevronRight className="w-3 h-3" />
          )}
          <span>Raw Evidence (JSON)</span>
        </button>

        {rawExpanded && (
          <pre
            id="finding-raw-evidence-json"
            role="region"
            aria-label="Raw evidence JSON"
            className="mt-1.5 rounded-lg bg-canvas border border-hairline p-2.5 font-mono text-[10.5px] leading-4.5 text-ink overflow-x-auto custom-scroll max-h-56"
          >
            {rawJson}
          </pre>
        )}
      </div>
    </div>
  );
}
