package dev.flowforge.engine.execution;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.flowforge.engine.execution.ExecutorRegistry.Registration;
import dev.flowforge.engine.execution.NodeExecutor.Input;
import dev.flowforge.engine.graph.CompiledGraph;
import dev.flowforge.engine.graph.GraphValidation.Issue;
import dev.flowforge.engine.graph.WorkflowGraph;
import dev.flowforge.engine.graph.WorkflowGraph.Edge;
import dev.flowforge.engine.graph.WorkflowGraph.Node;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeoutException;

public final class WorkflowEngine {
    private final ExecutorRegistry registry;
    private final ExpressionResolver expressions = new ExpressionResolver();

    public WorkflowEngine(ExecutorRegistry registry) {
        this.registry = registry;
    }

    public Report execute(Request request) {
        return execute(request, Observer.NONE);
    }

    public Report execute(Request request, Observer observer) {
        CompiledGraph graph = plan(request).graph();

        Instant startedAt = Instant.now();
        ExecutionContext context = new ExecutionContext(request.payload());
        ExecutionBudget budget = new ExecutionBudget();
        Map<String, NodeRun> runs = new LinkedHashMap<>();
        boolean failed = false;
        boolean cancelled = false;
        for (Node node : graph.topologicalOrder()) {
            if (failed) {
                record(runs, node.id(), emptyRun(Status.SKIPPED), observer);
                continue;
            }
            if (cancelled || observer.isCancellationRequested()) {
                cancelled = true;
                record(runs, node.id(), emptyRun(Status.CANCELLED), observer);
                continue;
            }
            Registration registration = registry.get(node.type());
            Map<String, List<JsonNode>> inputs;
            try {
                inputs = activeInputs(graph.incoming(node.id()), runs, budget);
            } catch (ExecutionBudget.Exhausted exception) {
                record(runs, node.id(), new NodeRun(Status.FAILED, Duration.ZERO, Map.of(), Map.of(),
                    ErrorCode.DATA_LIMIT_EXCEEDED), observer);
                failed = true;
                continue;
            }
            boolean active = registration.type().trigger()
                ? node.id().equals(request.triggerId()) : !inputs.isEmpty();
            if (!active) {
                record(runs, node.id(), emptyRun(Status.SKIPPED), observer);
                continue;
            }
            observer.onNodeStatus(node.id(), Status.RUNNING);
            NodeRun run = runNode(node, registration, request.configurations().get(node.id()), inputs, context,
                budget, NodeExecutor::execute).run();
            record(runs, node.id(), run, observer);
            failed = run.status() == Status.FAILED;
        }
        Status outcome = failed ? Status.FAILED : cancelled ? Status.CANCELLED : Status.SUCCESS;
        return new Report(request.executionId(), request.workflowId(), request.version(), startedAt,
            outcome, Collections.unmodifiableMap(runs), context.variables());
    }

    public Plan plan(Request request) {
        var validation = registry.validate(request.graph());
        CompiledGraph graph = validation.graph().orElseThrow(() -> new InvalidGraphException(validation.issues()));
        if (graph.triggers().stream().noneMatch(node -> node.id().equals(request.triggerId()))) {
            throw new IllegalArgumentException("Execution must select a registered trigger in the graph");
        }
        return new Plan(request, graph);
    }

    public final class Plan {
        private final Request request;
        private final CompiledGraph graph;

        private Plan(Request request, CompiledGraph graph) {
            this.request = request;
            this.graph = graph;
        }

        public CompiledGraph graph() {
            return graph;
        }

        public StepResult executeNode(Node node, Map<String, StepResult> completed, Observer observer) {
            return executeNode(node, completed, observer, NodeExecutor::execute);
        }

