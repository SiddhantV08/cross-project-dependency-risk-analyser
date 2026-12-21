package com.cpdra.vuln;

import com.cpdra.model.Version;

/**
 * One affected version interval of a vulnerability, as OSV describes it:
 * from {@code introduced} (inclusive) up to {@code fixed} (exclusive) or {@code lastAffected} (inclusive).
 * A null introduced means "since the first version". Each backport branch (e.g. log4j 2.3.x, 2.12.x)
 * is its own range, so "2.12.2 is fixed but 2.13.0 is not" works.
 */
public record AffectedRange(Version introduced, Version fixed, Version lastAffected) {

    public boolean contains(Version v) {
        if (v == null) return false;
        if (introduced != null && v.isOlderThan(introduced)) return false;
        if (fixed != null) return v.isOlderThan(fixed);
        if (lastAffected != null) return !v.isNewerThan(lastAffected);
        return true; // no upper bound: every version from "introduced" on
    }

    @Override
    public String toString() {
        String from = introduced == null ? "0" : introduced.getText();
        if (fixed != null) return "[" + from + ", " + fixed + ")";
        if (lastAffected != null) return "[" + from + ", " + lastAffected + "]";
        return "[" + from + ", *)";
    }
}
