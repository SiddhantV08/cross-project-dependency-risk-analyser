package com.cpdra.vuln;

import java.util.HashMap;
import java.util.Map;

/**
 * Calculates a CVSS v3.0/v3.1 BASE score from a vector such as
 * "CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:C/C:H/I:H/A:H" (Log4Shell = 10.0).
 * Formula and constants from the FIRST CVSS v3.1 specification, section 7.
 */
public final class Cvss3 {

    private Cvss3() {
    }

    /** Returns the base score 0.0-10.0, or -1 if the vector is not a CVSS v3 vector. */
    public static double baseScore(String vector) {
        if (vector == null || !vector.startsWith("CVSS:3")) return -1;
        Map<String, String> m = new HashMap<>();
        for (String part : vector.split("/")) {
            int c = part.indexOf(':');
            if (c > 0) m.put(part.substring(0, c), part.substring(c + 1));
        }
        try {
            boolean scopeChanged = "C".equals(m.get("S"));
            double av = pick(m.get("AV"), "N", 0.85, "A", 0.62, "L", 0.55, "P", 0.2);
            double ac = pick(m.get("AC"), "L", 0.77, "H", 0.44);
            double pr = scopeChanged
                    ? pick(m.get("PR"), "N", 0.85, "L", 0.68, "H", 0.5)
                    : pick(m.get("PR"), "N", 0.85, "L", 0.62, "H", 0.27);
            double ui = pick(m.get("UI"), "N", 0.85, "R", 0.62);
            double c = pick(m.get("C"), "H", 0.56, "L", 0.22, "N", 0.0);
            double i = pick(m.get("I"), "H", 0.56, "L", 0.22, "N", 0.0);
            double a = pick(m.get("A"), "H", 0.56, "L", 0.22, "N", 0.0);

            double iss = 1 - (1 - c) * (1 - i) * (1 - a);
            double impact = scopeChanged ? 7.52 * (iss - 0.029) - 3.25 * Math.pow(iss - 0.02, 15) : 6.42 * iss;
            double exploitability = 8.22 * av * ac * pr * ui;
            if (impact <= 0) return 0.0;
            double raw = scopeChanged ? Math.min(1.08 * (impact + exploitability), 10) : Math.min(impact + exploitability, 10);
            return roundUp(raw);
        } catch (IllegalArgumentException e) {
            return -1;
        }
    }

    private static double pick(String value, Object... pairs) {
        for (int k = 0; k < pairs.length; k += 2) {
            if (pairs[k].equals(value)) return (Double) pairs[k + 1];
        }
        throw new IllegalArgumentException("unknown CVSS metric value " + value);
    }

    /** CVSS v3.1 "Roundup": smallest number with one decimal that is >= the input (float-safe version). */
    static double roundUp(double d) {
        long intInput = Math.round(d * 100000);
        if (intInput % 10000 == 0) return intInput / 100000.0;
        return (Math.floor(intInput / 10000.0) + 1) / 10.0;
    }
}
