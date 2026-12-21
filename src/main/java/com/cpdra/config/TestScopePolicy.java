package com.cpdra.config;

/** What to do with test / provided dependencies when looking for vulnerable libraries. */
public enum TestScopePolicy {
    /** Treat them like any other dependency (version-1 behaviour). */
    INCLUDE,
    /** Report them, but they count less in the score (weight x nonProductionWeight, default 0.25). Default. */
    DOWNWEIGHT,
    /** Don't report them at all. */
    EXCLUDE
}
