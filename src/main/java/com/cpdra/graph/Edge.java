package com.cpdra.graph;

/**
 * A directed edge "from uses to" between two component keys.
 * A Java record: an immutable value class with equals/hashCode/toString generated.
 */
public record Edge(String from, String to) {

    @Override
    public String toString() {
        return from + "->" + to;
    }
}
