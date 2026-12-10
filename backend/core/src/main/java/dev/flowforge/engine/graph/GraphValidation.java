package dev.flowforge.engine.graph;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public record GraphValidation(List<Issue> issues, Optional<CompiledGraph> graph) {
    public GraphValidation {
        issues = List.copyOf(issues);
        Objects.requireNonNull(graph, "graph");
        if (issues.isEmpty() != graph.isPresent()) {
            throw new IllegalArgumentException("A compiled graph is available only for successful validation");
        }
    }

    public enum Code {
        EMPTY_GRAPH, MISSING_NODE_ID, DUPLICATE_NODE_ID, UNKNOWN_NODE_TYPE, MISSING_TRIGGER,
        DUPLICATE_EDGE, UNKNOWN_ENDPOINT, TRIGGER_INPUT, INVALID_SOURCE_PORT, INVALID_TARGET_PORT,
        CYCLE, DISCONNECTED_NODE, UNREACHABLE_NODE
    }

    public record Issue(Code code, String nodeId, Integer edgeIndex) {}
}
