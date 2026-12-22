# Cross-Project Dependency Risk Analyser

[![CI](https://github.com/SiddhantV08/cross-project-dependency-risk-analyser/actions/workflows/ci.yml/badge.svg)](https://github.com/SiddhantV08/cross-project-dependency-risk-analyser/actions/workflows/ci.yml)

A Java 17 desktop app and CLI that scans a whole folder of Maven projects (or a `.zip`, or a GitHub link), builds
the dependency graph **between** them, and finds the risks no single project shows: vulnerable libraries (also deep
in the transitive tree), circular dependencies, single points of failure, version conflicts and unpinned versions.
Every project gets an explainable 0–100 risk score that includes the risk it **inherits** from what it depends on.
It then *simulates* fixes, ranks them by risk removed per unit of effort, and writes ready-to-apply `.patch` files.

| Dependency graph (click = blast radius) | What-if simulator + ranked fix plan |
|---|---|
| ![graph](docs/screenshots/gui-graph.png) | ![what-if](docs/screenshots/gui-whatif.png) |
| **Dependency structure matrix** | **Interactive offline HTML report** |
| ![dsm](docs/screenshots/gui-dsm.png) | ![html](docs/screenshots/html-report.png) |

### Highlights
- **Graph algorithms:** iterative Tarjan SCC and Johnson's cycle enumeration (20,000-node graphs, no stack
  overflow), greedy feedback-arc-set for "which dependency to cut", BFS blast radius, Fruchterman–Reingold layout,
  and a seeded Monte Carlo failure simulation.
- **Maven semantics reimplemented from scratch:** parent chains, `${properties}`, dependencyManagement, BOM imports,
  nearest-wins transitive mediation, scopes, exclusions, and Maven version ordering.
- **Security data:** a verified offline CVE database, plus opt-in OSV.dev, CISA KEV (known exploited) and EPSS.
- **Fix planning:** a Command-pattern simulator with undo/redo. Every suggested fix is simulated, and patches are
  verified by applying them to a copy (the measured score drop equals the simulated one).
- **Reports for every audience:** a printable PDF (from a PDF writer built from the specification, no library),
  an interactive offline HTML page, CSV, JSON, SARIF and a CycloneDX SBOM.
- **CI-ready:** exit codes, `--fail-on`, baseline diffs, a policy file with quality gates, SARIF for GitHub code
  scanning, a CycloneDX SBOM, and a GitHub Actions workflow that runs the tests and scans the samples.
- **Explain any finding:** a built-in plain-English explanation that always works, or optionally an AI model
  (free Google Gemini, local Ollama, or Claude), with your project names anonymised.
- **Tested on real code:** spring-petclinic-microservices and Apache Maven (97 modules in 2.5 s).
- **Simple stack:** Java 17 + the JDK only (Swing, java.net.http, the built-in XML parser). The only dependency
  is JUnit 5, for tests. About 15k lines of code and 201 tests.

**Getting started:** read [docs/BEGINNERS-GUIDE.md](docs/BEGINNERS-GUIDE.md) (no jargon: what it is for and
how to use it). **Technical details** (architecture, algorithms, maths, patterns, testing) are in
[docs/TECHNICAL-GUIDE.md](docs/TECHNICAL-GUIDE.md).
[CHANGES.md](CHANGES.md) lists every behavioural difference from the original implementation (version 1).

## Run

Needs a JDK 17 or newer. No other dependencies.

```sh
sh run.sh                                                 # window (Linux/macOS/Git Bash)
run.bat                                                   # window (Windows)
sh run.sh --cli samples/sample3-vulnerable-hospital       # report in the terminal
sh run.sh --cli https://github.com/spring-petclinic/spring-petclinic-microservices   # any public repo
mvn test                                                  # tests (JUnit 5)
```

`run.sh` / `run.bat` compile with plain `javac` into `build/classes`; Maven is not needed to run the app.

### Command line

```
java -cp build/classes com.cpdra.Main --cli <folder | .zip | GitHub link> [options]

  --out <file>             report; format from the extension: .html .pdf .csv .json .sarif .cdx.json
  --html/--pdf/--csv/--json/--sarif/--sbom <file>
  --fail-on <severity>     exit 1 if any finding is LOW|MEDIUM|HIGH|CRITICAL or worse
  --baseline <old.json>    compare with an earlier --json report: new / resolved / unchanged findings
  --fail-on-new            with --baseline: exit 1 only for NEW findings (at --fail-on level, default LOW)
  --ignore-file <file>     suppressions (default <folder>/.cpdra-ignore)
  --policy <file>          policy rules + gates (default <folder>/.cpdra-policy.json); a failed gate exits 1
  --explain <n|fingerprint> explain finding n in plain English
  --ai <provider>          auto | builtin | gemini | ollama | claude | custom (who writes the explanation)
  --render-png <file.png>  draw the views without a screen: graph, <file>-libraries.png, <file>-dsm.png,
                           <file>-montecarlo.png
  --online                 OSV.dev, CISA KEV, EPSS and Maven Central (cached in ~/.cpdra/cache)
  --repo <dir>             extra local Maven repository; --no-m2 to skip ~/.m2/repository
  --no-transitive          direct dependencies only
  --tree-file <file>       use `mvn dependency:tree` output instead of resolving
  --max-depth <n>          folder scan depth (default 12, with a warning when it cuts)
  --scan-src               also read build files inside module src/ folders (normally test fixtures)
  --test-scope include|downweight|exclude
  --trials <n> --seed <n>  Monte Carlo blast radius (default 10000 trials, seed 42; 0 = off)
  --fix-plan               print the ranked fix plan (also added to --json / --out .html)
  --patches <dir>          write unified-diff .patch files for the whole plan (your poms are never changed)
  --insights               informational: outdated libraries, copyleft licenses, git change coupling
  --help
```

Exit codes: **0** ok, **1** findings at or above `--fail-on` or a failed policy gate, **2** usage or I/O error.

## What it finds out (and how)

### Transitive dependencies
Log4Shell usually arrives *through* another library. For every external dependency, the resolver reads its pom from:
1. your scanned projects;
2. local repositories (`~/.m2/repository`, `--repo samples/mock-repo`);
3. Maven Central, with `--online` only (cached in `~/.cpdra/cache`).

It applies Maven's rules: **nearest wins**, the scope propagation table, `<optional>`, `<exclusions>`, the project's
`<dependencyManagement>` overriding transitive versions, and `scope=import` BOMs. A finding carries the full path:

```
[CRITICAL] checkout: commons-text 1.9 has CVE-2022-42889 (Text4Shell) ..., brought in transitively:
           checkout:1.0.0 -> acme-http-client:1.4.0 -> acme-commons:1.1 -> commons-text:1.9
```

Alternatively, `--tree-file tree.txt` uses Maven's own answer: `mvn dependency:tree > tree.txt`.

### Vulnerability data
- **Offline (default):** a built-in database of 16 hand-verified entries (`vuln/builtin-vulnerabilities.json`) with
  ranges per branch, so a log4j 2.12.1 user is told to move to 2.12.2, not 2.15.0.
- **`--online`:**
  - **OSV.dev** (batch query, each record cached for a day, version ranges re-checked locally with Maven ordering);
  - **CISA KEV:** a "known exploited" CVE goes up one severity level and weighs ×1.5;
  - **EPSS:** exploit probability.

  If the network is down, you get a warning and the built-in data is used.

### Architecture metrics (per project)
Fan-in (Ca), fan-out (Ce), Martin's **instability** I = Ce / (Ca + Ce), **depth** (longest dependency chain below
it, computed on the SCC condensation), and **blast radius** (all projects that break if it breaks). They are shown in
graph tooltips and in the JSON report.

