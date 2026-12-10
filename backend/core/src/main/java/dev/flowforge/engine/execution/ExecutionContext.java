package dev.flowforge.engine.execution;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Map;

final class ExecutionContext {
    private final ObjectNode scope = JsonNodeFactory.instance.objectNode();
    private final ObjectNode variables = scope.putObject("variables");
    private final ObjectNode nodes = scope.putObject("nodes");

    ExecutionContext(JsonNode trigger) {
        scope.set("trigger", trigger.deepCopy());
    }

    ObjectNode scope() {
        return scope;
    }

    JsonNode trigger() {
        return scope.path("trigger").deepCopy();
    }

    void record(String id, Map<String, JsonNode> ports, Map<String, JsonNode> changes) {
        ObjectNode entry = nodes.putObject(id);
        ObjectNode outputs = entry.putObject("ports");
        ports.forEach(outputs::set);
        entry.set("output", ports.size() == 1 ? ports.values().iterator().next() : outputs);
        changes.forEach((name, value) -> variables.set(name, value.deepCopy()));
    }

    ObjectNode variables() {
        return variables.deepCopy();
    }
}
