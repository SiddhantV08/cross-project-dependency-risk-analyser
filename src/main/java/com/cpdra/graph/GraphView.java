package com.cpdra.graph;

import java.util.List;

/** The minimal directed-graph view the algorithms need (nodes + successors). */
public interface GraphView {

    List<String> nodes();

    List<String> successors(String node);
}
