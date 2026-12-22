# Changes compared with version 1

Version 1 is the original implementation of this project (not included in this repository).
This file lists every behaviour that is different in version 2, and why.
Sections are added per phase.

## Phase 1: correctness and foundations

### Bugs fixed (each one has a regression test that failed on version 1)

| # | Version 1 behaviour | Version 2 | Test |
|---|---|---|---|
| 1 | `Version` used `Integer.parseInt`; a part like `20240101123456` threw `NumberFormatException`, and the loader only caught `InvalidPomException`, so **one odd pom killed the whole scan**. | Version parts are `BigInteger`. The loader catches *any* `RuntimeException` per file and turns it into a warning. A fuzz test feeds 40 sets of random garbage poms through the loader and the full analysis. | `VersionTest.hugeNumbersDoNotCrash…`, `ProjectLoaderTest.hugeVersionNumberDoesNotKillTheScan`, `ProjectLoaderTest.randomGarbageNeverThrows` |
| 1b | Qualifiers were compared alphabetically: `SP` < release, `-jre` / `-android` counted as pre-releases, `.RELEASE` / `.Final` / `.GA` differed from the plain number. | Maven ordering: `alpha < beta < milestone < rc < snapshot < release < sp`, with the aliases `a`, `b`, `m`, `cr`. `jre`, `android`, `final`, `ga` and `release` mean "release", so `5.3.18.RELEASE == 5.3.18` and `31.1-jre == 31.1-android`. Version ranges like `[1.0,2.0)` are parsed explicitly instead of being treated as versions. | `VersionTest.mavenQualifierOrder`, `releaseWordsMeanRelease`, `guavaFlavoursAreTheSameRelease`, `versionRangesWork` |
| 2 | Only the pom's own `<properties>` were used. `${lib.v}` defined in the parent gave a **false "Missing version"**. | An effective model is built through the whole parent chain: `relativePath` → scanned set → local repository. It merges properties top-down (child wins) and adds `project.*` / `project.parent.*`. It also merges `dependencyManagement` from parents, including property references, plus `scope=import` BOMs and dependencies declared in parents. Each version remembers where it came from ("property lib.v from parent org.acme:parent"). | `PomParserTest.propertyFromParentResolvesInChild`, `managedVersionWithPropertyInParentIsUsed`, `childOverridesParentPropertyAndGrandparentsWork`, `parentFromLocalRepositoryAndBomImport` |
| 3 | A recursive DFS recorded one cycle per back edge: with A→B, A→C, B→C, C→A it reported A→B→C→A but **missed A→C→A**. It also produced one duplicate finding per member. | Iterative Tarjan finds the strongly connected components, and Johnson's algorithm lists every elementary cycle inside each one. Listing stops at 200 cycles per SCC, with a warning. There is **one finding per SCC**, listing its members and cycles. Both algorithms use explicit stacks: a 20,000-project chain, and a ring of 20,000, run in well under a second. | `RiskRulesTest.findsEveryElementaryCycle`, `GraphAlgorithmsTest.*` |
| 4 | The vulnerability "database" had 10 hard-coded "older than X" entries, some of them wrong: log4j-core **2.17.1** was listed as the Log4Shell fix, so 2.16.0 was a false positive. | `vuln/builtin-vulnerabilities.json` has 16 entries with affected ranges `[introduced, fixed)` per branch, CVSS score and vector, aliases, references and a CISA KEV flag. Every entry was checked against OSV.dev (see the table below). | `VulnerabilityDatabaseTest.*` |
| 5 | Test-scope dependencies counted fully by default (`junit 4.12 <scope>test</scope>` was a full finding). | Test, provided and system scopes are left out of cycles, blast radius and SPOF by default. Their vulnerability findings are kept but weighted ×0.25 (`TestScopePolicy`: INCLUDE / DOWNWEIGHT / EXCLUDE, CLI `--test-scope`). | `RiskRulesTest.testScopePolicy`, `testScopedInternalDependencyIsNotACycle` |
| 6a | `Files.walk(maxDepth 6)` silently skipped deeper folders. | Default depth is 12 (`--max-depth`), and a warning names how many folders were not scanned. `target/`, `build/`, `.git/`, `node_modules/` and similar folders are skipped. | `ProjectLoaderTest.tooDeepFoldersAreWarnedAbout`, `buildFoldersAreIgnored` |
| 6b | A duplicate project key was dropped with a vague warning. | The warning names both files and both versions; the newer version is kept. | `ProjectLoaderTest.duplicateKeysAreReportedWithBothVersions` |
| 6c | `GraphPanel` ran the layout and `findCycles()` on every repaint. | The cycle edges are cached per report, and the layout is recomputed only when the size or the library toggle changes. The graph caches its SCCs and cycles (lazily, thread-safe). | (UI) |
| 6d | Mutable singletons were read by rules on a worker thread while the GUI wrote them, with no synchronisation. Listener calls were marshalled to the EDT ad hoc. | Rules get an immutable `AnalysisConfig` (Builder) through the constructor. `AppSettings` is only GUI preferences (volatile fields) and is turned into a snapshot config per run. `SwingAnalysisListener` moves *all* callbacks to the EDT in one place. Listener lists are `CopyOnWriteArrayList`. | `RiskRulesTest.testScopePolicy` (config injection) |
| 6e | A `<parent>` loop between poms was not considered. | It is detected and reported as a warning. | `ProjectLoaderTest.parentLoopDoesNotHang` |

