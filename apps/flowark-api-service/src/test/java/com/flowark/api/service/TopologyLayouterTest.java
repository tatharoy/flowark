package com.flowark.api.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TopologyLayouterTest {

    @Test
    void shouldPlaceSystemsInColumnsByDistanceFromEntry() {
        Map<Long, double[]> positions = TopologyLayouter.layout(List.of(1L, 2L, 3L), 1L,
                List.of(new TopologyLayouter.Edge(1L, 2L), new TopologyLayouter.Edge(2L, 3L)));
        assertThat(positions.get(1L)[0]).isZero();
        assertThat(positions.get(2L)[0]).isEqualTo(TopologyLayouter.COLUMN_WIDTH);
        assertThat(positions.get(3L)[0]).isEqualTo(2 * TopologyLayouter.COLUMN_WIDTH);
    }

    @Test
    void shouldStackSiblingsInRowsWithoutOverlap() {
        Map<Long, double[]> positions = TopologyLayouter.layout(List.of(1L, 2L, 3L), 1L,
                List.of(new TopologyLayouter.Edge(1L, 2L), new TopologyLayouter.Edge(1L, 3L)));
        assertThat(positions.get(2L)[0]).isEqualTo(positions.get(3L)[0]);
        assertThat(positions.get(2L)[1]).isNotEqualTo(positions.get(3L)[1]);
    }

    @Test
    void shouldPlaceUnreachableSystemsInTheLastColumn() {
        Map<Long, double[]> positions = TopologyLayouter.layout(List.of(1L, 2L, 9L), 1L,
                List.of(new TopologyLayouter.Edge(1L, 2L)));
        assertThat(positions.get(9L)[0]).isEqualTo(2 * TopologyLayouter.COLUMN_WIDTH);
    }

    @Test
    void shouldTerminateOnCycles() {
        Map<Long, double[]> positions = TopologyLayouter.layout(List.of(1L, 2L), 1L,
                List.of(new TopologyLayouter.Edge(1L, 2L), new TopologyLayouter.Edge(2L, 1L)));
        assertThat(positions).hasSize(2);
    }

    @Test
    void shouldGivePositionsToEverySystemWhenEntryIsMissing() {
        Map<Long, double[]> positions = TopologyLayouter.layout(List.of(1L, 2L), null, List.of());
        assertThat(positions).containsKeys(1L, 2L);
    }
}
