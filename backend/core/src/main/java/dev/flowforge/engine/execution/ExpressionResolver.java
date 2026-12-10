package dev.flowforge.engine.execution;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ExpressionResolver {
    private static final Pattern EXPRESSION = Pattern.compile("\\{\\{\\s*([A-Za-z0-9_.-]{1,512})\\s*}}");
    private static final int MAX_DEPTH = 64;

    JsonNode resolve(JsonNode value, ObjectNode scope, ExecutionBudget budget) {
        return resolve(value, scope, budget, 0);
    }

    private JsonNode resolve(JsonNode value, ObjectNode scope, ExecutionBudget budget, int depth) {
        if (depth > MAX_DEPTH) {
            throw new IllegalArgumentException("Configuration exceeds the maximum depth");
        }
        if (value instanceof ObjectNode object) {
            ObjectNode resolved = JsonNodeFactory.instance.objectNode();
            object.fields().forEachRemaining(field -> resolved.set(field.getKey(),
                resolve(field.getValue(), scope, budget, depth + 1)));
            return resolved;
        }
        if (value instanceof ArrayNode array) {
            ArrayNode resolved = JsonNodeFactory.instance.arrayNode();
            array.forEach(item -> resolved.add(resolve(item, scope, budget, depth + 1)));
            return resolved;
        }
        return value.isTextual() ? resolveText(value.textValue(), scope, budget) : value;
    }

    private JsonNode resolveText(String text, ObjectNode scope, ExecutionBudget budget) {
        Matcher matcher = EXPRESSION.matcher(text);
        if (matcher.matches()) {
            JsonNode value = lookup(scope, matcher.group(1));
            budget.charge(value);
            return value.deepCopy();
        }

        matcher.reset();
        StringBuilder result = new StringBuilder();
        int end = 0;
        while (matcher.find()) {
            appendLiteral(result, text.substring(end, matcher.start()));
            JsonNode value = lookup(scope, matcher.group(1));
            if (!value.isValueNode()) {
                throw new IllegalArgumentException("Interpolation requires a scalar value");
            }
            String replacement = value.asText();
            budget.consume(replacement.length());
            result.append(replacement);
            end = matcher.end();
        }
        appendLiteral(result, text.substring(end));
        return TextNode.valueOf(result.toString());
    }

    private static void appendLiteral(StringBuilder output, String literal) {
        if (literal.contains("{{")) {
            throw new IllegalArgumentException("Invalid expression");
        }
        output.append(literal);
    }

    private static JsonNode lookup(ObjectNode scope, String path) {
        JsonNode current = scope;
        for (String segment : path.split("\\.", -1)) {
            if (segment.isEmpty()) {
                throw new IllegalArgumentException("Invalid expression path");
            }
            if (current.isArray()) {
                try {
                    current = current.path(Integer.parseUnsignedInt(segment));
                } catch (NumberFormatException exception) {
                    throw new IllegalArgumentException("Invalid array index");
                }
            } else {
                current = current.path(segment);
            }
            if (current.isMissingNode()) {
                throw new IllegalArgumentException("Expression path is unavailable");
            }
        }
        return current;
    }
}
