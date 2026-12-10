import { useInfiniteQuery } from "@tanstack/react-query";
import { GitBranch, RotateCcw } from "lucide-react";
import { useEffect, useRef, useState } from "react";
import { errorMessage, request } from "../api";
import type { Execution, ExecutionTimelinePage } from "../api";
import { statusLabels } from "./canvas";

export function ExecutionTimeline({ path, execution, running, canEdit, busy, onReplay, onInspect }: {
  path: string;
  execution: Execution;
  running: boolean;
  canEdit: boolean;
  busy: boolean;
  onReplay: () => void;
  onInspect: (id: string) => void;
}) {
  const [open, setOpen] = useState(false);
  const timeline = useInfiniteQuery({
    queryKey: ["execution-timeline", path],
    enabled: open,
    initialPageParam: null as string | null,
    queryFn: ({ pageParam, signal }) => request<ExecutionTimelinePage>(
      path + "/timeline?size=25" + (pageParam ? "&before=" + encodeURIComponent(pageParam) : ""),
      "GET", undefined, signal),
    getNextPageParam: (page) => page.nextBefore,
    refetchInterval: open && running ? 2500 : false,
  });
  const events = timeline.data?.pages.flatMap((page) => page.events) ?? [];
  const previousRunning = useRef(running);
  const refreshTimeline = timeline.refetch;
  useEffect(() => {
    if (previousRunning.current && !running && open) void refreshTimeline();
    previousRunning.current = running;
  }, [open, running, refreshTimeline]);

  return <section className="execution-timeline" aria-label="Linha do tempo da execução">
    <div className="timeline-toolbar">
      <button type="button" aria-expanded={open} onClick={() => setOpen(!open)}>
        <GitBranch size={16} /> Linha do tempo
      </button>
      {execution.replayedFrom && <button type="button" disabled={busy}
        onClick={() => { if (execution.replayedFrom) onInspect(execution.replayedFrom); }}>
        Abrir execução original
      </button>}
      {!running && execution.report && canEdit && <button type="button" disabled={busy || !execution.canReplay}
        onClick={onReplay}><RotateCcw size={16} /> Reexecutar</button>}
      {!running && execution.report && canEdit && !execution.canReplay && <span>Payload original indisponível.</span>}
    </div>
    {open && <div>
      <p>Solicitada em <Timestamp value={execution.requestedAt} />
        {execution.finishedAt && <> · Finalizada em <Timestamp value={execution.finishedAt} /></>}</p>
      {timeline.isPending && <p role="status">Carregando eventos…</p>}
      {timeline.error && <p role="alert" className="error-text">{errorMessage(timeline.error)}</p>}
      {timeline.isSuccess && events.length === 0 && <p>Nenhum evento de nó registrado nesta execução.</p>}
      <ol className="timeline-events">
        {events.map((item) => <li key={item.id}>
          <Timestamp value={item.occurredAt} />
          <span><code>{item.nodeId}</code> · {statusLabels[item.status]} · tentativa {item.nodeAttempt}
            {item.executionAttempt > 1 ? " · processamento " + item.executionAttempt : ""}</span>
          {item.errorCode && <span>{item.errorCode}</span>}
          {item.nextAttemptAt && <span>Próxima tentativa <Timestamp value={item.nextAttemptAt} /></span>}
        </li>)}
      </ol>
      {timeline.hasNextPage && <button type="button" disabled={timeline.isFetchingNextPage}
        onClick={() => { void timeline.fetchNextPage(); }}>Carregar eventos anteriores</button>}
    </div>}
  </section>;
}

function Timestamp({ value }: { value: string }) {
  return <time dateTime={value}>{new Date(value).toLocaleString("pt-BR")}</time>;
}
