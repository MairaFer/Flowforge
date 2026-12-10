package dev.flowforge.workflows.domain;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.flowforge.engine.graph.WorkflowGraph;
import dev.flowforge.engine.graph.WorkflowGraph.Edge;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public record WorkflowDefinition(@NotNull @Size(max = 500) List<@NotNull @Valid Node> nodes,
                                 @NotNull @Size(max = 2000) List<@NotNull @Valid Connection> edges,
                                 @Size(max = 250) List<@NotNull @Valid Group> groups) {
    public WorkflowDefinition {
        groups = groups == null ? List.of() : List.copyOf(groups);
    }

    @JsonIgnore
    @AssertTrue(message = "Groups must have unique IDs and reference distinct existing nodes")
    public boolean isGroupingValid() {
        if (nodes == null || groups.isEmpty()) {
            return true;
        }
        Set<String> nodeIds = new HashSet<>();
        for (Node node : nodes) {
            if (node != null) {
                nodeIds.add(node.id());
            }
        }
        Set<String> groupIds = new HashSet<>();
        Set<String> assigned = new HashSet<>();
        for (Group group : groups) {
            if (!groupIds.add(group.id()) || group.members() == null) {
                return false;
            }
            for (String member : group.members()) {
                if (!nodeIds.contains(member) || !assigned.add(member)) {
                    return false;
                }
            }
        }
        return true;
    }
    public WorkflowGraph graph() {
        return new WorkflowGraph(nodes.stream().map(node -> new WorkflowGraph.Node(node.id(), node.type())).toList(),
            edges.stream().map(edge -> new Edge(edge.source(), edge.sourcePort(), edge.target(), edge.targetPort())).toList());
    }

    public Map<String, ObjectNode> configurations() {
        Map<String, ObjectNode> result = new LinkedHashMap<>();
        for (Node node : nodes) {
            if (node.config() != null) {
                result.put(node.id(), node.config());
            }
        }
        return result;
    }

    public record Node(@NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{1,100}") String id,
                       @NotBlank @Size(max = 100) String type, ObjectNode config, Position position,
                       @Valid Policy policy) {}

    public record Policy(@Min(50) @Max(10000) Integer timeoutMs,
                         @Min(1) @Max(5) Integer maxAttempts,
                         @Min(100) @Max(60000) Integer initialDelayMs) {
        public static final Policy DEFAULT = new Policy(null, null, null);

        public Policy {
            timeoutMs = timeoutMs == null ? 5000 : timeoutMs;
            maxAttempts = maxAttempts == null ? 1 : maxAttempts;
            initialDelayMs = initialDelayMs == null ? 1000 : initialDelayMs;
        }
    }

    public record Group(@NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{1,100}") String id,
                        @NotBlank @Size(max = 80) String name,
                        @NotNull @Size(min = 2, max = 500) List<@NotBlank String> members) {}

    public record Position(double x, double y) {
        public Position {
            if (!Double.isFinite(x) || !Double.isFinite(y)) {
                throw new IllegalArgumentException("Node coordinates must be finite");
            }
        }
    }

    public record Connection(@NotBlank @Size(max = 100) String source,
                             @NotBlank @Size(max = 100) String sourcePort,
                             @NotBlank @Size(max = 100) String target,
                             @NotBlank @Size(max = 100) String targetPort) {}
}