### Vulnerability database: verified against OSV.dev (December 2026)

| Library | CVE | Version 1 said | Verified data used now |
|---|---|---|---|
| log4j-core | CVE-2021-44228 (Log4Shell) | fixed in 2.17.1 | fixed in **2.15.0**. Backports 2.12.2 (Java 7) and 2.3.1 (Java 6). Introduced in 2.0-beta9. CVSS 10.0, KEV |
| log4j-core | CVE-2021-45046 | (not listed) | fixed in 2.16.0 / 2.12.2 / 2.3.1, CVSS 9.0, KEV |
| log4j-core | CVE-2021-45105 | (not listed) | fixed in 2.17.0 / 2.12.3 / 2.3.1, HIGH, CVSS 8.6 (OSV/GHSA vector; NVD now lists 5.9) |
| log4j-core | CVE-2021-44832 | (not listed) | introduced 2.0-beta7, fixed in 2.17.1 / 2.12.4 / 2.3.2, CVSS 6.6. This is where "2.17.1" really belongs |
| h2 | CVE-2021-42392 | fixed in 2.1.210 | **[1.1.100, 2.0.206)**, CVSS 9.8 |
| h2 | CVE-2022-23221 | (merged into the one above) | fixed in 2.1.210, CVSS 9.8 |
| jackson-databind | CVE-2022-42003 / 42004 | one entry, single fix | per branch: 2.12.7.1 and 2.13.4.2 (42003); 2.12.7.1 and 2.13.4 (42004) |
| junit | CVE-2020-15250 | LOW | **MEDIUM** (OSV: MODERATE), [4.7, 4.13.1) |
| spring-beans | CVE-2022-22965 (Spring4Shell) | fixed in 5.3.18 | 5.2.20.RELEASE (5.2.x branch) and 5.3.18; KEV |
| guava | CVE-2023-2976 / CVE-2020-8908 | one entry | two entries, both fixed in 32.0.0 per OSV (the 30.0 fix for CVE-2020-8908 was incomplete): MEDIUM 5.5 and LOW 3.3 |

The other entries (commons-text CVE-2022-42889, snakeyaml CVE-2022-1471, commons-collections CVE-2015-7501,
mysql-connector CVE-2022-21363) matched OSV and were kept, with added ranges, CVSS scores and references.

### Rule behaviour changes

- **Circular dependency:** one finding per group of tangled projects (SCC) instead of one per member. The fix text names concrete edges to cut, from a greedy feedback-arc-set heuristic.
- **Single point of failure** also covers external libraries used by ≥70% of projects (and at least 3). Such a finding is LOW, or MEDIUM when the library is also vulnerable. These findings have no single project, so the table shows "(all projects)".
- **Missing version:**
  - a version *range* is reported as "not pinned";
  - when the parent pom isn't available (e.g. `spring-boot-starter-parent` without a local repository), a missing version is LOW "unverifiable" instead of MEDIUM, because it is very probably managed there.
- **Version conflict:** only the projects on an older version are flagged, and the newest version is suggested. Version 1 flagged every user.
- **Vulnerable library:** each finding carries a structured CVE, version, fix version on the *same* branch, CVSS and scope. A CISA KEV ("known exploited") entry bumps severity by one level.