### Loops and how to break them
Tarjan's algorithm finds each group of tangled projects (SCC), and Johnson's algorithm lists every elementary loop
inside it. A greedy **feedback arc set** then suggests the fewest dependencies to remove. It prefers cutting edges
that point to rarely used projects, which are usually the "wrong-way" dependency. The suggested cut appears in the
finding's fix text, e.g. "Remove this dependency to break every loop: Credit Score -> Loans".

### CI
- `--fail-on HIGH`: exit code 1 if anything HIGH or worse is found.
- `--baseline last.json --fail-on-new`: fail only on findings that are *new* since the last run. Fingerprints are
  stable across wording changes and across online/offline mode.
- `.cpdra-ignore` in the scanned folder suppresses findings, one per line. A reason is required, the expiry date is
  optional, and an expired line is reported and stops suppressing:

  ```
  fp:3f9a0c1d2e4b5a69 | not reachable from user input | 2027-06-30
  rule:snapshot-dependency project:com.bharatbank:loans | credit-score 1.0 is released next sprint
  ```

- Reports: `--sarif` for GitHub code scanning (results point at the pom line), `--sbom` for a CycloneDX 1.5 SBOM with
  vulnerabilities, and `--json` for machine-readable output.

### Policy file (rules + quality gates)
Put `.cpdra-policy.json` in the scanned folder, or pass `--policy <file>`. An example is in
[samples/policy-example.json](samples/policy-example.json).
- **Rules** become normal, scored findings:
  - `bannedLibraries`: glob patterns, optionally only `below` a version, with a reason;
  - `bannedLicenses`: e.g. GPL/AGPL (LGPL and "exception" licenses are allowed unless `allowLesser` is false);
  - `maxMajorsBehind`: how far behind the newest release a library may be.
