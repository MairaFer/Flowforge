import { Download, Plus } from "lucide-react";
import { downloadWorkflowFile, workflowTemplates } from "./workflowTemplates";
import type { WorkflowFile } from "./workflowTemplates";

export function TemplateGallery({ busy, onImport }: { busy?: boolean; onImport?: (file: WorkflowFile) => void }) {
  return <section className="template-gallery" aria-labelledby="template-title">
    <h1 id="template-title">Templates de automação</h1>
    <p>Experimente gatilhos, condições e saídas JSON com dados de exemplo.</p>
    <div className="template-grid">
      {workflowTemplates.map(({ id, file, usage }) => <article className="template-card" key={id}>
        <h2>{file.name}</h2>
        <p>{file.description}</p>
        <p>{usage}</p>
        <div className="template-actions">
          {onImport && <button className="primary" disabled={busy} onClick={() => onImport(file)}>
            <Plus size={16} /> Criar rascunho</button>}
          <button onClick={() => downloadWorkflowFile(file, id + ".json")}>
            <Download size={16} /> Baixar JSON</button>
        </div>
      </article>)}
    </div>
  </section>;
}
