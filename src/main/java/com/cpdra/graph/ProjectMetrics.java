package com.cpdra.graph;

/**
 * Classic architecture metrics for one project (Robert C. Martin, "Agile Software Development", 2002).
 *
 * @param fanIn       Ca, afferent coupling: how many internal projects use this one directly
 * @param fanOut      Ce, efferent coupling: how many internal projects this one uses directly
 * @param externalDeps how many third-party libraries it declares directly
 * @param instability I = Ce / (Ca + Ce), from 0 (stable, many users) to 1 (unstable, only uses others)
 * @param depth       longest chain of internal dependencies below this project (0 = uses no internal project)
 * @param blastRadius how many projects break, directly or indirectly, if this one breaks
 */
public record ProjectMetrics(int fanIn, int fanOut, int externalDeps, double instability, int depth, int blastRadius) {
}
