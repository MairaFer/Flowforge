package dev.flowforge.engine.execution;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Map;

@FunctionalInterface
public interface NodeExecutor {
    Result execute(Input input);

    record Input(ObjectNode config, Map<String, List<JsonNode>> ports, JsonNode trigger) {
        public JsonNode first(String port) {
            List<JsonNode> values = ports.getOrDefault(port, List.of());
            if (values.size() != 1) {
                throw new IllegalArgumentException("Expected exactly one value on input " + port);
            }
            return values.getFirst();
        }
    }

    record Result(Map<String, JsonNode> ports, Map<String, JsonNode> variables) {
        public Result {
            ports = Map.copyOf(ports);
            variables = Map.copyOf(variables);
        }

        public static Result output(String port, JsonNode data) {
            return new Result(Map.of(port, data), Map.of());
        }
    }
}
