package com.cpdra;

import com.cpdra.model.Version;
import com.cpdra.model.VersionRange;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** TC-01 to TC-05 (from version 1) plus Maven ordering and the long-number crash (bug #1). */
class VersionTest {

    private static Version v(String s) {
        return new Version(s);
    }

    // ----- version-1 tests (unchanged)

    @Test
    void olderPatchIsOlder() {
        assertTrue(v("2.14.1").isOlderThan(v("2.17.1")));
    }

    @Test
    void numbersAreComparedAsNumbersNotText() {
        // As text "2.9" > "2.10", but as numbers 9 < 10
        assertTrue(v("2.9.8").isOlderThan(v("2.10.0")));
    }

    @Test
    void trailingZerosAreEqual() {
        assertEquals(v("1.0"), v("1.0.0"));
    }

    @Test
    void snapshotIsOlderThanRelease() {
        Version snap = v("1.0.0-SNAPSHOT");
        assertTrue(snap.isSnapshot());
        assertTrue(snap.isOlderThan(v("1.0.0")));
        assertFalse(v("1.0.0").isSnapshot());
    }

    @Test
    void emptyVersionIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> v("  "));
    }

    // ----- bug #1: long numeric parts crashed with NumberFormatException

    @Test
    void hugeNumbersDoNotCrashAndCompareCorrectly() {
        Version a = v("20240101123456");
        Version b = v("20240101123457");
        assertTrue(a.isOlderThan(b));
        assertTrue(v("1.0.99999999999999999999").isNewerThan(v("1.0.2147483648")));
    }

    // ----- Maven ordering

    @Test
    void mavenQualifierOrder() {
        String[] ordered = {"1.0-alpha-1", "1.0-beta", "1.0-milestone-2", "1.0-rc1", "1.0-SNAPSHOT", "1.0", "1.0-sp1", "1.0.1"};
        for (int i = 0; i + 1 < ordered.length; i++) {
            assertTrue(v(ordered[i]).isOlderThan(v(ordered[i + 1])), ordered[i] + " < " + ordered[i + 1]);
        }
    }

    @Test
    void shortQualifierAliases() {
        assertEquals(v("1.0-a1"), v("1.0-alpha1"));
        assertEquals(v("1.0-cr2"), v("1.0-rc2"));
        assertEquals(v("1.0.0-rc1"), v("1-rc1"));
    }

    @Test
    void releaseWordsMeanRelease() {
        assertEquals(v("5.3.18"), v("5.3.18.RELEASE"));
        assertEquals(v("4.2.0"), v("4.2.0.Final"));
        assertEquals(v("1.1"), v("1.1-GA"));
        assertEquals(v("5.3.18").hashCode(), v("5.3.18.RELEASE").hashCode());
    }

    @Test
    void guavaFlavoursAreTheSameRelease() {
        assertEquals(v("31.1-jre"), v("31.1-android"));
        assertFalse(v("31.1-jre").isPreRelease());
        assertTrue(v("31.1-jre").isOlderThan(v("32.0.0-android")));
        assertFalse(v("32.0.0-jre").isOlderThan(v("32.0.0-android")));
    }

    @Test
    void timestampedSnapshotIsSnapshot() {
        assertTrue(v("1.0-20240101.123456-3").isSnapshot());
    }

    @Test
    void parseOrNullRefusesRangesAndProperties() {
        assertNull(Version.parseOrNull("${x}"));
        assertNull(Version.parseOrNull("[1.0,2.0)"));
        assertNull(Version.parseOrNull(" "));
    }

    @Test
    void versionRangesWork() {
        VersionRange r = VersionRange.parse("[1.0,2.0)");
        assertTrue(r.contains(v("1.0")));
        assertTrue(r.contains(v("1.9.9")));
        assertFalse(r.contains(v("2.0")));
        VersionRange multi = VersionRange.parse("(,1.0],[1.2,)");
        assertTrue(multi.contains(v("0.5")));
        assertFalse(multi.contains(v("1.1")));
        assertTrue(multi.contains(v("3")));
        assertEquals(v("1.5"), VersionRange.parse("[1.5]").highestInclusiveBound());
        assertThrows(IllegalArgumentException.class, () -> VersionRange.parse("[1.0"));
    }
}
