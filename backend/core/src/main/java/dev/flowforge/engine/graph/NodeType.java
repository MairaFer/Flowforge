package dev.flowforge.engine.graph;

import java.util.Set;

public record NodeType(String id, boolean trigger, Set<String> inputs, Set<String> outputs) {
    public NodeType {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("Node type identifier is required");
        }
        inputs = Set.copyOf(inputs);
        outputs = Set.copyOf(outputs);
        if ((trigger && !inputs.isEmpty()) || inputs.stream().anyMatch(String::isBlank)
            || outputs.stream().anyMatch(String::isBlank)) {
            throw new IllegalArgumentException("Invalid node type ports: " + id);
        }
    }
}
