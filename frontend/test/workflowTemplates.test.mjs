import assert from "node:assert/strict";
import test from "node:test";
import { workflowTemplates } from "../src/workflowTemplates.ts";

test("exports six independent workflow files with complete trigger paths", () => {
  assert.equal(new Set(workflowTemplates.map(({ id }) => id)).size, 6);
  for (const { file } of workflowTemplates) {
    assert.deepEqual(JSON.parse(JSON.stringify(file)), file);
    assert.equal(file.formatVersion, 1);
    const { nodes, edges } = file.definition;
    const trigger = nodes.filter(({ type }) => ["manual", "schedule", "webhook"].includes(type));
    assert.equal(trigger.length, 1, file.name);
    const visited = new Set([trigger[0].id]);
    for (const { source, target, targetPort } of edges) {
      assert.ok(visited.has(source), file.name);
      assert.equal(targetPort, "in");
      visited.add(target);
    }
    assert.deepEqual(visited, new Set(nodes.map(({ id }) => id)), file.name);
  }
});
