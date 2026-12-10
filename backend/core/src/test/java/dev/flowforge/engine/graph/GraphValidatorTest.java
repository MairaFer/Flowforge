package dev.flowforge.engine.graph;

import dev.flowforge.engine.graph.GraphValidation.Code;
import dev.flowforge.engine.graph.GraphValidation.Issue;
import dev.flowforge.engine.graph.WorkflowGraph.Edge;
import dev.flowforge.engine.graph.WorkflowGraph.Node;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GraphValidatorTest {
    private final GraphValidator validator = new GraphValidator(List.of(
        new NodeType("manual", true, Set.of(), Set.of("out")),
        new NodeType("step", false, Set.of("in"), Set.of("out")),
        new NodeType("branch", false, Set.of("in"), Set.of("yes", "no")),
        new NodeType("merge", false, Set.of("left", "right"), Set.of("out"))));

    @Test
    void ordersIndependentBranchesBeforeTheMergeAndPreservesPorts() {
        Node start = node("start", "manual");
        Node decision = node("decision", "branch");
        Node left = node("left", "step");
        Node right = node("right", "step");
        Node join = node("join", "merge");
        Edge yes = new Edge("decision", "yes", "left", "in");
        Edge no = new Edge("decision", "no", "right", "in");
        Edge leftMerge = new Edge("left", "out", "join", "left");
        Edge rightMerge = new Edge("right", "out", "join", "right");

        CompiledGraph result = validator.validate(new WorkflowGraph(List.of(join, right, start, decision, left),
            List.of(yes, no, leftMerge, rightMerge, edge("start", "decision")))).graph().orElseThrow();

        assertEquals(List.of(start, decision, left, right, join), result.topologicalOrder());
        assertEquals(List.of(start), result.triggers());
        assertEquals(List.of(yes, no), result.outgoing("decision"));
        assertEquals(List.of(leftMerge, rightMerge), result.incoming("join"));
        assertThrows(UnsupportedOperationException.class, () -> result.outgoing("decision").clear());
    }

    @Test
    void treatsConnectionsOnDifferentPortsAsDistinctDependencies() {
        Node start = node("start", "manual");
        Node join = node("join", "merge");
        Edge left = new Edge("start", "out", "join", "left");
        Edge right = new Edge("start", "out", "join", "right");
        CompiledGraph result = validator.validate(new WorkflowGraph(List.of(join, start), List.of(left, right)))
            .graph().orElseThrow();
        assertEquals(List.of(start, join), result.topologicalOrder());
        assertEquals(List.of(left, right), result.incoming("join"));
    }

    @Test
    void acceptsMultipleTriggersAndAnIndependentTriggerOnlyPath() {
        Node first = node("first", "manual");
        Node second = node("second", "manual");
        Node third = node("third", "manual");
        Node action = node("action", "step");
        CompiledGraph result = validator.validate(new WorkflowGraph(List.of(action, first, second, third),
            List.of(edge("first", "action"), edge("second", "action")))).graph().orElseThrow();
        assertEquals(List.of(first, second, third), result.triggers());
        assertEquals(List.of(first, second, third, action), result.topologicalOrder());
    }

    @Test
    void reportsInvalidEndpointsPortsAndDuplicateConnections() {
        Edge valid = edge("start", "action");
        WorkflowGraph graph = new WorkflowGraph(List.of(node("start", "manual"), node("action", "step")),
            List.of(valid, valid, edge("missing", "action"), new Edge("start", "bad", "action", "bad"),
                edge("action", "start"), new Edge("start", null, null, "in")));
        GraphValidation result = validator.validate(graph);
        assertTrue(result.graph().isEmpty());
        assertEquals(List.of(
            new Issue(Code.DUPLICATE_EDGE, null, 1),
            new Issue(Code.UNKNOWN_ENDPOINT, "missing", 2),
            new Issue(Code.INVALID_SOURCE_PORT, "start", 3),
            new Issue(Code.INVALID_TARGET_PORT, "action", 3),
            new Issue(Code.TRIGGER_INPUT, "start", 4),
            new Issue(Code.INVALID_SOURCE_PORT, "start", 5),
            new Issue(Code.UNKNOWN_ENDPOINT, null, 5)), result.issues());
    }

    @Test
    void rejectsEmptyGraphsMissingTriggersAndInvalidNodeIdentifiers() {
        assertEquals(List.of(new Issue(Code.EMPTY_GRAPH, null, null)),
            validator.validate(new WorkflowGraph(List.of(), List.of())).issues());
        List<Issue> missingTrigger = validator.validate(new WorkflowGraph(List.of(node("action", "step")), List.of()))
            .issues();
        assertTrue(missingTrigger.contains(new Issue(Code.MISSING_TRIGGER, null, null)));
        assertEquals(List.of(new Issue(Code.MISSING_NODE_ID, "", null),
            new Issue(Code.DUPLICATE_NODE_ID, "start", null),
            new Issue(Code.UNKNOWN_NODE_TYPE, "start", null)), validator.validate(new WorkflowGraph(
                List.of(node("", "manual"), node("start", "manual"), node("start", "unknown")), List.of())).issues());
    }

    @Test
    void distinguishesUnreachableComponentsFromIsolatedNodes() {
        WorkflowGraph graph = new WorkflowGraph(
            List.of(node("start", "manual"), node("orphan", "step"), node("dependent", "step"), node("alone", "step")),
            List.of(edge("orphan", "dependent")));
        assertEquals(List.of(new Issue(Code.UNREACHABLE_NODE, "orphan", null),
            new Issue(Code.UNREACHABLE_NODE, "dependent", null), new Issue(Code.DISCONNECTED_NODE, "alone", null)),
            validator.validate(graph).issues());
    }

    @Test
    void reportsBothReachableCyclesAndUnreachableSelfLoops() {
        WorkflowGraph graph = new WorkflowGraph(
            List.of(node("start", "manual"), node("a", "step"), node("b", "step"), node("isolated", "step")),
            List.of(edge("start", "a"), edge("a", "b"), edge("b", "a"), edge("isolated", "isolated")));
        GraphValidation result = validator.validate(graph);
        assertTrue(result.graph().isEmpty());
        assertEquals(List.of(new Issue(Code.CYCLE, null, null), new Issue(Code.UNREACHABLE_NODE, "isolated", null)),
            result.issues());
    }

    @Test
    void ordersAChainOfFiveHundredNodes() {
        List<Node> nodes = new ArrayList<>();
        List<Edge> edges = new ArrayList<>();
        nodes.add(node("0", "manual"));
        for (int index = 1; index < 500; index++) {
            nodes.add(node(Integer.toString(index), "step"));
            edges.add(edge(Integer.toString(index - 1), Integer.toString(index)));
        }
        WorkflowGraph graph = new WorkflowGraph(nodes.reversed(), edges);
        assertEquals(nodes, validator.validate(graph).graph().orElseThrow().topologicalOrder());
    }

    private static Node node(String id, String type) {
        return new Node(id, type);
    }

    private static Edge edge(String source, String target) {
        return new Edge(source, "out", target, "in");
    }
}
