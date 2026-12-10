package dev.flowforge.engine.execution;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import dev.flowforge.engine.execution.ExecutorRegistry.Registration;
import dev.flowforge.engine.execution.NodeExecutor.Input;
import dev.flowforge.engine.execution.NodeExecutor.Result;
import dev.flowforge.engine.graph.NodeType;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class LocalExecutors {
    private LocalExecutors() {}

    public static ExecutorRegistry registry() {
        return new ExecutorRegistry(List.of(
            new Registration(new NodeType("manual", true, Set.of(), Set.of("out")),
                input -> Result.output("out", input.trigger())),
            new Registration(new NodeType("schedule", true, Set.of(), Set.of("out")),
                input -> Result.output("out", input.trigger())),
            new Registration(new NodeType("webhook", true, Set.of(), Set.of("out")),
                input -> Result.output("out", input.trigger())),
            action("generate-json", Set.of("in"), Set.of("out"),
                input -> Result.output("out", required(input, "value"))),
            action("if", Set.of("in"), Set.of("true", "false"),
                input -> Result.output(Boolean.toString(required(input, "left").equals(required(input, "right"))),
                    input.first("in"))),
            action("set-variable", Set.of("in"), Set.of("out"), LocalExecutors::setVariable),
            action("merge", Set.of("left", "right"), Set.of("out"), LocalExecutors::merge)
        ));
    }

    private static Registration action(String id, Set<String> inputs, Set<String> outputs, NodeExecutor executor) {
        return new Registration(new NodeType(id, false, inputs, outputs), executor);
    }

    private static Result setVariable(Input input) {
        JsonNode name = required(input, "name");
        if (!name.isTextual() || !name.textValue().matches("[A-Za-z0-9_-]+")) {
            throw new IllegalArgumentException("Variable name is invalid");
        }
        JsonNode value = required(input, "value");
        return new Result(Map.of("out", input.first("in")), Map.of(name.textValue(), value));
    }

    private static Result merge(Input input) {
        ArrayNode merged = JsonNodeFactory.instance.arrayNode();
        for (String port : List.of("left", "right")) {
            input.ports().getOrDefault(port, List.of()).forEach(value -> merged.add(value));
        }
        return Result.output("out", merged);
    }

    private static JsonNode required(Input input, String name) {
        JsonNode value = input.config().get(name);
        if (value == null) {
            throw new IllegalArgumentException("Missing configuration field: " + name);
        }
        return value;
    }
}
