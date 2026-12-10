package dev.flowforge.engine.execution;

import com.fasterxml.jackson.databind.JsonNode;

final class ExecutionBudget {
    private long remaining = 1_000_000;

    void charge(JsonNode node) {
        charge(node, 0);
    }

    private void charge(JsonNode node, int depth) {
        if (depth > 64) {
            throw new Exhausted();
        }
        consume(1);
        if (node.isObject()) {
            var fields = node.fields();
            while (fields.hasNext()) {
                var field = fields.next();
                consume(field.getKey().length());
                charge(field.getValue(), depth + 1);
            }
        } else if (node.isArray()) {
            for (JsonNode child : node) {
                charge(child, depth + 1);
            }
        } else if (node.isTextual() || node.isNumber()) {
            consume(node.asText().length());
        }
    }

    void consume(int units) {
        remaining -= units;
        if (remaining < 0) {
            throw new Exhausted();
        }
    }

    static final class Exhausted extends RuntimeException {}
}
