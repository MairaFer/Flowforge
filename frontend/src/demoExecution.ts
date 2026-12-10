import type { Definition, Json, JsonObject } from "./api";

function resolve(value: Json, input: JsonObject): Json {
  if (typeof value === "string") {
    const field = /^\{\{trigger\.body\.([\w]+)\}\}$/.exec(value)?.[1];
    if (!field) return value;
    if (!Object.hasOwn(input, field)) throw new Error(`Inclua o campo “${field}” na entrada.`);
    return input[field];
  }
  if (Array.isArray(value)) return value.map((item) => resolve(item, input));
  if (value && typeof value === "object") {
    return Object.fromEntries(Object.entries(value).map(([key, item]) => [key, resolve(item, input)]));
  }
  return value;
}

// Runs only the built-in demo templates. The editor's full engine runs on the server.
export function runDemo(definition: Definition, input: JsonObject) {
  const reached = new Set(["start"]);
  let output: Json = null;
  const steps = definition.nodes.map((node) => {
    if (!reached.has(node.id)) return { id: node.id, executed: false };
    let port = "out";
    if (node.type === "if") {
      port = String(resolve(node.config?.left ?? null, input) === resolve(node.config?.right ?? null, input));
    }
    if (node.type === "generate-json") output = resolve(node.config?.value ?? null, input);
    for (const edge of definition.edges) {
      if (edge.source === node.id && edge.sourcePort === port) reached.add(edge.target);
    }
    return { id: node.id, executed: true };
  });
  return { output, steps };
}
