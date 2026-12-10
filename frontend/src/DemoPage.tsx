import { useState } from "react";
import type { FormEvent } from "react";
import { Link } from "react-router-dom";
import type { JsonObject } from "./api";
import { runDemo } from "./demoExecution";
import { workflowTemplates } from "./workflowTemplates";

const samples: Record<string, JsonObject> = {
  pedidos: { disponivel: true },
  leads: { interessado: false },
  integracao: { pedido: 42, cliente: "Ana" },
};

export function DemoPage({ fullAppUrl }: { fullAppUrl?: string }) {
  const [selected, setSelected] = useState(workflowTemplates[0]);
  const [input, setInput] = useState(() => JSON.stringify(samples[selected.id], null, 2));
  const [result, setResult] = useState<ReturnType<typeof runDemo>>();
  const [problem, setProblem] = useState("");

  function execute(event: FormEvent) {
    event.preventDefault();
    setResult(undefined);
    setProblem("");
    try {
      let parsed: unknown;
      try { parsed = JSON.parse(input); }
      catch { throw new Error("Informe um JSON válido."); }
      if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
        throw new Error("A entrada precisa ser um objeto JSON.");
      }
      setResult(runDemo(selected.file.definition, parsed as JsonObject));
    } catch (error) {
      setProblem(error instanceof Error ? error.message : "Falha na demonstração.");
    }
  }

  return <main className="public-templates demo-page">
    <nav aria-label="FlowForge"><Link to="/templates">Galeria de templates</Link>
      {fullAppUrl && <a href={fullAppUrl}>Abrir aplicativo completo</a>}
    </nav>
    <h1>Demonstração do FlowForge</h1>
    <p>Altere a entrada de exemplo e veja o caminho percorrido e a saída. A execução acontece no navegador.</p>
    <div className="template-grid">
      <form className="template-card" onSubmit={execute}>
        <label>Workflow<select value={selected.id} onChange={(event) => {
          const next = workflowTemplates.find(({ id }) => id === event.target.value);
          if (!next) return;
          setSelected(next);
          setInput(JSON.stringify(samples[next.id] ?? {}, null, 2));
          setResult(undefined);
          setProblem("");
        }}>{workflowTemplates.map(({ id, file }) => <option key={id} value={id}>{file.name}</option>)}</select></label>
        <p>{selected.file.description}</p>
        <label>Entrada JSON<textarea value={input} maxLength={8000} spellCheck={false} onChange={(event) => {
          setInput(event.target.value);
          setResult(undefined);
          setProblem("");
        }} /></label>
        <button className="primary">Executar demonstração</button>
        {problem && <p role="alert" className="error-text">{problem}</p>}
      </form>
      <section className="template-card" aria-label="Resultado da execução">
        <h2>Caminho do workflow</h2>
        <ol>{selected.file.definition.nodes.map((node, index) => <li key={node.id}>
          <code>{node.id}</code> · {node.type}
          {result && (result.steps[index].executed ? " · Executado" : " · Ignorado")}
        </li>)}</ol>
        {result && <><p role="status">Execução concluída</p><h2>Saída JSON</h2>
          <pre>{JSON.stringify(result.output, null, 2)}</pre></>}
      </section>
    </div>
  </main>;
}