### Structured findings

`RiskFinding` now has a `ruleId`, `severity`, `projectKey`, `relatedProjects`, `libraryKey`, `version`, `fixVersion`, `cveId`, `cvss`, `scope`, `evidencePath` (e.g. `app → core → log4j-core 2.14.1`), `problem`, `fix`, `weightFactor` and a stable 16-hex **fingerprint**.
- The fingerprint is a hash of rule, project, library, version and CVE, not of the wording, so it survives text changes.
- It is used for de-duplication, suppressions and baselines.

### New scoring model (version 1: additive points 5/12/25/40, capped at 100)

| | Version 1 | Version 2 |
|---|---|---|
| own risk | Σ points, capped at 100. Three criticals scored the same as five | `100·(1−e^(−Σw/20))` with w = 1/3/7/15 per severity × weight factor (×0.25 test scope, ×1.5 known exploited, ÷√n for findings shared by n projects). Saturating, so 3 and 5 criticals differ |
| dependencies | ignored | **inherited risk** = 0.5 × worst `combine(own, inherited)` over internal dependencies outside the project's own loop |
| blast radius | shown, not used | **criticality**: score × (1 + 0.3 × blastRadius/(n−1)) |
| overall | plain average | 0.5 × max + 0.5 × mean weighted by (1 + blast radius). One disaster among 20 clean projects is no longer hidden |

`combine(a, b) = 100 − (100−a)(100−b)/100` (probabilistic OR).

### Sample results: version 1 vs version 2

| Sample | Version 1 | Version 2 | Why |
|---|---|---|---|
| sample1-healthy-shop | 0, no findings | 0, no findings | unchanged |
| sample2-circular-banking | overall 42; 3 CRITICAL + 2 HIGH cycle findings | overall **56**; 1 CRITICAL + 1 HIGH cycle finding (one per loop). Accounts/Payments/Notifications 57, Loans 45, Credit Score 42 | one finding per SCC; Loans and Credit Score now inherit risk from the Accounts loop; overall is no longer a plain average |
| sample3-vulnerable-hospital | overall 70; 13 findings (5 CRITICAL) | overall **89**; 19 findings (7 CRITICAL) | Log4Shell's companion CVEs (45046, 45105, 44832) and the two H2 CVEs are now separate, correct entries; Reports Service inherits Patient Service's risk |
| sample4-college-erp | overall 11; ERP Core HIGH SPOF; legacy-fees skipped | overall **39**; ERP Core HIGH SPOF (6 affected); legacy-fees skipped with a warning | projects that depend on ERP Core inherit part of its risk; overall = blend of max and mean |

The table shows offline results with no repository configured, which is what the golden tests use. Sample 1-4 numbers
did not change in Phase 2: their libraries are not in the mock repository, so they get no transitive dependencies
offline. With `~/.m2` (the CLI default) or `--online`, more transitive findings may appear.

### Removed or renamed

- `RiskFinding(String, Severity, String, String, String)` still exists for compatibility, but the Builder is preferred.
- `AppSettings` no longer holds analysis thresholds read by rules; use `AnalysisConfig`.
- `GraphPanel.findCycles()` per repaint is gone.

## Phase 2: real analysis

