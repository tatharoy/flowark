package com.flowark.api.service;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Layered left-to-right layout: column = distance from the entry system, rows stack within a column. */
final class TopologyLayouter {

    static final double COLUMN_WIDTH = 300;
    static final double ROW_HEIGHT = 150;

    private TopologyLayouter() {
    }

    record Edge(Long from, Long to) {
    }

    static Map<Long, double[]> layout(List<Long> systemIds, Long entryId, List<Edge> edges) {
        Map<Long, Integer> depth = new HashMap<>();
        Deque<Long> queue = new ArrayDeque<>();
        if (entryId != null && systemIds.contains(entryId)) {
            depth.put(entryId, 0);
            queue.add(entryId);
        }
        while (!queue.isEmpty()) {
            Long current = queue.poll();
            for (Edge edge : edges) {
                if (edge.from().equals(current) && !depth.containsKey(edge.to())) {
                    depth.put(edge.to(), depth.get(current) + 1);
                    queue.add(edge.to());
                }
            }
        }
        int unreachableColumn = depth.values().stream().mapToInt(Integer::intValue).max().orElse(-1) + 1;
        Map<Integer, Integer> rowsUsed = new HashMap<>();
        Map<Long, double[]> positions = new LinkedHashMap<>();
        for (Long id : new ArrayList<>(systemIds)) {
            int column = depth.getOrDefault(id, unreachableColumn);
            int row = rowsUsed.merge(column, 1, Integer::sum) - 1;
            positions.put(id, new double[] {column * COLUMN_WIDTH, row * ROW_HEIGHT});
        }
        return positions;
    }
}
