import { useQuery, useQueryClient } from "@tanstack/react-query";
import { CalendarClock, Pencil, Plus, Trash2 } from "lucide-react";
import { useState } from "react";
import type { FormEvent } from "react";
import { errorMessage, request } from "../api";
import type { Version } from "../api";

type Mode = "INTERVAL" | "CRON";
interface ScheduleDraft {
  workflowId: string;
  version: number;
  triggerId: string;
  mode: Mode;
  intervalMinutes: number | null;
  cron: string | null;
  timeZone: string;
  enabled: boolean;
}
interface Schedule extends ScheduleDraft {
  id: string;
  nextRunAt: string | null;
  lastExecutionId: string | null;
}

export function SchedulePanel({ workspaceId, workflowId, published, canEdit, onInspect }: {
  workspaceId: string;
  workflowId: string;
  published?: Version;
  canEdit: boolean;
  onInspect: (id: string) => void;
}) {
  const base = "/workspaces/" + workspaceId + "/schedules";
  const cache = useQueryClient();
  const [editing, setEditing] = useState<Schedule | "new" | null>(null);
  const [page, setPage] = useState(0);
  const [busy, setBusy] = useState(false);
  const [problem, setProblem] = useState("");
  const schedules = useQuery({
    queryKey: ["schedules", workspaceId, workflowId, page],
    queryFn: () => request<Schedule[]>(base + "?workflowId=" + workflowId + "&size=10&page=" + page),
    refetchInterval: 15_000,
  });
  const triggers = published?.definition.nodes.filter((node) => node.type === "schedule") ?? [];

  async function mutate(callback: () => Promise<unknown>) {
    setBusy(true);
    setProblem("");
    try {
      await callback();
      setEditing(null);
      await cache.invalidateQueries({ queryKey: ["schedules", workspaceId, workflowId] });
    } catch (error) {
      setProblem(errorMessage(error));
    } finally {
      setBusy(false);
    }
  }

  return <section className="schedule-panel" aria-labelledby="schedule-title">
    <div className="version-heading">
      <h2 id="schedule-title"><CalendarClock size={17} /> Agendamentos</h2>
      {canEdit && <button className="primary" disabled={busy || !triggers.length}
        onClick={() => setEditing("new")}><Plus size={16} /> Novo agendamento</button>}
    </div>
    {canEdit && !triggers.length && <p>Publique uma versão com um gatilho agendado para criar agendamentos.</p>}
    {problem && <p className="error-text" role="alert">{problem}</p>}
    {schedules.error && <p className="error-text" role="alert">{errorMessage(schedules.error)}</p>}
    {schedules.isPending && <p role="status">Carregando agendamentos…</p>}
    {editing && <ScheduleForm key={editing === "new" ? "new" : editing.id}
      original={editing === "new" ? undefined : editing} workflowId={workflowId} version={published?.version}
      triggers={triggers.map((node) => node.id)} busy={busy} onClose={() => setEditing(null)}
      onSave={(draft) => void mutate(() => request<Schedule>(
        editing === "new" ? base : base + "/" + editing.id, editing === "new" ? "POST" : "PUT", draft))} />}
    {schedules.data?.length === 0 && <p>Nenhum agendamento nesta página.</p>}
    {schedules.data?.map((schedule) => <div className="schedule-row" key={schedule.id}>
      <div>
        <strong>{schedule.mode === "INTERVAL" ? "A cada " + schedule.intervalMinutes + " min" : schedule.cron}</strong>
        <p>Versão {schedule.version} · {schedule.timeZone} · {schedule.enabled ? "Ativo" : "Pausado"}</p>
        {schedule.nextRunAt && <p>Próxima execução: <time dateTime={schedule.nextRunAt}>
          {new Date(schedule.nextRunAt).toLocaleString("pt-BR", { timeZone: schedule.timeZone, timeZoneName: "short" })}
        </time></p>}
      </div>
      <div className="timeline-toolbar">
        {schedule.lastExecutionId && <button disabled={busy}
          onClick={() => { if (schedule.lastExecutionId) onInspect(schedule.lastExecutionId); }}>Última execução</button>}
        {canEdit && <>
          <button disabled={busy} onClick={() => setEditing(schedule)}><Pencil size={15} /> Editar</button>
          <button disabled={busy} onClick={() => void mutate(() => request<Schedule>(base + "/" + schedule.id, "PUT",
            { ...schedule, enabled: !schedule.enabled }))}>{schedule.enabled ? "Pausar" : "Ativar"}</button>
          <button disabled={busy} aria-label="Excluir agendamento" onClick={() => {
            if (window.confirm("Excluir este agendamento?")) {
              void mutate(() => request<void>(base + "/" + schedule.id, "DELETE"));
            }
          }}><Trash2 size={15} /></button>
        </>}
      </div>
    </div>)}
    {(page > 0 || schedules.data?.length === 10) && <div className="pagination">
      <button disabled={page === 0} onClick={() => setPage(page - 1)}>Anterior</button>
      <button disabled={schedules.data?.length !== 10} onClick={() => setPage(page + 1)}>Próxima</button>
    </div>}
  </section>;
}

