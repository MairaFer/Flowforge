package dev.flowforge.engine.graph;

import dev.flowforge.engine.graph.GraphValidation.Code;
import dev.flowforge.engine.graph.GraphValidation.Issue;
import dev.flowforge.engine.graph.WorkflowGraph.Edge;
import dev.flowforge.engine.graph.WorkflowGraph.Node;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

public final class GraphValidator {
    private final Map<String, NodeType> types;

    public GraphValidator(Collection<NodeType> registeredTypes) {
        Map<String, NodeType> index = new HashMap<>();
        for (NodeType type : registeredTypes) {
            if (index.putIfAbsent(type.id(), type) != null) {
                throw new IllegalArgumentException("Duplicate node type: " + type.id());
            }
        }
        this.types = Map.copyOf(index);
    }

    public GraphValidation validate(WorkflowGraph graph) {
        List<Issue> issues = new ArrayList<>();
        Map<String, Node> nodes = indexNodes(graph.nodes(), issues);
        if (!issues.isEmpty()) {
            return invalid(issues);
        }

        List<Node> triggers = nodes.values().stream().filter(node -> types.get(node.type()).trigger()).toList();

        Map<String, List<Edge>> incoming = new HashMap<>();
        Map<String, List<Edge>> outgoing = new HashMap<>();
        nodes.keySet().forEach(id -> {
            incoming.put(id, new ArrayList<>());
            outgoing.put(id, new ArrayList<>());
        });
        indexEdges(graph.edges(), nodes, incoming, outgoing, issues);
        if (!issues.isEmpty()) {
            return invalid(issues);
        }

        if (triggers.isEmpty()) {
            issues.add(new Issue(Code.MISSING_TRIGGER, null, null));
        }

        List<Node> order = topologicalOrder(nodes, incoming, outgoing);
        if (order.size() != nodes.size()) {
            issues.add(new Issue(Code.CYCLE, null, null));
        }
        Set<String> reachable = reachableFrom(triggers, outgoing);
        for (String id : nodes.keySet()) {
            if (!reachable.contains(id)) {
                Code code = incoming.get(id).isEmpty() && outgoing.get(id).isEmpty()
                    ? Code.DISCONNECTED_NODE : Code.UNREACHABLE_NODE;
                issues.add(new Issue(code, id, null));
            }
        }
        return issues.isEmpty()
            ? new GraphValidation(issues, Optional.of(new CompiledGraph(order, triggers, incoming, outgoing)))
            : invalid(issues);
    }

    private Map<String, Node> indexNodes(List<Node> nodes, List<Issue> issues) {
        if (nodes.isEmpty()) {
            issues.add(new Issue(Code.EMPTY_GRAPH, null, null));
        }
        Map<String, Node> index = new LinkedHashMap<>();
        for (Node node : nodes) {
            if (node.id() == null || node.id().isBlank()) {
                issues.add(new Issue(Code.MISSING_NODE_ID, node.id(), null));
                continue;
            }
            if (index.putIfAbsent(node.id(), node) != null) {
                issues.add(new Issue(Code.DUPLICATE_NODE_ID, node.id(), null));
            }
            if (node.type() == null || !types.containsKey(node.type())) {
                issues.add(new Issue(Code.UNKNOWN_NODE_TYPE, node.id(), null));
            }
        }
        return index;
    }

    private void indexEdges(List<Edge> edges, Map<String, Node> nodes, Map<String, List<Edge>> incoming,
                            Map<String, List<Edge>> outgoing, List<Issue> issues) {
        Set<Edge> seen = new HashSet<>();
        for (int index = 0; index < edges.size(); index++) {
            Edge edge = edges.get(index);
            int before = issues.size();
            if (!seen.add(edge)) {
                issues.add(new Issue(Code.DUPLICATE_EDGE, null, index));
                continue;
            }
            Node source = nodes.get(edge.source());
            Node target = nodes.get(edge.target());
            if (source == null) {
                issues.add(new Issue(Code.UNKNOWN_ENDPOINT, edge.source(), index));
            } else if (edge.sourcePort() == null || !types.get(source.type()).outputs().contains(edge.sourcePort())) {
                issues.add(new Issue(Code.INVALID_SOURCE_PORT, source.id(), index));
            }
            if (target == null) {
                issues.add(new Issue(Code.UNKNOWN_ENDPOINT, edge.target(), index));
            } else {
                NodeType type = types.get(target.type());
                if (type.trigger()) {
                    issues.add(new Issue(Code.TRIGGER_INPUT, target.id(), index));
                } else if (edge.targetPort() == null || !type.inputs().contains(edge.targetPort())) {
                    issues.add(new Issue(Code.INVALID_TARGET_PORT, target.id(), index));
                }
            }
            if (issues.size() == before) {
                incoming.get(target.id()).add(edge);
                outgoing.get(source.id()).add(edge);
            }
        }
    }

    private static List<Node> topologicalOrder(Map<String, Node> nodes, Map<String, List<Edge>> incoming,
                                               Map<String, List<Edge>> outgoing) {
        Map<String, Integer> degrees = new HashMap<>();
        ArrayDeque<String> ready = new ArrayDeque<>();
        for (String id : nodes.keySet()) {
            int degree = incoming.get(id).size();
            degrees.put(id, degree);
            if (degree == 0) {
                ready.addLast(id);
            }
        }
        List<Node> order = new ArrayList<>(nodes.size());
        while (!ready.isEmpty()) {
            String id = ready.removeFirst();
            order.add(nodes.get(id));
            for (Edge edge : outgoing.get(id)) {
                if (degrees.merge(edge.target(), -1, Integer::sum) == 0) {
                    ready.addLast(edge.target());
                }
            }
        }
        return order;
    }

    private static Set<String> reachableFrom(List<Node> triggers, Map<String, List<Edge>> outgoing) {
        Set<String> visited = new HashSet<>();
        ArrayDeque<String> pending = new ArrayDeque<>();
        for (Node trigger : triggers) {
            visited.add(trigger.id());
            pending.addLast(trigger.id());
        }
        while (!pending.isEmpty()) {
            for (Edge edge : outgoing.get(pending.removeFirst())) {
                if (visited.add(edge.target())) {
                    pending.addLast(edge.target());
                }
            }
        }
        return visited;
    }

    private static GraphValidation invalid(List<Issue> issues) {
        return new GraphValidation(issues, Optional.empty());
    }
}
