package dev.flowforge.engine.execution;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.flowforge.engine.execution.WorkflowEngine.ErrorCode;
import dev.flowforge.engine.execution.WorkflowEngine.Request;
import dev.flowforge.engine.execution.WorkflowEngine.Status;
import dev.flowforge.engine.graph.WorkflowGraph;
import dev.flowforge.engine.graph.WorkflowGraph.Edge;
import dev.flowforge.engine.graph.WorkflowGraph.Node;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorkflowEngineTest {
    private final ObjectMapper json = new ObjectMapper();
    private final WorkflowEngine engine = new WorkflowEngine(LocalExecutors.registry());

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void executesOnlyTheSelectedBranchAndMergesItsOutput(boolean approved) throws JsonProcessingException {
        WorkflowGraph graph = new WorkflowGraph(List.of(new Node("start", "manual"), new Node("check", "if"),
            new Node("approved", "generate-json"), new Node("declined", "generate-json"), new Node("join", "merge")),
            List.of(edge("start", "check"), new Edge("check", "true", "approved", "in"),
                new Edge("check", "false", "declined", "in"), new Edge("approved", "out", "join", "left"),
                new Edge("declined", "out", "join", "right")));
        Map<String, ObjectNode> configs = Map.of("check", object("""
            {"left":"{{trigger.body.approved}}","right":true}
            """), "approved", object("""
            {"value":{"status":"approved","total":"{{nodes.start.output.body.total}}"}}
            """), "declined", object("""
            {"value":{"status":"declined","total":"{{nodes.start.output.body.total}}"}}
            """));
        Request request = request(graph, object("""
            {"body":{"approved":%s,"total":42}}
            """.formatted(approved)), configs);
        var report = engine.execute(request);

        String active = approved ? "approved" : "declined";
        String inactive = approved ? "declined" : "approved";
        assertEquals(request.executionId(), report.executionId());
        assertEquals(Status.SUCCESS, report.status());
        assertEquals(Status.SUCCESS, report.nodes().get(active).status());
        assertEquals(Status.SKIPPED, report.nodes().get(inactive).status());
        assertEquals(json.readTree("""
            [{"status":"%s","total":42}]
            """.formatted(active)), report.nodes().get("join").outputs().get("out"));
    }

    @Test
    void mergesTwoActiveBranchesInPortOrder() throws JsonProcessingException {
        WorkflowGraph graph = new WorkflowGraph(List.of(new Node("start", "manual"), new Node("left", "generate-json"),
            new Node("right", "generate-json"), new Node("join", "merge")), List.of(edge("start", "right"),
                edge("start", "left"), new Edge("right", "out", "join", "right"),
                new Edge("left", "out", "join", "left")));
        var report = engine.execute(request(graph, object("{}"), Map.of(
            "left", object("{\"value\":1}"), "right", object("{\"value\":2}"))));
        assertEquals(json.readTree("[1,2]"), report.nodes().get("join").outputs().get("out"));
    }

    @Test
    void resolvesTypedValuesAndScalarInterpolationWithoutReinterpretingPayload() throws JsonProcessingException {
        WorkflowGraph graph = new WorkflowGraph(List.of(new Node("start", "manual"), new Node("set", "set-variable"),
            new Node("generate", "generate-json")), List.of(edge("start", "set"), edge("set", "generate")));
        var report = engine.execute(request(graph, object("""
            {"body":{"literal":"{{trigger.body.secret}}","secret":"private","items":[{"id":9}]}}
            """), Map.of("set", object("""
            {"name":"order","value":"{{ trigger.body.items.0.id }}"}
            """), "generate", object("""
            {"value":["order=${{variables.order}}","{{variables.order}}","{{trigger.body.literal}}",
                "{{trigger.body.items}}"]}
            """))));

        assertEquals(9, report.variables().path("order").intValue());
        assertEquals(json.readTree("""
            ["order=$9",9,"{{trigger.body.secret}}",[{"id":9}]]
            """), report.nodes().get("generate").outputs().get("out"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{{trigger.body.missing}}", "{{T(java.lang.Runtime)}}", "{{trigger..body}}",
        "data={{trigger.body}}", "{{trigger.body.items.2}}"})
    void failsInvalidExpressionsAndSkipsRemainingNodes(String expression) throws JsonProcessingException {
        WorkflowGraph graph = new WorkflowGraph(
            List.of(new Node("start", "manual"), new Node("broken", "generate-json"), new Node("later", "generate-json")),
            List.of(edge("start", "broken"), edge("broken", "later")));
        ObjectNode configuration = json.createObjectNode().put("value", expression);
        var report = engine.execute(request(graph, object("{\"body\":{\"items\":[]}}"),
            Map.of("broken", configuration, "later", object("{\"value\":true}"))));

        assertEquals(Status.FAILED, report.status());
        assertEquals(ErrorCode.INVALID_NODE_INPUT, report.nodes().get("broken").error());
        assertEquals(Status.SKIPPED, report.nodes().get("later").status());
        assertTrue(report.nodes().get("later").outputs().isEmpty());
    }

    @Test
    void boundsExpansionBeforeMaterializingTheGeneratedValue() throws JsonProcessingException {
        WorkflowGraph graph = new WorkflowGraph(List.of(new Node("start", "manual"), new Node("expand", "generate-json")),
            List.of(edge("start", "expand")));
        ObjectNode payload = json.createObjectNode().put("data", "x".repeat(100_000));
        ObjectNode config = json.createObjectNode().put("value", "{{trigger.data}}".repeat(20));
        var report = engine.execute(request(graph, payload, Map.of("expand", config)));
        assertEquals(Status.FAILED, report.status());
        assertEquals(ErrorCode.DATA_LIMIT_EXCEEDED, report.nodes().get("expand").error());
        assertTrue(report.nodes().get("expand").outputs().isEmpty());
    }

    @Test
    void distributedStepsResolveOnlyTheirAncestorsAndMergeInPortOrder() throws JsonProcessingException {
        WorkflowGraph graph = new WorkflowGraph(List.of(new Node("start", "manual"),
            new Node("left", "set-variable"), new Node("right", "generate-json"), new Node("join", "merge")),
            List.of(edge("start", "left"), edge("start", "right"), new Edge("left", "out", "join", "left"),
                new Edge("right", "out", "join", "right")));
        Request request = request(graph, object("{\"order\":42}"), Map.of(
            "left", object("{\"name\":\"order\",\"value\":\"{{trigger.order}}\"}"),
            "right", object("{\"value\":\"{{trigger.order}}\"}")));
        var plan = engine.plan(request);
        var completed = new java.util.LinkedHashMap<String, WorkflowEngine.StepResult>();
        for (String id : List.of("start", "right", "left", "join")) {
            Node node = graph.nodes().stream().filter(candidate -> candidate.id().equals(id)).findFirst().orElseThrow();
            completed.put(id, plan.executeNode(node, completed, WorkflowEngine.Observer.NONE));
        }
        var report = plan.finish(java.time.Instant.now(), completed);
        assertEquals(Status.SUCCESS, report.status());
        assertEquals(json.readTree("[{\"order\":42},42]"), report.nodes().get("join").outputs().get("out"));
        assertEquals(42, report.variables().path("order").intValue());
    }

    @Test
    void marksTimedOutInvocationsWithoutPublishingOutputs() throws JsonProcessingException {
        Node start = new Node("start", "manual");
        WorkflowGraph graph = new WorkflowGraph(List.of(start), List.of());
        var result = engine.plan(request(graph, object("{}"), Map.of())).executeNode(start, Map.of(),
            WorkflowEngine.Observer.NONE, (executor, input) -> { throw new java.util.concurrent.TimeoutException(); });
        assertEquals(Status.FAILED, result.run().status());
        assertEquals(ErrorCode.NODE_TIMEOUT, result.run().error());
        assertTrue(result.run().outputs().isEmpty());
    }

    @Test
    void completedSiblingIsUnavailableWithoutAnExplicitDependency() throws JsonProcessingException {
        Node start = new Node("start", "manual");
        Node left = new Node("left", "generate-json");
        Node right = new Node("right", "generate-json");
        var graph = new WorkflowGraph(List.of(start, left, right), List.of(edge("start", "left"), edge("start", "right")));
        var plan = engine.plan(request(graph, object("{}"), Map.of(
            "left", object("{\"value\":42}"), "right", object("{\"value\":\"{{nodes.left.output}}\"}"))));
        var trigger = plan.executeNode(start, Map.of(), WorkflowEngine.Observer.NONE);
        var sibling = plan.executeNode(left, Map.of("start", trigger), WorkflowEngine.Observer.NONE);
        var result = plan.executeNode(right, Map.of("start", trigger, "left", sibling), WorkflowEngine.Observer.NONE);
        assertEquals(Status.FAILED, result.run().status());
        assertEquals(ErrorCode.INVALID_NODE_INPUT, result.run().error());
    }

    @Test
    void observesNodeTransitionsAndCancelsBeforeTheNextNode() throws JsonProcessingException {
        WorkflowGraph graph = new WorkflowGraph(List.of(new Node("start", "manual"),
            new Node("later", "generate-json")), List.of(edge("start", "later")));
        java.util.List<String> statuses = new java.util.ArrayList<>();
        var observer = new WorkflowEngine.Observer() {
            @Override
            public boolean isCancellationRequested() {
                return statuses.contains("start:SUCCESS");
            }

            @Override
            public void onNodeStatus(String nodeId, Status status) {
                statuses.add(nodeId + ":" + status);
            }
        };
        var report = engine.execute(request(graph, object("{}"), Map.of()), observer);
        assertEquals(Status.CANCELLED, report.status());
        assertEquals(Status.SUCCESS, report.nodes().get("start").status());
        assertEquals(Status.CANCELLED, report.nodes().get("later").status());
        assertEquals(List.of("start:RUNNING", "start:SUCCESS", "later:CANCELLED"), statuses);
    }

    @Test
    void selectsOneTriggerAndRejectsUnknownTriggers() throws JsonProcessingException {
        WorkflowGraph graph = new WorkflowGraph(List.of(new Node("start", "manual"), new Node("other", "manual")),
            List.of());
        var report = engine.execute(request(graph, object("{}"), Map.of()));
        assertEquals(Status.SUCCESS, report.nodes().get("start").status());
        assertEquals(Status.SKIPPED, report.nodes().get("other").status());
        assertThrows(IllegalArgumentException.class, () -> engine.execute(new Request(
            UUID.randomUUID(), UUID.randomUUID(), 1, graph, "missing", json.createObjectNode(), Map.of())));
    }

    private static Request request(WorkflowGraph graph, JsonNode payload, Map<String, ObjectNode> configs) {
        return new Request(UUID.randomUUID(), UUID.randomUUID(), 1, graph, "start", payload, configs);
    }

    private ObjectNode object(String value) throws JsonProcessingException {
        return (ObjectNode) json.readTree(value);
    }

    private static Edge edge(String source, String target) {
        return new Edge(source, "out", target, "in");
    }
}
