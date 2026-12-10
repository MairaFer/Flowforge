import assert from "node:assert/strict";
import test from "node:test";
import { runDemo } from "../src/demoExecution.ts";
import { workflowTemplates } from "../src/workflowTemplates.ts";

const workflow = (id) => workflowTemplates.find((template) => template.id === id).file.definition;

test("executes only the selected branch and recalculates when input changes", () => {
  const orders = workflow("pedidos");
  const confirmed = runDemo(orders, { disponivel: true });
  assert.deepEqual(confirmed.output, { status: "confirmado" });
  assert.deepEqual(confirmed.steps.map(({ executed }) => executed), [true, true, true, false]);
  assert.deepEqual(runDemo(orders, { disponivel: false }).output, { status: "sem estoque" });
});

test("transforms sample input and reports required fields", () => {
  const integration = workflow("integracao");
  assert.deepEqual(runDemo(integration, { pedido: 42, cliente: "Ana" }).output, { orderId: 42, customerName: "Ana" });
  assert.throws(() => runDemo(integration, {}), /pedido/);
});