- **Gates** pass or fail after scoring: `maxOverallScore`, `maxProjectScore` per project pattern (e.g. `*-service`),
  and `maxFindings` per severity. A failed gate gives exit code 1 and appears in the GUI summary, the Insights tab,
  and the JSON and HTML reports.
- Mistakes in the file give warnings, never a crash.

### GitHub links
`--cli https://github.com/owner/repo`, `.../tree/<branch>/<folder>`, `git@github.com:owner/repo.git`, or any
https link to a `.zip`. In the window, use "Open GitHub link...". The repository is downloaded as GitHub's own
zip archive (git is not needed) and unpacked with the same protections as an uploaded zip. Temp files are deleted
afterwards. Pasting a link is consent to that one download; the analysis itself stays offline unless `--online` is
also given. A `GITHUB_TOKEN` environment variable, if set, is sent to api.github.com only (for private
repositories and a higher rate limit).

### Explain a finding (works for everyone; AI optional)
In the "All problems" tab, select a problem and press **Explain** (CLI: `--explain 3`). You get four parts: what
it means, why it matters, how to fix it, and what to do if you can't fix it yet. Who writes the answer is a
setting ("AI settings..." or `--ai`). Automatic mode picks the first one that is set up:

| Source | Cost / setup | Where the text goes |
|---|---|---|
| **Built-in** (`--ai builtin`) | nothing; always works | nowhere (offline, no AI: rule-specific text filled with the finding's facts) |
| **Google Gemini** (`--ai gemini`) | free key from aistudio.google.com (`GEMINI_API_KEY`, or paste it in the window) | Google |
| **Ollama** (`--ai ollama`) | free; install ollama.com and download a model | nowhere (runs on your computer) |
| **Claude** (`--ai claude`) | paid; `ant auth login` or `ANTHROPIC_API_KEY` | Anthropic |
| **Any OpenAI-compatible service** (`--ai custom`) | `CPDRA_AI_URL` (+ `CPDRA_AI_KEY`, `CPDRA_AI_MODEL`), e.g. Groq or OpenRouter | that service |

- **Privacy:** your project names are replaced with `internal-module-N` before anything is sent (whole words
  only, so `log4j-core` stays intact). The window shows the exact text and asks once per destination.
- **Keys** are read from the environment or typed into the window for one session. They are never saved.
  There is deliberately no shared key built into the app: anyone could copy it from the code.
- **Caching:** AI answers are cached in `~/.cpdra/cache/ai`, so the same question is never sent twice.
- **If an AI service fails** (no internet, free limit reached), the window shows the built-in explanation instead.

### Graph view (GUI)
- Force-directed layout (Fruchterman-Reingold, on a background thread; separate groups are packed side by side).
- Wheel = zoom, drag background = pan, drag node = move it.
- **Click a node:** orange = projects that break if it breaks; blue = what it relies on.
- **Double-click / "Animate blast radius":** watch the failure spread hop by hop.
- Search box, severity filter, libraries on/off, tooltips with the score breakdown and metrics, loop edges in red.

### What-if simulator, fix plan and auto-fix patches
The **Fix it** tab (and `--fix-plan` / `--patches`) works on virtual copies of your poms. In the window it is laid
out as three steps: **1. Find the best fixes** (ranked list; "Try the selected fix" or "Try all fixes"),
**2. See the effect** (large before/after score, per-project changes, problems fixed or newly caused),
**3. Save the changes as patch files**. Hand-made edits are under "Show advanced".


- **Commands** (Command pattern, with undo/redo): upgrade a library everywhere, remove a dependency, cut a
  project-to-project edge, change a parent version. Every score is recomputed. A before/after table shows the
  deltas, plus which findings disappear and which (if any) appear.
- **Edits go where the version is written.** If `${log4j.version}` is defined in the parent pom, the upgrade is
  ONE property change in the parent, and it fixes every child. A library that only arrives transitively is pinned
  in `<dependencyManagement>`. Projects already on a newer version are not downgraded.
- **Fix plan:** candidate actions are derived from the findings: one safe upgrade per vulnerable or conflicting
  library (the version keeps its flavour, so guava `-jre` stays `-jre`), and the suggested cut for each loop. Each
  candidate is *simulated*, then ranked by risk removed per unit of effort. Effort = poms touched, +2 for a
  major-version jump, 3 for a structural change.
- **Patches:** `--patches out/` applies the plan step by step (re-planning after each step) and writes one
  unified diff per pom plus `all-fixes.patch`. The text edits keep indentation, comments and line endings, and
  never touch plugin dependencies in `<build>` or profiles. Apply them with `git apply out/all-fixes.patch`.
  Example: sample3 goes from 89 to 8, and re-analysing the patched copy gives exactly 8.

### Dependency Structure Matrix
Row uses column. Rows follow the Tarjan "providers first" order, so a cleanly layered system has every mark below
the diagonal. A loop shows up as a red-framed block with marks above the diagonal; ✕ marks the suggested cut.
Cells are tinted by the risk of the project being used. Click (GUI) or hover (HTML) a cell for details.

### Monte Carlo blast radius
Each project fails with probability score/100 × 0.3; a failure breaks everything that depends on it. 10,000 seeded
trials give the expected number of projects affected, the distribution (histogram) and the most critical projects
(average damage when they fail). This is shown in the GUI tab, the HTML report and `-montecarlo.png`.

### Interactive HTML report
`--out report.html` is ONE self-contained file: no CDN and no network, and it works from disk. Vanilla JavaScript
and SVG give it:
- sortable project table with the own / inherited / criticality breakdown;
- filterable findings (severity, rule, project, text) showing the dependency path;
- a clickable graph (same layout as the app; click = blast radius, wheel = zoom);
- the DSM, the fix plan, the Monte Carlo charts, loops with suggested cuts, the scoring formula, and insights.

Deep links like `report.html#graphs` open a tab directly. A `<noscript>` summary keeps it readable without
JavaScript.

### PDF report
Example: [docs/examples/sample-report.pdf](docs/examples/sample-report.pdf) (the hospital sample).
`--pdf report.pdf` (or `--out report.pdf`, or "Export report..." in the window, where PDF is the default) writes a
printable A4 report for people who will not run the tool: summary with the overall score and counts per severity,
projects with the score breakdown, recommended fixes (simulated), every problem with its fix, the dependency map,
the matrix and the failure simulation chart, policy gates, and page numbers. The PDF is produced by a small
built-in writer (`util/PdfDocument`, written from the PDF specification), so no PDF library is needed: text stays
selectable and searchable, and charts are embedded losslessly at print resolution.

### Any project, folder or .zip
Nothing is tuned to the samples: the rules read standard Maven/Gradle/npm files, so any project works. A `.zip`
can be given instead of a folder (CLI, or "Open folder or zip..." in the window). Only build files are unpacked,
into a temp folder that is removed afterwards. Unsafe paths ("zip slip") and oversized archives are refused.
Build files inside a module's `src/` folder are test fixtures, not projects, and are skipped (`--scan-src` to
include them). When a parent or BOM such as `spring-boot-starter-parent` cannot be read offline, the analyser
reports one LOW "could not be checked" finding per project instead of accusing every dependency;
`--online` or a filled `~/.m2` removes the uncertainty. Real repositories used as a check (not in the tests):
spring-petclinic-microservices (9 projects) and Apache Maven (97 modules after skipping 1,500 fixture poms,
2.5 s). See [docs/TECHNICAL-GUIDE.md](docs/TECHNICAL-GUIDE.md) for the internals.

