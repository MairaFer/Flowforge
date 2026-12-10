import { useQuery } from "@tanstack/react-query";
import { Activity, CalendarClock, CheckCircle2, Clock3, GitBranch, RefreshCw } from "lucide-react";
import { useState } from "react";
import { Link } from "react-router-dom";
import { Bar, BarChart, CartesianGrid, Cell, Pie, PieChart, ResponsiveContainer, Tooltip, XAxis, YAxis } from "recharts";
import { errorMessage, request } from "../api";
import type { ExecutionSummary } from "../api";
import { auditActionLabel } from "../AuditPanel";
import { dashboardRange, localDateValue } from "./range";
import type { Period } from "./range";

interface StatusCounts { succeeded: number; failed: number; cancelled: number; active: number }
interface Dashboard {
  workflows: { total: number; published: number; active: number; inactive: number; archived: number };
  executions: StatusCounts & { total: number; averageDurationMs: number | null };
  rates: { success: number | null; failure: number | null };
  granularity: "hour" | "day";
  series: (StatusCounts & { time: string })[];
  recent: { id: string; workflowId: string; workflowName: string; version: number;
    status: ExecutionSummary["status"]; requestedAt: string }[];
  topWorkflows: { workflowId: string; name: string; executions: number }[];
  upcoming: { scheduleId: string; workflowId: string; workflowName: string; version: number;
    nextRunAt: string; timeZone: string }[];
  activity: { id: string; actorName: string | null; action: string; createdAt: string }[];
  canReadAudit: boolean;
}

const labels = { "24h": "24 h", "7d": "7 dias", "30d": "30 dias", "90d": "90 dias", custom: "Personalizado" };
const statuses = { QUEUED: "Na fila", RUNNING: "Em execução", SUCCESS: "Concluída",
  FAILED: "Falhou", CANCELLED: "Cancelada" };
const colors = { succeeded: "#57cfad", failed: "#ef829a", cancelled: "#e4b776", active: "#a08bfc" };
const number = new Intl.NumberFormat("pt-BR");
const percentage = new Intl.NumberFormat("pt-BR", { style: "percent", maximumFractionDigits: 1 });
const tooltipStyle = { background: "#232336", borderColor: "#484663", color: "#f2f1fa" };

