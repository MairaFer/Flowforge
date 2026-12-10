import type { Definition, Json } from "./api";

export interface WorkflowFile {
  formatVersion: 1;
  name: string;
  description: string;
  tags: string[];
  definition: Definition;
}

type Trigger = "manual" | "schedule" | "webhook";

interface Template {
  id: string;
  file: WorkflowFile;
  usage: string;
}

function sample(trigger: Trigger, output: Json): Definition {
  return {
    nodes: [
      { id: "start", type: trigger, position: { x: 0, y: 0 } },
      { id: "result", type: "generate-json", position: { x: 245, y: 0 }, config: { value: output } },
    ],
    edges: [{ source: "start", sourcePort: "out", target: "result", targetPort: "in" }],
  };
}

function decision(trigger: Trigger, left: Json, right: Json, yes: Json, no: Json): Definition {
  return {
    nodes: [
      { id: "start", type: trigger, position: { x: 0, y: 0 } },
      { id: "check", type: "if", position: { x: 245, y: 0 }, config: { left, right } },
      { id: "matched", type: "generate-json", position: { x: 490, y: -90 }, config: { value: yes } },
      { id: "unmatched", type: "generate-json", position: { x: 490, y: 90 }, config: { value: no } },
    ],
    edges: [
      { source: "start", sourcePort: "out", target: "check", targetPort: "in" },
      { source: "check", sourcePort: "true", target: "matched", targetPort: "in" },
      { source: "check", sourcePort: "false", target: "unmatched", targetPort: "in" },
    ],
  };
}

function template(id: string, name: string, description: string, usage: string, definition: Definition): Template {
  return { id, usage, file: { formatVersion: 1, name, description, tags: [id], definition } };
}

export const workflowTemplates: readonly Template[] = [
  template("pedidos", "Processamento de pedidos", "Classifica pedidos pela disponibilidade informada no webhook.",
    'Envie {"disponivel":true} ou {"disponivel":false} ao webhook.',
    decision("webhook", "{{trigger.body.disponivel}}", true, { status: "confirmado" }, { status: "sem estoque" })),
  template("monitoramento", "Monitoramento de APIs", "Classifica um status HTTP de exemplo e produz um resultado em JSON.",
    "Configure um agendamento e altere o código de exemplo no nó Condição para simular uma falha.",
    decision("schedule", 503, 200, { status: "disponível" }, { status: "falha", alerta: true })),
  template("relatorios", "Relatório automático", "Gera um resumo de vendas com dados de exemplo em JSON.",
    "Configure um agendamento e consulte o JSON na saída da execução.",
    sample("schedule", { moeda: "BRL", pedidos: 12, total: 1789.5 })),
  template("leads", "Qualificação de leads", "Classifica um lead pelo campo de interesse enviado ao webhook.",
    'Envie {"interessado":true} ou {"interessado":false} ao webhook.',
    decision("webhook", "{{trigger.body.interessado}}", true, { prioridade: "alta" }, { prioridade: "normal" })),
  template("integracao", "Integração entre sistemas", "Transforma um pedido em um JSON com os campos do sistema de destino.",
    'Execute manualmente com {"pedido":42,"cliente":"Ana"}.',
    sample("manual", { orderId: "{{trigger.body.pedido}}", customerName: "{{trigger.body.cliente}}" })),
  template("estoque", "Monitoramento de estoque", "Simula um alerta de reposição quando o saldo de um produto chega a zero.",
    "Configure um agendamento e ajuste o saldo de exemplo no nó Condição.",
    decision("schedule", 0, 0, { sku: "SKU-100", alerta: "repor" }, { sku: "SKU-100", alerta: null })),
];

export function downloadWorkflowFile(file: unknown, filename: string) {
  const blob = new Blob([JSON.stringify(file)], { type: "application/json" });
  const url = URL.createObjectURL(blob);
  const link = document.createElement("a");
  link.href = url;
  link.download = filename;
  link.click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}