| Area | Version 1 | Version 2 |
|---|---|---|
| Dependencies analysed | direct only | **transitive** (nearest wins, scope propagation, optional, exclusions, project dependencyManagement, BOMs), from local repositories, Maven Central (`--online`), or a `mvn dependency:tree` file. Findings show the path. Internal projects are not expanded: their risk arrives through propagation |
| Vulnerability data | 10 hard-coded entries | built-in verified JSON, plus **OSV.dev** with `--online` (batch query, cached, ranges re-checked locally). **CISA KEV** raises severity; **EPSS** is recorded. Network failure = warning + built-in data |
| CVE id in findings | the database id | always the CVE when one exists (OSV's GHSA ids are aliases), so fingerprints are equal online and offline |
| Risk propagation | none | inherited risk over the SCC condensation (see docs/SCORING.md) |
| Loop fix | "move shared code into a common module" | concrete edges to cut (greedy feedback arc set) |
| Metrics | none | fan-in, fan-out, instability, depth, blast radius per project |
| Shared external libraries | not considered | SPOF rule flags libraries used by ≥70% of projects |
| Graph view | fixed circle layout, recomputed on every repaint | force-directed layout on a background thread, zoom/pan/drag, click to highlight blast radius and dependencies, ripple animation, search, severity filter, tooltips with the score breakdown |
| Outputs | HTML, CSV | + JSON, SARIF 2.1.0, CycloneDX 1.5 SBOM, PNG (`--render-png`), baseline comparison (`--baseline`, `--fail-on-new`), `.cpdra-ignore` suppressions |
| Exit codes | none: always 0 | 0 / 1 (`--fail-on`, `--fail-on-new`) / 2 |

Smaller decisions:
- **Unresolved libraries:** when a repository is configured but some library poms are missing, one summary warning
  lists them. With no repository at all there is no warning: that is the explicit "direct only" situation.
- **Scope:** a library that is test-only through one path but production through another counts as production.
- **Library colours in the graph:** a library square is coloured only by vulnerabilities of the version(s) declared
  directly, so a fixed direct version is not painted red because of a vulnerable transitive copy elsewhere.
- **`DependencyGraph.getAllDependents`:** no longer caches a set per node. On a 20,000-project chain the cache used
  O(n²) memory and the test ran out of heap. A BFS per call is cheap for real workspaces.
- **Johnson's algorithm:** now re-splits only the SCC that lost its start node, instead of searching the whole rest of
  the graph from every start node. A 20,000-project ring went from about 26 s to 60 ms.

## Phase 3: simulation, fix planning and new views

These are all new features; none of them existed in version 1. None of them changes any score.

| Feature | Notes |
|---|---|
| What-if simulator | Command pattern with undo/redo. Edits are applied to in-memory pom models (`PomModel.with*`) and the workspace is rebuilt (`Workspace.withRawModels`); files are never written |
| Version location tracking | `Dependency` now records the pom (and property) its version text lives in. This is what makes "bump the parent property once" possible. `Dependency.equals` was added (version 1 used identity), so unchanged projects keep their resolution in simulations |
| Re-resolution rule | a project is re-resolved when its dependencies OR its `<dependencyManagement>` change (a managed version steers transitive versions) |
| Fix plan | candidates from findings, each one simulated, ranked by risk removed per effort. Upgrades never downgrade a project that is already newer, and keep the version flavour (`-jre`) |
| Auto-fix patches | layout-preserving text edits + unified diff. Verified with `git apply` on a copy: sample3 89 -> 8, sample2 56 -> 13 (both loops cut; a SNAPSHOT and a single-point-of-failure finding remain, they have no automatic fix) |
| `UnifiedDiff` | deletions are now printed before insertions (standard `diff -u` order); `apply()` was added (used by tests) |
| DSM, Monte Carlo chart | GUI tabs and `--render-png` (`-dsm.png`, `-montecarlo.png`) |
| HTML report | version 1 wrote static tables. It is now a self-contained interactive page (template resource + embedded JSON, no network). Names are escaped, and the JSON is made inert inside `<script>` |
| Insights (stretch) | GPL/AGPL license check and git change coupling; informational only |
| Mock repository | `legacy-utils` now declares a GPL license and `log4j-core 2.14.1` its Apache license (for `--insights`); resolution results are unchanged |

License data is read only from poms that are available locally or via `--online`. Gradle and
package.json projects are parsed, but they get no transitive resolution and no patches.

## Phase 4: staleness and real-world inputs

| Change | Details |
|---|---|
| Staleness check | `PomRepository.availableVersions` reads `maven-metadata.xml` (local repositories, or Maven Central with `--online`, cached for 24 h). `Insights.staleness` reports direct dependencies behind the newest stable release of the same flavour. Shown in `--insights`, the Insights tab and the HTML report. Not scored |
| Mock repository | `maven-metadata.xml` files added for 8 libraries (trimmed lists for the offline demo, not the real current versions) |
| Reactor SNAPSHOTs | a module depending on a sibling at the same `-SNAPSHOT` version as both projects is no longer flagged: they are built together. Apache Maven went from 370 to 116 SNAPSHOT findings. sample2 (separate projects) is still flagged |
| Fixture poms | build files in a module's `src/` folder are skipped (`--scan-src` to include them). Apache Maven went from 1,319 "projects" to its 97 real modules |
| Unreadable parents/BOMs | `Project.getUnavailablePoms()`. Dependencies whose version may come from them give ONE LOW finding per project ("N versions could not be checked") instead of one per dependency. petclinic offline went from 52 (103 findings) to 5 (10 findings) |
| `<name>${project.artifactId}</name>` | now resolved like other properties (it was shown literally) |
| .zip input | CLI and GUI accept a .zip. Only build files are extracted, zip slip and oversized archives are refused, and the temp folder is deleted |

Sample scores are unchanged (golden tests).

## Phase 5: team policy, GitHub links, AI explanations, beginner-friendly UI

| Change | Details |
|---|---|
| Policy file | `.cpdra-policy.json` or `--policy`: banned libraries (globs, `below` a version), banned licenses, max major versions behind (scored findings through `PolicyRule`); gates for the overall score, per-project scores and finding counts (exit 1 on failure). Shown in the CLI, GUI summary, Extra checks tab, JSON and HTML |
| GitHub / https .zip links | CLI argument or "Open GitHub link...". Downloaded as GitHub's zipball, only build files unpacked, temp files removed; optional `GITHUB_TOKEN` (sent to api.github.com only) |
| Explain with AI | optional, `--explain <n>` or a GUI button: Claude (`claude-opus-5-5`) over plain HTTP, project names anonymised, the text is shown before sending, answers cached. Credentials: `ant auth login` or `ANTHROPIC_API_KEY` |
| UI for beginners | "Start here" tab, plain tab names (Dependency map, All problems, Fix it...), a "What you see / What to do" banner per tab, tooltips, a one-sentence verdict |
| Docs | `docs/BEGINNERS-GUIDE.md` (no jargon) and `docs/TECHNICAL-GUIDE.md`; screenshots in `docs/screenshots/` |
| CI | `.github/workflows/ci.yml`: Maven tests, the javac-only path, and scanning the samples with SARIF/HTML/SBOM artifacts |
| HTTP layer | `HttpTransport` gained `download` (streamed, size-capped) and `post` with headers and status |

| Explain for everyone | "Explain with AI" became "Explain": a built-in explanation that needs no AI, network or account, plus optional providers behind one `AiProvider` interface: Google Gemini (free key), local Ollama, Claude, or any OpenAI-compatible service (`--ai`, "AI settings..."). Keys are kept in memory only; failures fall back to the built-in text |

Sample scores are unchanged (golden tests). 197 tests.

## Phase 6: PDF report and usability

| Change | Details |
|---|---|
| PDF report | `--pdf`, `--out x.pdf`, and the default in "Export report...": summary, project scores, simulated fix plan, all problems, map, matrix, failure simulation, policy gates, page numbers. Built-in PDF writer, no library |
| Fix it tab | redesigned as three numbered steps with a large before/after score; plain names ("Find the best fixes", "Try all fixes", "Save the changes as patch files"); manual edits under "Show advanced"; the fix list is re-ranked after each tried fix and cleared after undo/redo so it never shows stale fixes |
| Matrix tab | cells scale up to fill the space, a plain-language legend, hover explanations, and a "How to read this grid" panel with an example from the loaded projects |
| Failure simulation | plain-language headline, axis labels and a "Protect X first" conclusion (also in the PNG, HTML and PDF charts) |
| Look | native operating-system look with fonts of at least 13 pt; export runs in the background and offers to open the file |

Scores are unchanged. 201 tests.

## Final comparison with version 1

The same four samples were run through both CLIs (version 2 offline, `--no-m2`):

| Sample | v1 overall | v2 overall | Why it differs |
|---|---|---|---|
| sample1-healthy-shop | 0 | 0 | same: no findings |
| sample2-circular-banking | 42 | 56 | one finding per loop (not one per member); √n sharing; criticality; overall now blends max and mean |
| sample3-vulnerable-hospital | 70 | 89 | verified CVE ranges (no Log4Shell false positive on 2.16+, h2 fix 2.0.206); test-scope junit down-weighted; saturating curve, so 5 criticals count more than 3 |
| sample4-college-erp | 11 | 39 | ERP Core's risk is inherited by its 6 dependents and weighted by its blast radius; the broken `legacy-fees` pom is still skipped with a warning |
| sample5-transitive-shop (new) | n/a | 85 | needs transitive resolution (`--repo samples/mock-repo`) |

The ERP Core SPOF finding (6 dependents, HIGH) and the "broken pom skipped with a warning" behaviour are the same
as in version 1.