### Insights (informational, not scored)
`--insights` (and the **Insights** tab) shows **outdated libraries**: the newest stable release is read from
`maven-metadata.xml` (the local repository, the mock repository, or Maven Central with `--online`, refreshed
after 24 h). Pre-releases and SNAPSHOTs are never suggested, the `-jre`/`-android` flavour is kept, and old
date-style versions such as commons-collections `20040616` are not counted as newer than `3.2.2`. Each entry
shows major/minor/patch, how many major versions behind, and how many newer releases exist. Without version
lists nothing is reported (never guessed). It also lists production dependencies whose pom declares a **GPL/AGPL** license (LGPL and "exception"
licenses are fine). If the folder is a **git repository**, it also lists pairs of projects that change together in
at least 3 commits and in at least 50% of the changes of either, without declaring a dependency (hidden coupling).
Commits touching more than 8 projects are ignored as bulk changes.

`package.json` and `build.gradle` are parsed as projects too (ParserFactory): their dependencies are checked by
the same rules, offline.

## Rules

| Rule | Severity |
|---|---|
| Circular dependency (one finding per group of tangled projects, with every loop and the edges to cut) | HIGH for 2 projects, CRITICAL for 3+ |
| Vulnerable library (built-in, verified database; the fix version is on your own branch) | from the CVE's CVSS; +1 level if known exploited (CISA KEV) |
| Version conflict (only projects on an older version are flagged) | MEDIUM |
| Single point of failure: internal project | MEDIUM at 3+ dependents, HIGH at 6+ |
| Single point of failure: external library used by ≥70% of projects | LOW (MEDIUM if vulnerable) |
| Missing version (no `<version>`, undefined `${property}`, or a version range) | MEDIUM (LOW if the parent pom is unavailable) |
| SNAPSHOT dependency | LOW |