function ScheduleForm({ original, workflowId, version, triggers, busy, onSave, onClose }: {
  original?: Schedule;
  workflowId: string;
  version?: number;
  triggers: string[];
  busy: boolean;
  onSave: (draft: ScheduleDraft) => void;
  onClose: () => void;
}) {
  const [mode, setMode] = useState<Mode>(original?.mode ?? "INTERVAL");
  const [preset, setPreset] = useState("CUSTOM");
  const [cron, setCron] = useState(original?.cron ?? "0 0 9 * * MON-FRI");
  const pinned = original?.version ?? version;
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!pinned) return;
    const data = new FormData(event.currentTarget);
    onSave({ workflowId, version: pinned, triggerId: original?.triggerId ?? String(data.get("trigger")),
      mode, intervalMinutes: mode === "INTERVAL" ? Number(data.get("minutes")) : null,
      cron: mode === "CRON" ? cron : null, timeZone: String(data.get("zone")), enabled: data.has("enabled") });
  }

  return <form className="schedule-form" onSubmit={submit}>
    <fieldset disabled={busy}>
      {original ? <p>Versão {original.version} · <code>{original.triggerId}</code></p>
        : <label>Gatilho da versão {version}<select name="trigger" required>
          {triggers.map((id) => <option key={id} value={id}>{id}</option>)}
        </select></label>}
      <label>Frequência<select value={mode} onChange={(event) => setMode(event.target.value === "CRON" ? "CRON" : "INTERVAL")}>
        <option value="INTERVAL">Intervalo</option><option value="CRON">CRON</option>
      </select></label>
      <label>Fuso horário<input name="zone" required maxLength={100}
        defaultValue={original?.timeZone ?? Intl.DateTimeFormat().resolvedOptions().timeZone} /></label>
      {mode === "INTERVAL" ? <label>Intervalo em minutos<input name="minutes" type="number" required min={1}
        max={525600} step={1} defaultValue={original?.intervalMinutes ?? 60} /></label> : <>
        <label>Recorrência<select value={preset} onChange={(event) => {
          const selected = event.target.value;
          setPreset(selected);
          if (selected !== "CUSTOM") setCron(selected);
        }}>
          <option value="CUSTOM">Personalizada</option><option value="0 0 9 * * *">Diária às 09h</option>
          <option value="0 0 9 * * MON">Semanal na segunda, às 09h</option>
          <option value="0 0 9 1 * *">Mensal no dia 1, às 09h</option>
        </select></label>
        <label>Expressão CRON<input required maxLength={120} value={cron}
          onChange={(event) => { setPreset("CUSTOM"); setCron(event.target.value); }} /></label>
      </>}
      <label className="schedule-enabled"><input name="enabled" type="checkbox" defaultChecked={original?.enabled ?? true} />
        Ativar agendamento</label>
      <div className="timeline-toolbar">
        <button className="primary" disabled={!pinned}>Salvar agendamento</button>
        <button type="button" onClick={onClose}>Fechar</button>
      </div>
    </fieldset>
  </form>;
}
