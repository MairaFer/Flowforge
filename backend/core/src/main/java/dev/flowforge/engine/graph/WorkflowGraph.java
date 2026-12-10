package dev.flowforge.engine.graph;

import java.util.List;

public record WorkflowGraph(List<Node> nodes, List<Edge> edges) {
    public WorkflowGraph {
        nodes = List.copyOf(nodes);
        edges = List.copyOf(edges);
    }

    public record Node(String id, String type) {}

    public record Edge(String source, String sourcePort, String target, String targetPort) {}
}