Test, provided and system scope dependencies are left out of cycles, blast radius and SPOF. Their vulnerabilities
count ×0.25 (`--test-scope`).

## Scoring

Full explanation with a worked example: [docs/SCORING.md](docs/SCORING.md).

```
own        = 100 * (1 - e^(-Σw / 20))        w = 1/3/7/15 per LOW/MEDIUM/HIGH/CRITICAL finding,
                                              ×0.25 test scope, ×1.5 known exploited, ÷√n if shared by n projects
inherited  = 0.5 * max over internal dependencies d (outside its own loop) of combine(own(d), inherited(d))
base       = combine(own, inherited)          combine(a,b) = 100 - (100-a)(100-b)/100
score      = min(100, base * (1 + 0.3 * blastRadius / (projects - 1)))
level      = LOW < 25 <= MEDIUM < 50 <= HIGH
overall    = 0.5 * max(score) + 0.5 * mean(score weighted by 1 + blastRadius)
```

## Sample inputs

| Folder | Result |
|---|---|
| `samples/sample1-healthy-shop` | score 0, no findings |
| `samples/sample2-circular-banking` | overall 56, two loops (1 CRITICAL, 1 HIGH) with suggested cuts |
| `samples/sample3-vulnerable-hospital` | overall 89, 7 CRITICAL (Log4Shell, Spring4Shell, Text4Shell, H2, commons-collections) |
| `samples/sample4-college-erp` | overall 39, ERP Core is a HIGH single point of failure (6 projects), broken `legacy-fees/pom.xml` skipped with a warning |
| `samples/sample5-transitive-shop` (with `--repo samples/mock-repo`) | overall 85; every risky library arrives transitively (Log4Shell at depth 2, Text4Shell at depth 3, a BOM-managed snakeyaml); exclusions, optional, test scope, nearest-wins and managed versions all at work |
| `samples/mock-repo` | small offline Maven repository for sample5 and the tests (the fictional `legacy-utils` is GPL, to demonstrate `--insights`) |