        public StepResult executeNode(Node node, Map<String, StepResult> completed, Observer observer,
                                      Invocation invocation) {
            if (observer.isCancellationRequested()) {
                return StepResult.empty(Status.CANCELLED);
            }
            Set<String> ancestors = ancestors(node.id());
            Map<String, NodeRun> runs = new LinkedHashMap<>();
            ExecutionContext context = new ExecutionContext(request.payload());
            for (Node previous : graph.topologicalOrder()) {
                if (ancestors.contains(previous.id())) {
                    StepResult result = Objects.requireNonNull(completed.get(previous.id()), "Unsatisfied dependency");
                    runs.put(previous.id(), result.run());
                    if (result.run().status() == Status.SUCCESS) {
                        context.record(previous.id(), result.run().outputs(), result.variables());
                    }
                }
            }
            ExecutionBudget budget = new ExecutionBudget();
            try {
                Map<String, List<JsonNode>> inputs = activeInputs(graph.incoming(node.id()), runs, budget);
                Registration registration = registry.get(node.type());
                boolean active = registration.type().trigger() ? node.id().equals(request.triggerId()) : !inputs.isEmpty();
                if (!active) {
                    return StepResult.empty(Status.SKIPPED);
                }
                observer.onNodeStatus(node.id(), Status.RUNNING);
                return runNode(node, registration, request.configurations().get(node.id()), inputs, context, budget,
                    invocation);
            } catch (ExecutionBudget.Exhausted exception) {
                return StepResult.dataLimit();
            }
        }

        public Report finish(Instant startedAt, Map<String, StepResult> completed) {
            Map<String, NodeRun> runs = new LinkedHashMap<>();
            ObjectNode variables = JsonNodeFactory.instance.objectNode();
            for (Node node : graph.topologicalOrder()) {
                StepResult result = Objects.requireNonNull(completed.get(node.id()), "Missing node result");
                runs.put(node.id(), result.run());
                result.variables().forEach(variables::set);
            }
            Status outcome = runs.values().stream().anyMatch(run -> run.status() == Status.FAILED) ? Status.FAILED
                : runs.values().stream().anyMatch(run -> run.status() == Status.CANCELLED) ? Status.CANCELLED
                : Status.SUCCESS;
            return new Report(request.executionId(), request.workflowId(), request.version(), startedAt, outcome,
                Collections.unmodifiableMap(runs), variables);
        }

        private Set<String> ancestors(String nodeId) {
            Set<String> visited = new HashSet<>();
            ArrayDeque<String> pending = new ArrayDeque<>();
            pending.add(nodeId);
            while (!pending.isEmpty()) {
                for (Edge edge : graph.incoming(pending.removeFirst())) {
                    if (visited.add(edge.source())) {
                        pending.addLast(edge.source());
                    }
                }
            }
            return visited;
        }
    }

    private StepResult runNode(Node node, Registration registration, ObjectNode rawConfig,
                            Map<String, List<JsonNode>> inputs, ExecutionContext context, ExecutionBudget budget,
                            Invocation invocation) {
        long started = System.nanoTime();
        try {
            if (rawConfig != null) {
                budget.charge(rawConfig);
            }
            ObjectNode config = rawConfig == null ? JsonNodeFactory.instance.objectNode()
                : (ObjectNode) expressions.resolve(rawConfig, context.scope(), budget);
            JsonNode trigger = registration.type().trigger() ? context.trigger() : null;
            var result = invocation.execute(registration.executor(), new Input(config, copyInputs(inputs), trigger));
            if (!registration.type().outputs().containsAll(result.ports().keySet())) {
                return stepFailure(started, inputs, ErrorCode.UNDECLARED_OUTPUT_PORT);
            }
            Map<String, JsonNode> outputs = new LinkedHashMap<>();
            result.ports().values().forEach(budget::charge);
            result.variables().values().forEach(budget::charge);
            result.ports().forEach((port, value) -> outputs.put(port, value.deepCopy()));
            context.record(node.id(), outputs, result.variables());
            return new StepResult(new NodeRun(Status.SUCCESS, elapsed(started), inputs, Map.copyOf(outputs), null),
                result.variables());
        } catch (TimeoutException exception) {
            return stepFailure(started, inputs, ErrorCode.NODE_TIMEOUT);
        } catch (CancellationException exception) {
            throw exception;
        } catch (ExecutionBudget.Exhausted exception) {
            return stepFailure(started, inputs, ErrorCode.DATA_LIMIT_EXCEEDED);
        } catch (IllegalArgumentException exception) {
            return stepFailure(started, inputs, ErrorCode.INVALID_NODE_INPUT);
        } catch (RuntimeException exception) {
            return stepFailure(started, inputs, ErrorCode.EXECUTOR_FAILED);
        }
    }

