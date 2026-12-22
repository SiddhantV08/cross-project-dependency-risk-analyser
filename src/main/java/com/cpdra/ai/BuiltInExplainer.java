package com.cpdra.ai;

import com.cpdra.risk.RiskFinding;

/**
 * The explanation that always works: no AI, no network, no account. Plain-English text written for each
 * rule and filled in with the finding's own facts (library, version, CVE, fix). Used when no AI service is
 * set up, so "Explain" works for everyone who runs the project.
 */
public final class BuiltInExplainer implements AiProvider {

    @Override public String name() { return "built-in explanation (no AI, offline)"; }
    @Override public String destination() { return null; }
    @Override public String cacheId() { return "builtin"; }

    /** Not used: {@link #explain} works on the finding itself, not on a prompt. */
    @Override
    public String complete(String system, String prompt) {
        return "Select a finding to get its explanation.";
    }

    public String explain(RiskFinding f) {
        String lib = f.getLibraryKey() == null ? "the library" : f.getLibraryKey()
                + (f.getVersion() == null ? "" : " " + f.getVersion());
        String fix = f.getFix() == null ? "Follow the fix shown in the table." : f.getFix();
        String urgency = switch (f.getSeverity()) {
            case CRITICAL -> "This is CRITICAL: fix it first, today if the project is reachable from the internet.";
            case HIGH -> "This is HIGH: plan the fix for this week.";
            case MEDIUM -> "This is MEDIUM: fix it in the next weeks.";
            case LOW -> "This is LOW: housekeeping, fix it when you touch the project.";
        };
        String[] parts = switch (f.getRuleId() == null ? "" : f.getRuleId()) {
            case "vulnerable-library" -> new String[]{
                    lib + " has a publicly known security hole" + (f.getCveId() == null ? "" : " (" + f.getCveId() + ")")
                            + ". Anyone can look up how to attack it.",
                    "Attackers scan the internet for software that still uses vulnerable versions. " + urgency
                            + (f.getEvidencePath().size() > 2 ? " Note: you do not use this library directly; it comes in through "
                            + String.join(" -> ", f.getEvidencePath()) + ", so upgrading the library in between may be enough." : ""),
                    fix + (f.getFixVersion() == null ? "" : " The first version without this hole is " + f.getFixVersion() + "."),
                    "Check whether the vulnerable feature is used at all, make sure the service is "
                            + "not reachable from the internet, and look up the official advisory for " +
                            (f.getCveId() == null ? "this library" : f.getCveId()) + "; it often lists a configuration switch that blocks the attack."};
            case "circular-dependency" -> new String[]{
                    "Some projects need each other in a loop, so none of them can be built, tested or released on its own.",
                    "Every change inside the loop forces all members to change and be released together. The loop usually grows "
                            + "over time and makes the system fragile. " + urgency,
                    fix,
                    "Until the loop is cut, release the members together and avoid adding new dependencies between them."};
            case "single-point-of-failure" -> new String[]{
                    "Many other projects depend on this one. If it breaks, they all break.",
                    "A bug or a bad release here spreads to every project that uses it (its \"blast radius\"). " + urgency,
                    fix,
                    "Protect it: more tests, careful code review, versioned releases and a quick way to roll back."};
            case "version-conflict" -> new String[]{
                    "Different projects use different versions of " + lib + ".",
                    "The same code can behave differently from project to project, and bugs that were fixed in one version "
                            + "come back in another. " + urgency,
                    fix,
                    "At least write down which version is the official one, and use it in all new code."};
            case "missing-version" -> new String[]{
                    "A dependency does not say which version it wants, or its version could not be checked.",
                    "The build may pick a different version tomorrow without anyone noticing, so builds are not repeatable. " + urgency,
                    fix,
                    "Write the version that is used today into the pom.xml (or into the parent's dependencyManagement)."};
            case "snapshot-dependency" -> new String[]{
                    lib + " is an unfinished \"SNAPSHOT\" version that can change at any time.",
                    "The same build can give different results on different days, and releases may contain untested code. " + urgency,
                    fix,
                    "Ask the library's owners for a proper release, and use it as soon as it exists."};
            case "policy" -> new String[]{
                    "This breaks one of your team's own rules (the policy file).",
                    "Your team decided this is not allowed, for example for security or legal reasons. " + urgency,
                    fix,
                    "If there is a good reason to keep it for now, add it to .cpdra-ignore with that reason and an expiry date."};
            default -> new String[]{f.getProblem(), urgency, fix, "None known."};
        };
        return "WHAT IT MEANS: " + parts[0] + "\n\nWHY IT MATTERS: " + parts[1] + "\n\nHOW TO FIX: " + parts[2]
                + "\n\nIF YOU CANNOT FIX IT YET: " + parts[3]
                + "\n\n(Built-in explanation. For a more detailed answer, set up a free AI model: see \"AI settings\".)";
    }
}
