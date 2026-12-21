package com.cpdra.util;

import java.util.ArrayList;
import java.util.List;

/**
 * Produces a standard unified diff (the format of "git diff" / "diff -u") between two texts.
 * Uses the classic longest-common-subsequence table, which is fine for pom-sized files.
 */
public final class UnifiedDiff {

    private static final int CONTEXT = 3;

    private UnifiedDiff() {
    }

    /** Returns "" when the texts are equal. Paths are written as "a/&lt;path&gt;" and "b/&lt;path&gt;". */
    public static String diff(String path, String before, String after) {
        List<String> a = lines(before);
        List<String> b = lines(after);
        if (a.equals(b)) return "";

        // 1. LCS lengths, filled from the end
        int n = a.size();
        int m = b.size();
        int[][] lcs = new int[n + 1][m + 1];
        for (int i = n - 1; i >= 0; i--) {
            for (int j = m - 1; j >= 0; j--) {
                lcs[i][j] = a.get(i).equals(b.get(j)) ? lcs[i + 1][j + 1] + 1 : Math.max(lcs[i + 1][j], lcs[i][j + 1]);
            }
        }

        // 2. Walk the table to get an edit script: ' ' keep, '-' delete, '+' insert
        List<char[]> ops = new ArrayList<>(); // [op] with indexes kept in parallel lists
        List<int[]> idx = new ArrayList<>();
        int i = 0;
        int j = 0;
        while (i < n || j < m) {
            if (i < n && j < m && a.get(i).equals(b.get(j))) {
                ops.add(new char[]{' '});
                idx.add(new int[]{i++, j++});
            } else if (j < m && (i == n || lcs[i][j + 1] >= lcs[i + 1][j])) {
                ops.add(new char[]{'+'});
                idx.add(new int[]{i, j++});
            } else {
                ops.add(new char[]{'-'});
                idx.add(new int[]{i++, j});
            }
        }

        // 3. Group changes into hunks with CONTEXT lines around them
        StringBuilder out = new StringBuilder();
        out.append("--- a/").append(path).append('\n');
        out.append("+++ b/").append(path).append('\n');
        int k = 0;
        while (k < ops.size()) {
            while (k < ops.size() && ops.get(k)[0] == ' ') k++;
            if (k >= ops.size()) break;
            int start = Math.max(0, k - CONTEXT);
            int end = k;
            int lastChange = k;
            while (end < ops.size()) {
                if (ops.get(end)[0] != ' ') lastChange = end;
                else if (end - lastChange > 2 * CONTEXT) break;
                end++;
            }
            end = Math.min(ops.size(), lastChange + CONTEXT + 1);

            int aStart = idx.get(start)[0];
            int bStart = idx.get(start)[1];
            int aCount = 0;
            int bCount = 0;
            StringBuilder body = new StringBuilder();
            for (int t = start; t < end; t++) {
                char op = ops.get(t)[0];
                int[] ij = idx.get(t);
                if (op == ' ') {
                    body.append(' ').append(a.get(ij[0])).append('\n');
                    aCount++;
                    bCount++;
                } else if (op == '-') {
                    body.append('-').append(a.get(ij[0])).append('\n');
                    aCount++;
                } else {
                    body.append('+').append(b.get(ij[1])).append('\n');
                    bCount++;
                }
            }
            out.append("@@ -").append(aCount == 0 ? aStart : aStart + 1).append(',').append(aCount)
               .append(" +").append(bCount == 0 ? bStart : bStart + 1).append(',').append(bCount).append(" @@\n");
            out.append(body);
            k = end;
        }
        return out.toString();
    }

    /** Splits into lines without the line endings ("\r\n" and "\n" both work). */
    public static List<String> lines(String text) {
        List<String> out = new ArrayList<>();
        if (text == null || text.isEmpty()) return out;
        String[] parts = text.split("\r?\n", -1);
        int count = parts.length;
        if (text.endsWith("\n")) count--; // last empty piece after the final newline
        for (int i = 0; i < count; i++) out.add(parts[i]);
        return out;
    }
}