export default function DashboardPanel({ workspaceId, onAudit }: { workspaceId: string; onAudit: () => void }) {
  const [period, setPeriod] = useState<Period>("7d");
  const [now, setNow] = useState(() => new Date());
  const [start, setStart] = useState(() => localDateValue(new Date()));
  const [end, setEnd] = useState(start);
  const zone = Intl.DateTimeFormat().resolvedOptions().timeZone || "UTC";
  const range = dashboardRange(period, now, start, end);
  const data = useQuery({
    queryKey: ["dashboard", workspaceId, range?.from, range?.to, zone],
    enabled: range !== null,
    queryFn: ({ signal }) => request<Dashboard>("/workspaces/" + workspaceId + "/analytics?" +
      new URLSearchParams({ from: range?.from ?? "", to: range?.to ?? "", timeZone: zone }), "GET", undefined, signal),
  });
  const view = data.data;
  const bucketLabel = (value: string) => new Date(value).toLocaleString("pt-BR", view?.granularity === "hour"
    ? { timeZone: zone, hour: "2-digit", minute: "2-digit" }
    : { timeZone: zone, month: "2-digit", day: "2-digit" });

  return <section className="dashboard" aria-labelledby="dashboard-title">
    <div className="dashboard-header">
      <h2 id="dashboard-title"><Activity size={18} /> Visão geral</h2>
      <div className="dashboard-filters" role="group" aria-label="Período do dashboard">
        {Object.entries(labels).map(([key, label]) => <button key={key} aria-pressed={period === key}
          onClick={() => { setNow(new Date()); setPeriod(key as Period); }}>{label}</button>)}
        <button className="icon-button" title="Atualizar" aria-label="Atualizar métricas" onClick={() => {
          if (period === "custom" && range) void data.refetch();
          else setNow(new Date());
        }}><RefreshCw size={16} /></button>
      </div>
    </div>
    {period === "custom" && <div className="dashboard-dates">
      <label>De<input type="date" value={start} onChange={(event) => setStart(event.target.value)} /></label>
      <label>Até<input type="date" min={start} value={end} onChange={(event) => setEnd(event.target.value)} /></label>
    </div>}
    {!range && <p role="alert" className="error-text">Escolha um período válido de até 366 dias.</p>}
    {range && data.isPending && <p role="status">Carregando indicadores…</p>}
    {data.error && <p role="alert" className="error-text">{errorMessage(data.error)}</p>}
    {view && <>
      <div className="dashboard-metrics">
        <div><GitBranch size={18} /><span>Workflows</span><strong>{number.format(view.workflows.total)}</strong>
          <small>{view.workflows.active} ativos · {view.workflows.inactive} inativos · {view.workflows.archived} arquivados</small>
          <small>{view.workflows.published} publicados</small></div>
        <div><Activity size={18} /><span>Execuções no período</span><strong>{number.format(view.executions.total)}</strong>
          <small>{view.executions.active} na fila ou em execução</small></div>
        <div><CheckCircle2 size={18} /><span>Taxa de sucesso</span>
          <strong>{view.rates.success === null ? "–" : percentage.format(view.rates.success)}</strong>
          <small>{view.rates.failure === null ? "Sem sucessos ou falhas" : percentage.format(view.rates.failure) + " de falhas"}</small></div>
        <div><Clock3 size={18} /><span>Duração média</span>
          <strong>{view.executions.averageDurationMs === null ? "–" : formatDuration(view.executions.averageDurationMs)}</strong>
          <small>Execuções concluídas ou com falha</small></div>
      </div>
      <div className="dashboard-grid charts">
        <section className="dashboard-card"><h3>Execuções ao longo do tempo</h3>
          {view.executions.total === 0 ? <p>Nenhuma execução no período.</p> : <>
            <div className="dashboard-chart"><ResponsiveContainer width="100%" height="100%" minWidth={0}>
              <BarChart data={view.series} accessibilityLayer>
                <CartesianGrid vertical={false} stroke="#34334a" />
                <XAxis dataKey="time" tickFormatter={bucketLabel} minTickGap={18} tick={{ fill: "#aaa9c0", fontSize: 11 }} />
                <YAxis allowDecimals={false} tick={{ fill: "#aaa9c0", fontSize: 11 }} width={35} />
                <Tooltip labelFormatter={(label) => typeof label === "string" ? bucketLabel(label) : label}
                  contentStyle={tooltipStyle} cursor={{ fill: "#2b293d" }} />
                <Bar dataKey="succeeded" name="Concluídas" stackId="status" fill={colors.succeeded} isAnimationActive={false} />
                <Bar dataKey="failed" name="Falhas" stackId="status" fill={colors.failed} isAnimationActive={false} />
                <Bar dataKey="cancelled" name="Canceladas" stackId="status" fill={colors.cancelled} isAnimationActive={false} />
                <Bar dataKey="active" name="Em andamento" stackId="status" fill={colors.active} isAnimationActive={false} />
              </BarChart>
            </ResponsiveContainer></div>
            <div className="dashboard-legend">
              <LegendItem name="Concluídas" value={view.executions.succeeded} color={colors.succeeded} />
              <LegendItem name="Falhas" value={view.executions.failed} color={colors.failed} />
              <LegendItem name="Canceladas" value={view.executions.cancelled} color={colors.cancelled} />
              <LegendItem name="Em andamento" value={view.executions.active} color={colors.active} />
            </div>
          </>}
        </section>
        <section className="dashboard-card"><h3>Sucesso e falha</h3>
          {view.rates.success === null ? <p>Nenhum resultado conclusivo no período.</p> : <>
            <div className="dashboard-chart"><ResponsiveContainer width="100%" height="100%" minWidth={0}>
              <PieChart accessibilityLayer>
                <Pie data={[{ name: "Concluídas", value: view.executions.succeeded },
                  { name: "Falhas", value: view.executions.failed }]} dataKey="value" nameKey="name"
                  innerRadius="56%" outerRadius="82%" paddingAngle={3} stroke="none" isAnimationActive={false}>
                  <Cell fill={colors.succeeded} /><Cell fill={colors.failed} />
                </Pie>
                <Tooltip contentStyle={tooltipStyle} />
              </PieChart>
            </ResponsiveContainer></div>
            <div className="dashboard-legend">
              <LegendItem name="Concluídas" value={view.executions.succeeded} color={colors.succeeded} />
              <LegendItem name="Falhas" value={view.executions.failed} color={colors.failed} />
            </div>
          </>}
        </section>
      </div>
      <div className="dashboard-grid">
        <section className="dashboard-card"><h3>Execuções recentes</h3>
          {view.recent.length === 0 && <p>Nenhuma execução neste período.</p>}
          <ul>{view.recent.map((run) => <li key={run.id}>
            <Link to={"/workflows/" + run.workflowId + "?execution=" + run.id}>{run.workflowName}</Link>
            <small>{statuses[run.status]} · v{run.version} · {formatDate(run.requestedAt, zone)}</small>
          </li>)}</ul>
        </section>
        <section className="dashboard-card"><h3>Workflows mais executados</h3>
          {view.topWorkflows.length === 0 && <p>Nenhum workflow executado neste período.</p>}
          <ul>{view.topWorkflows.map((workflow) => <li key={workflow.workflowId}>
            <Link to={"/workflows/" + workflow.workflowId}>{workflow.name}</Link>
            <small>{number.format(workflow.executions)} execução(ões)</small>
          </li>)}</ul>
        </section>
        <section className="dashboard-card"><h3><CalendarClock size={16} /> Próximos agendamentos</h3>
          {view.upcoming.length === 0 && <p>Nenhum agendamento ativo.</p>}
          <ul>{view.upcoming.map((item) => <li key={item.scheduleId}>
            <Link to={"/workflows/" + item.workflowId}>{item.workflowName}</Link>
            <small>v{item.version} · {formatDate(item.nextRunAt, item.timeZone)}</small>
          </li>)}</ul>
        </section>
        {view.canReadAudit && <section className="dashboard-card"><h3>Atividades recentes</h3>
          {view.activity.length === 0 && <p>Nenhuma atividade registrada.</p>}
          <ul>{view.activity.map((event) => <li key={event.id}>
            <span>{event.actorName ?? "Conta indisponível"} · {auditActionLabel(event.action)}</span>
            <small>{formatDate(event.createdAt, zone)}</small>
          </li>)}</ul>
          <button onClick={onAudit}>Abrir auditoria</button>
        </section>}
      </div>
    </>}
  </section>;
}

function LegendItem({ name, value, color }: { name: string; value: number; color: string }) {
  return <span><i style={{ background: color }} />{name} · {number.format(value)}</span>;
}

function formatDuration(value: number) {
  return value < 1000 ? number.format(value) + " ms" : new Intl.NumberFormat("pt-BR", { maximumFractionDigits: 1 })
    .format(value / 1000) + " s";
}

function formatDate(value: string, timeZone: string) {
  return new Date(value).toLocaleString("pt-BR", { timeZone, dateStyle: "short", timeStyle: "short" });
}
