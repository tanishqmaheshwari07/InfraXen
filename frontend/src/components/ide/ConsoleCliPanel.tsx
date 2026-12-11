import { useRef, useState, type FormEvent } from 'react';
import { Terminal } from 'lucide-react';
import type { CloudConnectionSummary, GraphSummaryResponse, SyncStatusSummary } from '@/services/dashboardService';

interface SyncEntry {
  connection: CloudConnectionSummary;
  sync: SyncStatusSummary | undefined;
}

interface ConsoleCliPanelProps {
  orgName: string | null;
  orgSlug: string | null;
  connections: CloudConnectionSummary[];
  totalCount: number | undefined;
  activeCount: number | undefined;
  staleCount: number | undefined;
  deletedCount: number | undefined;
  syncStatuses: SyncEntry[];
  graphSummary: GraphSummaryResponse | undefined;
}

const QUICK_COMMANDS = [
  'infraxen status',
  'infraxen connections',
  'infraxen inventory',
  'infraxen graph',
  'infraxen sync',
] as const;

interface CliLine {
  id: number;
  tone: 'prompt' | 'info' | 'success' | 'warning' | 'error';
  text: string;
}

const TONE_CLASSES: Record<CliLine['tone'], string> = {
  prompt: 'text-ink font-semibold',
  info: 'text-ink-body',
  success: 'text-[#059669]',
  warning: 'text-[#D97706]',
  error: 'text-[#DC2626]',
};

