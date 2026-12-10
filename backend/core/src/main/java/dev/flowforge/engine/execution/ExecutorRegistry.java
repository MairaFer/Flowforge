package dev.flowforge.engine.execution;

import dev.flowforge.engine.graph.GraphValidator;
import dev.flowforge.engine.graph.GraphValidation;
import dev.flowforge.engine.graph.NodeType;
import dev.flowforge.engine.graph.WorkflowGraph;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

public final class ExecutorRegistry {
    private final Map<String, Registration> registrations;
    private final GraphValidator validator;

    public ExecutorRegistry(Collection<Registration> definitions) {
        Map<String, Registration> index = new HashMap<>();
        for (Registration definition : definitions) {
            if (index.putIfAbsent(definition.type().id(), definition) != null) {
                throw new IllegalArgumentException("Duplicate executor registration: " + definition.type().id());
            }
        }
        registrations = Map.copyOf(index);
        validator = new GraphValidator(registrations.values().stream().map(Registration::type).toList());
    }

    public GraphValidation validate(WorkflowGraph graph) {
        return validator.validate(graph);
    }

    Registration get(String type) {
        return registrations.get(type);
    }

    public record Registration(NodeType type, NodeExecutor executor) {
        public Registration {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(executor, "executor");
        }
    }
}