    private static Map<String, List<JsonNode>> activeInputs(List<Edge> edges, Map<String, NodeRun> runs,
                                                           ExecutionBudget budget) {
        Map<String, List<JsonNode>> active = new LinkedHashMap<>();
        for (Edge edge : edges) {
            JsonNode value = runs.get(edge.source()).outputs().get(edge.sourcePort());
            if (value != null) {
                budget.charge(value);
                active.computeIfAbsent(edge.targetPort(), ignored -> new ArrayList<>()).add(value.deepCopy());
            }
        }
        active.replaceAll((port, values) -> List.copyOf(values));
        return Collections.unmodifiableMap(active);
    }

    private static Map<String, List<JsonNode>> copyInputs(Map<String, List<JsonNode>> inputs) {
        Map<String, List<JsonNode>> copy = new LinkedHashMap<>();
        inputs.forEach((port, values) -> copy.put(port, values.stream().<JsonNode>map(JsonNode::deepCopy).toList()));
        return Collections.unmodifiableMap(copy);
    }

    private static NodeRun failed(long started, Map<String, List<JsonNode>> inputs, ErrorCode error) {
        return new NodeRun(Status.FAILED, elapsed(started), inputs, Map.of(), error);
    }

    private static StepResult stepFailure(long started, Map<String, List<JsonNode>> inputs, ErrorCode error) {
        return new StepResult(failed(started, inputs, error), Map.of());
    }

    private static NodeRun emptyRun(Status status) {
        return new NodeRun(status, Duration.ZERO, Map.of(), Map.of(), null);
    }

    private static void record(Map<String, NodeRun> runs, String nodeId, NodeRun run, Observer observer) {
        runs.put(nodeId, run);
        observer.onNodeStatus(nodeId, run.status());
    }

    private static Duration elapsed(long started) {
        return Duration.ofNanos(System.nanoTime() - started);
    }

    public record Request(UUID executionId, UUID workflowId, int version, WorkflowGraph graph,
                          String triggerId, JsonNode payload, Map<String, ObjectNode> configurations) {
        public Request {
            Objects.requireNonNull(executionId, "executionId");
            Objects.requireNonNull(workflowId, "workflowId");
            Objects.requireNonNull(graph, "graph");
            Objects.requireNonNull(triggerId, "triggerId");
            Objects.requireNonNull(payload, "payload");
            if (version < 1) {
                throw new IllegalArgumentException("Version must be positive");
            }
            payload = payload.deepCopy();
            Map<String, ObjectNode> snapshot = new LinkedHashMap<>();
            configurations.forEach((id, configuration) -> snapshot.put(id, configuration.deepCopy()));
            configurations = Map.copyOf(snapshot);
        }
    }

    public record Report(UUID executionId, UUID workflowId, int version, Instant startedAt, Status status,
                         Map<String, NodeRun> nodes, ObjectNode variables) {}

    public record NodeRun(Status status, Duration duration, Map<String, List<JsonNode>> inputs,
                          Map<String, JsonNode> outputs, ErrorCode error) {}

    public record StepResult(NodeRun run, Map<String, JsonNode> variables) {
        public static StepResult empty(Status status) {
            return new StepResult(emptyRun(status), Map.of());
        }

        public static StepResult dataLimit() {
            return new StepResult(new NodeRun(Status.FAILED, Duration.ZERO, Map.of(), Map.of(),
                ErrorCode.DATA_LIMIT_EXCEEDED), Map.of());
        }
    }

    public enum Status {
        RUNNING, SUCCESS, FAILED, SKIPPED, CANCELLED
    }

    public interface Observer {
        Observer NONE = new Observer() {};

        default boolean isCancellationRequested() {
            return false;
        }

        default void onNodeStatus(String nodeId, Status status) {}
    }

    public enum ErrorCode {
        INVALID_NODE_INPUT, UNDECLARED_OUTPUT_PORT, EXECUTOR_FAILED, DATA_LIMIT_EXCEEDED, NODE_TIMEOUT
    }

    @FunctionalInterface
    public interface Invocation {
        NodeExecutor.Result execute(NodeExecutor executor, Input input) throws TimeoutException;
    }

    public static final class InvalidGraphException extends IllegalArgumentException {
        private final List<Issue> issues;

        private InvalidGraphException(List<Issue> issues) {
            super("Workflow graph is invalid");
            this.issues = List.copyOf(issues);
        }

        public List<Issue> issues() {
            return issues;
        }
    }
}
