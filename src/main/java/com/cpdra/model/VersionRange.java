package com.cpdra.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * A Maven version range such as "[1.0,2.0)", "[1.5]", "(,1.0],[1.2,)".
 * Also used by the vulnerability database: "affected from 2.0-beta9 (inclusive) to 2.15.0 (exclusive)".
 *
 * OOM concepts: immutability, static factory methods, a nested value class (Restriction).
 */
public final class VersionRange {

    /** One interval. A null bound means "unbounded". */
    public static final class Restriction {
        private final Version lower;
        private final boolean lowerInclusive;
        private final Version upper;
        private final boolean upperInclusive;

        public Restriction(Version lower, boolean lowerInclusive, Version upper, boolean upperInclusive) {
            this.lower = lower;
            this.lowerInclusive = lowerInclusive;
            this.upper = upper;
            this.upperInclusive = upperInclusive;
        }

        public boolean contains(Version v) {
            if (v == null) return false;
            if (lower != null) {
                int c = v.compareTo(lower);
                if (c < 0 || (c == 0 && !lowerInclusive)) return false;
            }
            if (upper != null) {
                int c = v.compareTo(upper);
                if (c > 0 || (c == 0 && !upperInclusive)) return false;
            }
            return true;
        }

        public Version getLower() {
            return lower;
        }

        public Version getUpper() {
            return upper;
        }

        public boolean isUpperInclusive() {
            return upperInclusive;
        }

        @Override
        public String toString() {
            if (lower != null && upper != null && lowerInclusive && upperInclusive && lower.equals(upper)) {
                return "[" + lower + "]";
            }
            return (lowerInclusive ? "[" : "(") + (lower == null ? "" : lower) + ","
                    + (upper == null ? "" : upper) + (upperInclusive ? "]" : ")");
        }
    }

    private final String text;
    private final List<Restriction> restrictions;

    private VersionRange(String text, List<Restriction> restrictions) {
        this.text = text;
        this.restrictions = Collections.unmodifiableList(restrictions);
    }

    /** True if the text looks like a range: starts with '[' or '('. */
    public static boolean isRange(String text) {
        if (text == null) return false;
        String t = text.trim();
        return t.startsWith("[") || t.startsWith("(");
    }

    /** Parses "[1.0,2.0)" style text. Throws IllegalArgumentException if it is malformed. */
    public static VersionRange parse(String text) {
        if (!isRange(text)) throw new IllegalArgumentException("not a version range: " + text);
        String t = text.replace(" ", "");
        List<Restriction> list = new ArrayList<>();
        int i = 0;
        while (i < t.length()) {
            char open = t.charAt(i);
            if (open == ',') {
                i++;
                continue;
            }
            if (open != '[' && open != '(') throw new IllegalArgumentException("bad range: " + text);
            int close = i + 1;
            while (close < t.length() && t.charAt(close) != ']' && t.charAt(close) != ')') close++;
            if (close >= t.length()) throw new IllegalArgumentException("unclosed range: " + text);
            String inner = t.substring(i + 1, close);
            boolean lowerInc = open == '[';
            boolean upperInc = t.charAt(close) == ']';
            int comma = inner.indexOf(',');
            if (comma < 0) {
                if (!lowerInc || !upperInc || inner.isEmpty()) throw new IllegalArgumentException("bad range: " + text);
                Version exact = new Version(inner);
                list.add(new Restriction(exact, true, exact, true));
            } else {
                String lo = inner.substring(0, comma);
                String hi = inner.substring(comma + 1);
                list.add(new Restriction(lo.isEmpty() ? null : new Version(lo), lowerInc,
                        hi.isEmpty() ? null : new Version(hi), upperInc));
            }
            i = close + 1;
        }
        if (list.isEmpty()) throw new IllegalArgumentException("empty range: " + text);
        return new VersionRange(text.trim(), list);
    }

    /** Range "[introduced, fixed)" as used by OSV. Either side may be null (unbounded). */
    public static VersionRange of(Version introduced, Version fixed) {
        List<Restriction> list = new ArrayList<>();
        list.add(new Restriction(introduced, true, fixed, false));
        return new VersionRange(new Restriction(introduced, true, fixed, false).toString(), list);
    }

    /** Range "[introduced, lastAffected]" (OSV "last_affected" event). */
    public static VersionRange upToInclusive(Version introduced, Version lastAffected) {
        Restriction r = new Restriction(introduced, true, lastAffected, true);
        List<Restriction> list = new ArrayList<>();
        list.add(r);
        return new VersionRange(r.toString(), list);
    }

    public boolean contains(Version v) {
        for (Restriction r : restrictions) {
            if (r.contains(v)) return true;
        }
        return false;
    }

    public List<Restriction> getRestrictions() {
        return restrictions;
    }

    /** The highest version this range clearly allows (for "[1.0,2.0]" that is 2.0), or null. */
    public Version highestInclusiveBound() {
        Version best = null;
        for (Restriction r : restrictions) {
            Version candidate = r.upper != null && r.upperInclusive ? r.upper : null;
            if (r.upper == null && r.lower != null) candidate = r.lower; // [1.2,) -> at least 1.2
            if (candidate != null && (best == null || candidate.isNewerThan(best))) best = candidate;
        }
        return best;
    }

    @Override
    public String toString() {
        return text;
    }
}
