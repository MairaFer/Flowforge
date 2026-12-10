import assert from "node:assert/strict";
import test from "node:test";
import { cloneSelection, copySelection, layoutNodes, pruneGroups } from "../src/editor/graphOperations.ts";

const node = (id) => ({ id, type: "step", position: { x: 5, y: 10 }, config: { value: [1] } });
const edge = (source, target, sourcePort = "out", targetPort = "in") => ({ source, target, sourcePort, targetPort });

test("copies only internal edges and remaps both ends on each paste", () => {
  const source = { nodes: [node("a"), node("b"), node("c")], edges: [edge("a", "b", "true", "left"), edge("b", "c")] };
  const copied = copySelection(source, new Set(["a", "b"]));
  assert.equal(copied.edges.length, 1);
  let id = 0;
  const create = () => "copy-" + ++id;
  const first = cloneSelection(copied, create, 30);
  const second = cloneSelection(copied, create, 60);
  assert.deepEqual(first.edges, [edge("copy-1", "copy-2", "true", "left")]);
  assert.deepEqual(second.edges, [edge("copy-3", "copy-4", "true", "left")]);
  assert.deepEqual(second.nodes[0].position, { x: 65, y: 70 });
  first.nodes[0].config.value.push(2);
  assert.deepEqual(second.nodes[0].config.value, [1]);
  assert.deepEqual(source.nodes[0].config.value, [1]);
});

test("places a join after its longest dependency path and gives branches separate rows", () => {
  const nodes = [node("join"), node("left"), node("right"), node("start"), node("extra")];
  const result = layoutNodes({ nodes, edges: [edge("start", "left"), edge("start", "right"),
    edge("left", "extra"), edge("extra", "join"), edge("right", "join")] });
  const position = Object.fromEntries(result.map(({ id, position }) => [id, position]));
  assert.ok(position.start.x < position.left.x);
  assert.equal(position.left.x, position.right.x);
  assert.notEqual(position.left.y, position.right.y);
  assert.ok(position.extra.x < position.join.x);
  assert.deepEqual(nodes[0].position, { x: 5, y: 10 });
});

test("lays out cyclic and disconnected drafts without losing nodes", () => {
  const nodes = [node("a"), node("b"), node("alone")];
  const result = layoutNodes({ nodes, edges: [edge("a", "b"), edge("b", "a"), edge("missing", "alone")] });
  const position = Object.fromEntries(result.map(({ id, position }) => [id, position]));
  assert.equal(position.a.x, position.b.x);
  assert.notEqual(position.a.y, position.b.y);
  assert.ok(position.alone.x < position.a.x);
});

test("copies complete groups and rewrites their membership to the new node IDs", () => {
  const groups = [{ id: "g", name: "Branch", members: ["a", "b"] }];
  const graph = { nodes: [node("a"), node("b"), node("c")], edges: [], groups };
  assert.deepEqual(copySelection(graph, new Set(["a", "c"])).groups, []);
  let id = 0;
  const clone = cloneSelection(copySelection(graph, new Set(["a", "b"])), () => String(++id), 30);
  assert.deepEqual(clone.groups, [{ id: "3", name: "Branch", members: ["1", "2"] }]);
  assert.deepEqual(graph.groups, groups);
});

test("removing members prunes undersized groups and preserves other group IDs", () => {
  const groups = [{ id: "keep", name: "Keep", members: ["a", "b", "c"] },
    { id: "drop", name: "Drop", members: ["d", "e"] }];
  assert.deepEqual(pruneGroups(groups, new Set(["b", "e"])), [
    { id: "keep", name: "Keep", members: ["a", "c"] },
  ]);
  assert.equal(groups[0].members.length, 3);
});