## Code layout

```
com.cpdra
├── Main                      window or CLI
├── cli        CliOptions, CliRunner (exit codes)
├── model      Version (Maven ordering, BigInteger), VersionRange, Dependency, Project (immutable, Builder), Scope
├── parser     PomParser, EffectiveModelBuilder (parent chain, properties, BOMs), ProjectLoader, ParserFactory
├── resolve    TransitiveResolver, DependencyTreeParser, PomRepository (Local, Remote, Chain), DependencyResolution
├── graph      DependencyGraph, StronglyConnectedComponents (Tarjan), CycleFinder (Johnson), FeedbackArcSet, ProjectMetrics
├── vuln       VulnerabilityDatabase (+ builtin-vulnerabilities.json), OsvClient, ExploitIntel (KEV/EPSS),
│              CombinedVulnerabilitySource, VulnerabilityEntry, AffectedRange, Cvss3
├── risk       RiskRule, AbstractRiskRule, RiskFinding, Severity, AnalysisContext
│   └── rules  Circular, Vulnerable, VersionConflict, SinglePointOfFailure, MissingVersion, Snapshot
├── analysis   RiskAnalyzer, AnalysisListener, WorkspaceLoader, ScoringModel, ProjectScore, RiskReport, Workspace,
│              BaselineComparison, MonteCarloSimulator, Insights
├── export     ReportExporter, Html (interactive, template resource)/Pdf/Csv/Json/Sarif/CycloneDx exporters,
│              ImageRenderer (--render-png)
├── sim        WhatIfCommand + Commands (Command), WhatIfSimulator (undo/redo), PomEdit, FixPlanner, AutoFix,
│              PatchGenerator, SimulationDelta
├── config     AnalysisConfig (immutable, Builder), AppSettings, SuppressionFile, TestScopePolicy
├── policy     Policy (parsed file), PolicyRule (one more Strategy), PolicyGates
├── ai         FindingExplainer (anonymised, cached), AiProvider (Strategy): BuiltInExplainer, ClaudeProvider,
│              OpenAiCompatibleProvider (Gemini, Ollama, Groq...), AiProviders (Factory, auto-detect), AiCredentials
├── util       Json, Xml (safe parser), PdfDocument (PDF writer), Hashing, UnifiedDiff, HttpTransport, ZipInput,
│              RepoDownloader
└── ui         MainWindow, GraphPanel, DsmPanel, MonteCarloPanel, WhatIfPanel, table models, SwingAnalysisListener
    ├── charts DsmModel, DsmRenderer, MonteCarloChart (shared by GUI, PNG)
    └── graph  GraphModel, ForceLayout (Fruchterman-Reingold), GraphRenderer (shared by GUI and PNG), ViewState
```

## Design patterns (OOM)

