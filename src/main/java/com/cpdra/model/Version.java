package com.cpdra.model;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A version number like "2.14.1", "1.0.0-SNAPSHOT", "5.3.18.RELEASE" or "31.1-jre".
 *
 * Ordering follows Maven's rules (ComparableVersion), simplified:
 * <pre>
 *   alpha &lt; beta &lt; milestone &lt; rc (= cr) &lt; snapshot &lt; release (= "", ga, final, release) &lt; sp &lt; other words
 * </pre>
 * - numbers are compared as numbers of ANY size (BigInteger), so "20240101123456" no longer crashes
 *   (bug #1 in the original, which used Integer.parseInt);
 * - "a1"/"b2"/"m3" are short for alpha/beta/milestone;
 * - Guava-style flavour suffixes "-jre" and "-android" are treated as the plain release
 *   (31.1-jre == 31.1-android == 31.1), the flavour is still kept in {@link #getText()};
 * - trailing zeros and release words don't matter: 1 == 1.0 == 1.0.0 == 1.0.0.RELEASE.
 *
 * Version ranges like "[1.0,2.0)" are NOT a Version: see {@link VersionRange}.
 *
 * OOM concepts: immutability (final class, final fields), encapsulation (items are private),
 * interface implementation (Comparable), equals/hashCode consistent with compareTo.
 */
public final class Version implements Comparable<Version> {

    /** Rank of each known qualifier. Anything not in this map ranks as UNKNOWN (after sp). */
    private static final Map<String, Integer> QUALIFIER_RANK = Map.ofEntries(
            Map.entry("alpha", 0), Map.entry("a", 0),
            Map.entry("beta", 1), Map.entry("b", 1),
            Map.entry("milestone", 2), Map.entry("m", 2),
            Map.entry("rc", 3), Map.entry("cr", 3), Map.entry("preview", 3),
            Map.entry("snapshot", 4),
            Map.entry("", 5), Map.entry("ga", 5), Map.entry("final", 5), Map.entry("release", 5),
            Map.entry("jre", 5), Map.entry("android", 5),
            Map.entry("sp", 6));
    private static final int RELEASE_RANK = 5;
    private static final int UNKNOWN_RANK = 7;

    private final String text;
    /** Parsed pieces, e.g. "1.0-rc2" -> [1, 0, "rc", 2]. Trailing "nothing" pieces removed. */
    private final List<Object> items;

    public Version(String text) {
        if (text == null || text.trim().isEmpty()) {
            throw new IllegalArgumentException("Version text is empty");
        }
        this.text = text.trim();
        this.items = Collections.unmodifiableList(normalise(tokenize(this.text.toLowerCase(Locale.ROOT))));
    }

    /** Returns a Version, or null for blank text, a range or a ${property} that was not resolved. */
    public static Version parseOrNull(String text) {
        if (text == null || text.isBlank()) return null;
        String t = text.trim();
        if (t.startsWith("[") || t.startsWith("(") || t.contains("${")) return null;
        return new Version(t);
    }

    public String getText() {
        return text;
    }

    /** "1.0-SNAPSHOT" and timestamped snapshots like "1.0-20240101.123456-3". */
    public boolean isSnapshot() {
        String upper = text.toUpperCase(Locale.ROOT);
        return upper.endsWith("SNAPSHOT") || upper.matches(".*-\\d{8}\\.\\d{6}-\\d+$");
    }

    /** True for alpha / beta / milestone / rc / snapshot versions. */
    public boolean isPreRelease() {
        for (Object item : items) {
            if (item instanceof String && rank((String) item) < RELEASE_RANK) return true;
        }
        return false;
    }

    public boolean isOlderThan(Version other) {
        return compareTo(other) < 0;
    }

    public boolean isNewerThan(Version other) {
        return compareTo(other) > 0;
    }

    /** The first number, e.g. 2 for "2.17.1" (used to match vulnerability "branches"). */
    public BigInteger major() {
        return number(0);
    }

    /** The number at position i (0 if missing or not a number). */
    public BigInteger number(int i) {
        if (i < items.size() && items.get(i) instanceof BigInteger) return (BigInteger) items.get(i);
        return BigInteger.ZERO;
    }

    @Override
    public int compareTo(Version other) {
        int length = Math.max(items.size(), other.items.size());
        for (int i = 0; i < length; i++) {
            Object a = i < items.size() ? items.get(i) : null;
            Object b = i < other.items.size() ? other.items.get(i) : null;
            int c = compareItems(a, b);
            if (c != 0) return c;
        }
        return 0;
    }

    /** null means "nothing here" (equal to 0 for numbers and to a release for words). */
    private static int compareItems(Object a, Object b) {
        if (a == null && b == null) return 0;
        if (a == null) return -compareItems(b, null);
        if (a instanceof BigInteger) {
            if (b == null) return ((BigInteger) a).signum();
            if (b instanceof BigInteger) return ((BigInteger) a).compareTo((BigInteger) b);
            return 1; // a number is newer than any word: 1.0.1 > 1.0-rc1
        }
        String qa = (String) a;
        if (b == null) return Integer.compare(rank(qa), RELEASE_RANK);
        if (b instanceof BigInteger) return -1;
        String qb = (String) b;
        int ra = rank(qa);
        int rb = rank(qb);
        if (ra != rb) return Integer.compare(ra, rb);
        return ra == UNKNOWN_RANK ? qa.compareTo(qb) : 0;
    }

    private static int rank(String qualifier) {
        return QUALIFIER_RANK.getOrDefault(qualifier, UNKNOWN_RANK);
    }

    /** "2.0.0-RC1" -> [2, 0, 0, "rc", 1]. Splits on '.', '-', '_' and on digit/letter changes. */
    private static List<Object> tokenize(String s) {
        List<Object> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        Boolean digits = null;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '.' || c == '-' || c == '_' || c == '+') {
                flush(out, cur, digits);
                digits = null;
                continue;
            }
            boolean isDigit = c >= '0' && c <= '9';
            if (digits != null && digits != isDigit) {
                flush(out, cur, digits);
            }
            digits = isDigit;
            cur.append(c);
        }
        flush(out, cur, digits);
        return out;
    }

    private static void flush(List<Object> out, StringBuilder cur, Boolean digits) {
        if (cur.length() == 0) return;
        String piece = cur.toString();
        out.add(Boolean.TRUE.equals(digits) ? new BigInteger(piece) : piece);
        cur.setLength(0);
    }

    /** Remove "nothing" items (0, release words) from the end so 1.0.0.RELEASE == 1. */
    private static List<Object> normalise(List<Object> items) {
        // Zeros right before a word don't count either: 1.0.0-rc1 == 1-rc1 (as in Maven).
        List<Object> out = new ArrayList<>();
        for (Object item : items) {
            if (item instanceof String) {
                while (!out.isEmpty() && out.get(out.size() - 1) instanceof BigInteger
                        && ((BigInteger) out.get(out.size() - 1)).signum() == 0 && out.size() > 1) {
                    out.remove(out.size() - 1);
                }
            }
            out.add(item);
        }
        // "release words" in the middle (e.g. 1.0-final-1) are kept; only trailing ones vanish.
        while (!out.isEmpty()) {
            Object last = out.get(out.size() - 1);
            boolean nothing = (last instanceof BigInteger && ((BigInteger) last).signum() == 0)
                    || (last instanceof String && rank((String) last) == RELEASE_RANK);
            if (!nothing) break;
            out.remove(out.size() - 1);
        }
        return out;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Version && compareTo((Version) o) == 0;
    }

    @Override
    public int hashCode() {
        // Must match equals: build a canonical form where equal-ranked words look the same.
        StringBuilder sb = new StringBuilder();
        for (Object item : items) {
            if (item instanceof String) {
                int r = rank((String) item);
                sb.append(r == UNKNOWN_RANK ? (String) item : "#" + r);
            } else {
                sb.append(item);
            }
            sb.append('.');
        }
        return sb.toString().hashCode();
    }

    @Override
    public String toString() {
        return text;
    }
}
