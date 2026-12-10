import { useQuery, useQueryClient } from "@tanstack/react-query";
import { KeyRound, Pencil, Plus, RotateCcw, Trash2 } from "lucide-react";
import { useState } from "react";
import type { FormEvent } from "react";
import { errorMessage, request } from "./api";

const kinds = {
  API_KEY: { label: "Chave de API", fields: ["headerName", "key"] },
  BEARER: { label: "Token Bearer", fields: ["token"] },
  BASIC: { label: "Autenticação básica", fields: ["username", "password"] },
  SMTP: { label: "SMTP", fields: ["host", "port", "username", "password"] },
  POSTGRES: { label: "PostgreSQL", fields: ["host", "port", "database", "username", "password"] },
  WEBHOOK_SECRET: { label: "Segredo de webhook", fields: ["secret"] },
} as const;
type Kind = keyof typeof kinds;

const labels: Record<string, string> = {
  headerName: "Nome do cabeçalho", key: "Chave", token: "Token", username: "Usuário",
  password: "Senha", host: "Servidor", port: "Porta", database: "Banco de dados", secret: "Segredo",
};
const sensitive = new Set(["key", "token", "password", "secret"]);

interface Credential {
  id: string;
  name: string;
  kind: Kind;
  keyId: string;
  updatedAt: string;
}

export function CredentialPanel({ workspaceId }: { workspaceId: string }) {
  const base = "/workspaces/" + workspaceId + "/credentials";
  const cache = useQueryClient();
  const [page, setPage] = useState(0);
  const [editing, setEditing] = useState<Credential | "new" | null>(null);
  const [busy, setBusy] = useState(false);
  const [problem, setProblem] = useState("");
  const credentials = useQuery({
    queryKey: ["credentials", workspaceId, page],
    queryFn: () => request<Credential[]>(base + "?page=" + page + "&size=10"),
  });

  async function mutate(operation: () => Promise<unknown>) {
    setBusy(true);
    setProblem("");
    try {
      await operation();
      setEditing(null);
      await cache.invalidateQueries({ queryKey: ["credentials", workspaceId] });
    } catch (error) {
      setProblem(errorMessage(error));
    } finally {
      setBusy(false);
    }
  }

  return <section className="credential-panel" aria-labelledby="credentials-title">
    <div className="version-heading">
      <h2 id="credentials-title"><KeyRound size={17} /> Credenciais</h2>
      <button className="primary" disabled={busy} onClick={() => setEditing("new")}><Plus size={16} /> Nova credencial</button>
    </div>
    {problem && <p className="error-text" role="alert">{problem}</p>}
    {credentials.error && <p className="error-text" role="alert">{errorMessage(credentials.error)}</p>}
    {credentials.isPending && <p role="status">Carregando credenciais…</p>}
    {editing && <CredentialForm key={editing === "new" ? "new" : editing.id}
      original={editing === "new" ? undefined : editing} busy={busy} onClose={() => setEditing(null)}
      onSave={(name, kind, value) => void mutate(() => editing === "new"
        ? request<Credential>(base, "POST", { name, kind, value })
        : request<Credential>(base + "/" + editing.id, "PUT", { name, value }))} />}
    {credentials.data?.length === 0 && <p>Nenhuma credencial nesta página.</p>}
    {credentials.data?.map((credential) => <div className="schedule-row" key={credential.id}>
      <div><strong>{credential.name}</strong>
        <p>{kinds[credential.kind].label} · chave {credential.keyId} · atualizado em {new Date(credential.updatedAt).toLocaleString("pt-BR")}</p>
      </div>
      <div className="timeline-toolbar">
        <button disabled={busy} onClick={() => setEditing(credential)}><Pencil size={15} /> Editar</button>
        <button disabled={busy} onClick={() => void mutate(() =>
          request<Credential>(base + "/" + credential.id + "/rekey", "POST"))}><RotateCcw size={15} /> Usar chave ativa</button>
        <button disabled={busy} aria-label={"Excluir " + credential.name} onClick={() => {
          if (window.confirm("Excluir esta credencial?")) {
            void mutate(() => request<void>(base + "/" + credential.id, "DELETE"));
          }
        }}><Trash2 size={15} /></button>
      </div>
    </div>)}
    {(page > 0 || credentials.data?.length === 10) && <div className="pagination">
      <button disabled={page === 0} onClick={() => setPage(page - 1)}>Anterior</button>
      <button disabled={credentials.data?.length !== 10} onClick={() => setPage(page + 1)}>Próxima</button>
    </div>}
  </section>;
}

function CredentialForm({ original, busy, onSave, onClose }: {
  original?: Credential;
  busy: boolean;
  onSave: (name: string, kind: Kind, value?: Record<string, string>) => void;
  onClose: () => void;
}) {
  const [kind, setKind] = useState<Kind>(original?.kind ?? "API_KEY");
  const [replace, setReplace] = useState(!original);
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const fields = new FormData(event.currentTarget);
    const value = replace ? Object.fromEntries(kinds[kind].fields.map((key) => [key, String(fields.get(key))])) : undefined;
    onSave(String(fields.get("name")), kind, value);
  }

  return <form className="schedule-form" onSubmit={submit} autoComplete="off">
    <fieldset disabled={busy}>
      <label>Nome<input name="name" required maxLength={100} defaultValue={original?.name} /></label>
      <label>Tipo<select value={kind} disabled={Boolean(original)} onChange={(event) => setKind(event.target.value as Kind)}>
        {Object.entries(kinds).map(([id, type]) => <option key={id} value={id}>{type.label}</option>)}
      </select></label>
      {original && <label className="schedule-enabled"><input type="checkbox" checked={replace}
        onChange={(event) => setReplace(event.target.checked)} /> Substituir valores</label>}
      {replace && kinds[kind].fields.map((key) => <label key={key}>{labels[key]}
        <input name={key} required maxLength={2048} type={sensitive.has(key) ? "password" : key === "port" ? "number" : "text"}
          min={key === "port" ? 1 : undefined} max={key === "port" ? 65535 : undefined}
          autoComplete={sensitive.has(key) ? "new-password" : "off"} />
      </label>)}
      <div className="timeline-toolbar">
        <button className="primary">Salvar credencial</button>
        <button type="button" onClick={onClose}>Fechar</button>
      </div>
    </fieldset>
  </form>;
}
