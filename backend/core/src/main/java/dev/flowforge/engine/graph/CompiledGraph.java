package dev.flowforge.engine.graph;

import dev.flowforge.engine.graph.WorkflowGraph.Edge;
import dev.flowforge.engine.graph.WorkflowGraph.Node;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class CompiledGraph {
    private final List<Node> order;
    private final List<Node> triggers;
    private final Map<String, List<Edge>> incoming;
    private final Map<String, List<Edge>> outgoing;

    CompiledGraph(List<Node> order, List<Node> triggers, Map<String, List<Edge>> incoming,
                  Map<String, List<Edge>> outgoing) {
        this.order = List.copyOf(order);
        this.triggers = List.copyOf(triggers);
        this.incoming = freeze(incoming);
        this.outgoing = freeze(outgoing);
    }

    public List<Node> topologicalOrder() {
        return order;
    }

    public List<Node> triggers() {
        return triggers;
    }

    public List<Edge> incoming(String nodeId) {
        return incoming.getOrDefault(nodeId, List.of());
    }

    public List<Edge> outgoing(String nodeId) {
        return outgoing.getOrDefault(nodeId, List.of());
    }

    private static Map<String, List<Edge>> freeze(Map<String, List<Edge>> adjacency) {
        Map<String, List<Edge>> immutable = new HashMap<>();
        adjacency.forEach((id, edges) -> immutable.put(id, List.copyOf(edges)));
        return Map.copyOf(immutable);
    }
}