export function ConsoleCliPanel({
  orgName,
  orgSlug,
  connections,
  totalCount,
  activeCount,
  staleCount,
  deletedCount,
  syncStatuses,
  graphSummary,
}: ConsoleCliPanelProps) {
  const seqRef = useRef(1);
  const [command, setCommand] = useState('');
  const [history, setHistory] = useState<CliLine[]>([
    {
      id: 0,
      tone: 'info',
      text: `Workspace query dispatcher ready for ${orgName ?? 'workspace'}${orgSlug ? ` (/${orgSlug})` : ''}. Click a command chip or type "help".`,
    },
  ]);

  function pushLines(lines: Array<Omit<CliLine, 'id'>>) {
    setHistory((prev) => [
      ...prev.slice(-60),
      ...lines.map((l) => ({ ...l, id: ++seqRef.current })),
    ]);
  }

  function executeCommand(rawInput: string) {
    const trimmed = rawInput.trim();
    if (!trimmed) return;

    const lower = trimmed.toLowerCase();
    if (lower === 'clear') {
      setHistory([]);
      setCommand('');
      return;
    }

    const output: Array<Omit<CliLine, 'id'>> = [{ tone: 'prompt', text: `$ ${trimmed}` }];

    if (lower === 'help') {
      output.push({
        tone: 'info',
        text: 'Supported read-only workspace commands: infraxen status | infraxen connections | infraxen inventory | infraxen graph | infraxen sync | clear',
      });
    } else if (lower === 'infraxen status') {
      output.push({
        tone: 'success',
        text: `org=${orgName ?? 'none'} · connections=${connections.length} · active_resources=${activeCount ?? 0} · stale=${staleCount ?? 0} · deleted=${deletedCount ?? 0}`,
      });
    } else if (lower === 'infraxen connections') {
      if (connections.length === 0) {
        output.push({ tone: 'warning', text: '0 cloud connections configured in active organization.' });
      } else {
        connections.forEach((c) => {
          output.push({
            tone: c.status === 'ACTIVE' ? 'success' : 'warning',
            text: `${c.connectionName} · ${c.provider} · ${c.region} · status=${c.status}`,
          });
        });
      }
    } else if (lower === 'infraxen inventory') {
      output.push({
        tone: 'info',
        text: `PostgreSQL Inventory: total=${totalCount ?? 0}, active=${activeCount ?? 0}, stale=${staleCount ?? 0}, deleted=${deletedCount ?? 0}`,
      });
    } else if (lower === 'infraxen graph') {
      output.push({
        tone: 'info',
        text: `Topology Graph: nodes=${graphSummary?.nodeCount ?? 0}, edges=${graphSummary?.edgeCount ?? 0}, truncated=${Boolean(graphSummary?.truncated)}`,
      });
    } else if (lower === 'infraxen sync') {
      if (syncStatuses.length === 0) {
        output.push({ tone: 'warning', text: 'No cloud connections found in active organization.' });
      } else {
        syncStatuses.forEach(({ connection, sync }) => {
          const st = sync?.syncStatus ?? 'UNKNOWN';
          output.push({
            tone: st === 'FAILED' ? 'error' : st === 'QUEUED' || st === 'IN_PROGRESS' ? 'warning' : 'success',
            text: `${connection.connectionName}: syncStatus=${st} · lastSuccessfulSyncAt=${sync?.lastSuccessfulSyncAt ?? 'never'}`,
          });
        });
      }
    } else {
      output.push({
        tone: 'error',
        text: `Unsupported command "${trimmed}". Only built-in read-only workspace queries are supported (type "help").`,
      });
    }

    pushLines(output);
    setCommand('');
  }

  function handleSubmit(e: FormEvent) {
    e.preventDefault();
    executeCommand(command);
  }

  return (
    <div className="grid grid-cols-1 lg:grid-cols-12 gap-5">
      {/* Live Workspace CLI Dispatcher */}
      <div className="lg:col-span-7 bg-surface border border-hairline rounded-xl overflow-hidden flex flex-col surface-card">
        <div className="px-4 py-2.5 bg-subtle border-b border-hairline flex flex-wrap items-center justify-between gap-2 font-mono text-[11px]">
          <span className="text-ink font-medium inline-flex items-center gap-1.5">
            <Terminal className="w-3.5 h-3.5" />
            <span>InfraXen Query Console</span>
          </span>
          <span className="text-ink-muted text-[10px]">
            Read-only workspace dispatcher · Runs against loaded tenant state
          </span>
        </div>

        {/* Interactive Quick-Command Chips */}
        <div className="px-4 py-2 bg-canvas border-b border-hairline flex flex-wrap items-center gap-1.5">
          {QUICK_COMMANDS.map((cmd) => (
            <button
              key={cmd}
              type="button"
              onClick={() => executeCommand(cmd)}
              className="px-2 py-0.5 rounded bg-surface hover:bg-subtle border border-hairline font-mono text-[10.5px] text-ink-body hover:text-ink transition-colors cursor-pointer"
            >
              {cmd}
            </button>
          ))}
          <button
            type="button"
            onClick={() => executeCommand('help')}
            className="px-2 py-0.5 rounded bg-surface hover:bg-subtle border border-hairline font-mono text-[10.5px] text-ink-muted hover:text-ink transition-colors cursor-pointer"
          >
            help
          </button>
          <button
            type="button"
            onClick={() => executeCommand('clear')}
            className="px-2 py-0.5 rounded bg-surface hover:bg-subtle border border-hairline font-mono text-[10.5px] text-ink-muted hover:text-ink transition-colors cursor-pointer ml-auto"
          >
            clear
          </button>
        </div>

        <div className="h-[190px] p-4 font-mono text-xs overflow-y-auto custom-scroll space-y-1.5 bg-surface">
          {history.map((entry) => (
            <div key={entry.id} className={`${TONE_CLASSES[entry.tone]} break-words`}>
              {entry.text}
            </div>
          ))}
        </div>

        <form
          onSubmit={handleSubmit}
          className="px-4 py-2.5 bg-subtle border-t border-hairline flex items-center gap-2"
        >
          <span className="font-mono text-xs text-ink font-semibold">$</span>
          <input
            type="text"
            aria-label="InfraXen CLI input"
            autoComplete="off"
            value={command}
            onChange={(e) => setCommand(e.target.value)}
            placeholder="infraxen status"
            className="flex-1 bg-transparent font-mono text-xs text-ink outline-none placeholder:text-ink-muted"
          />
        </form>
      </div>

      {/* Presentation-Only Declarative HCL Spec Preview */}
      <div className="lg:col-span-5 bg-surface border border-hairline rounded-xl overflow-hidden flex flex-col surface-card">
        <div className="px-4 py-2.5 bg-subtle border-b border-hairline flex items-center justify-between gap-2 font-mono text-[11px]">
          <span className="text-ink font-medium">Declarative Spec Preview</span>
          <span className="badge-neutral px-2 py-0.5 rounded text-[10px]">Illustrative Sample</span>
        </div>
        <pre className="p-4 font-mono text-xs leading-relaxed text-ink-body overflow-auto flex-1 custom-scroll bg-surface">
          <code>
            {`# Example HCL drift guard spec
resource "aws_vpc" "core" {
  cidr_block           = "10.0.0.0/16"
  enable_dns_hostnames = true
}

`}
            <span className="text-ink font-semibold">
              Live Graph: {graphSummary?.nodeCount ?? 0} nodes · {graphSummary?.edgeCount ?? 0} edges
            </span>
          </code>
        </pre>
      </div>
    </div>
  );
}