| Pattern | Where |
|---|---|
| Strategy | `RiskRule`; every rule is interchangeable. Also `VulnerabilitySource`, `PomRepository`, `HttpTransport` (a fake one in tests) |
| Template Method | `AbstractRiskRule.check()` is final (de-duplicates findings); subclasses implement `findRisks()` |
| Factory | `ParserFactory.forFile()`, `ReportExporter.forFile()` / `forFormat()` |
| Singleton | `VulnerabilityDatabase.getInstance()` (built-in data), `AppSettings.getInstance()` (GUI preferences) |
| Observer | `AnalysisListener`; `MainWindow` listens to `RiskAnalyzer` through `SwingAnalysisListener` (Decorator → EDT) |
| Builder | `AnalysisConfig`, `Project`, `RiskFinding` |
| Composite | `ChainRepository` (several repositories as one), `CombinedVulnerabilitySource` (OSV + built-in), `Commands.All` |
| Command | `WhatIfCommand` (BumpLibrary, RemoveDependency, CutEdge, ChangeParentVersion); `WhatIfSimulator` is the invoker with undo/redo stacks |
| Immutable objects | `Version`, `Dependency`, `Project`, `PomModel`, `AnalysisConfig`, `Workspace`, `RiskReport`, `RiskFinding`, `ViewState`; undo is just "go back to the previous workspace" |

## Tests

201 JUnit 5 tests:
- the 21 original test ideas, with expectations adapted where bugs were fixed;
- a regression test per version-1 bug;
- golden tests for the samples;
- graph algorithm tests on 20,000-node chains and rings;
- a parser fuzz test;
- transitive resolution against the mock repository;
- OSV/KEV/EPSS and Maven Central played back from recorded files (**tests never use the network**);
- scoring, suppression and baseline tests, headless rendering, and CLI exit codes;
- the simulator (undo/redo, parent-property bumps, no downgrades), the fix plan, and patches applied to a temp
  copy (the score must drop exactly as simulated; the samples must stay byte-for-byte unchanged);
- layout-preserving pom edits, a diff/apply round trip, DSM, HTML self-containment and escaping, and insights
  (including a throw-away git repository), staleness from recorded metadata;
- real-world layouts: reactor SNAPSHOTs, fixture poms in `src/`, unreadable parents, zip upload and zip slip;
- the policy file (rules, gates, bad input), GitHub links (a fake GitHub), and the AI explanation (a fake API:
  request shape, anonymisation, caching, errors). Tests never need credentials or the network.

Run with `mvn test`, or without Maven:

```sh
JUNIT_JAR=path/to/junit-platform-console-standalone-1.10.2.jar sh run-tests.sh
```

## Diagrams

UML and architecture diagrams are PlantUML sources in [docs/diagrams/src](docs/diagrams/src). Rendered PNGs are in
`docs/diagrams/`, and the version-1 originals are in `docs/diagrams/original/`. Diagrams included:
- use cases;
- class diagrams (model/parser/graph, and risk/analysis/sim/export);
- sequence, activity and state diagrams;
- layered architecture;
- DFD levels 0 and 1.

Re-render them with:

```sh
java -jar plantuml.jar -tpng -o .. docs/diagrams/src/*.puml
```

## GUI tabs

Every tab starts with a blue "What you see / What to do" box, every tab name and button has a tooltip, and after
each analysis the top bar says in one sentence how bad things are and what to do first.

| Tab | What it shows |
|---|---|
| Start here | a plain-English introduction, a 3-step how-to, and a one-click example |
| Projects | scores with the own/inherited/criticality breakdown, and the selected project's details |
| Dependency map | force-directed graph; click = blast radius, double-click = animated ripple |
| All problems | every finding, with "Explain" and "AI settings..." |
| Matrix | dependency structure matrix (DSM) with a "How to read this grid" guide; point at a cell to read it in words |
| Failure simulation | Monte Carlo histogram and the most critical projects |
| Fix it | three steps: find the best fixes, see the effect (before/after), save the changes as patch files; undo/redo |
| Extra checks | policy gate results, outdated libraries, GPL/AGPL licenses, hidden git change coupling |
| Warnings | skipped files, unresolved libraries, network fallbacks |
