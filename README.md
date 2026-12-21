# Cross-Project Dependency Risk Analyser, version 2

A Java 17 Swing desktop app (and headless CLI) that scans a folder of Maven projects, builds the dependency graph
between them, and finds the risks: circular dependencies, vulnerable libraries, version conflicts, single points of
failure, missing versions and SNAPSHOT dependencies. Each project gets a 0-100 risk score that also accounts for
the risk it **inherits** from the projects it depends on.

Version 2 rebuilds the original course project (`../dependency-risk-analyser/`). It fixes its bugs and adds real
analysis. Every behavioural difference is listed in [CHANGES.md](CHANGES.md).

> This README is filled in phase by phase. Phase 1 (correctness and foundations) and Phase 2 (real analysis) are done.

## Run

Needs a JDK 17 or newer. No other dependencies.

```sh
sh run.sh                                                 # window (Linux/macOS/Git Bash)
run.bat                                                   # window (Windows)
sh run.sh --cli samples/sample3-vulnerable-hospital       # report in the terminal
mvn test                                                  # tests (JUnit 5)
```

`run.sh` / `run.bat` compile with plain `javac` into `build/classes`; Maven is not needed to run the app.

### Command line

```
java -cp build/classes com.cpdra.Main --cli <folder> [options]

  --out <file>             report; format from the extension: .html .csv .json .sarif .cdx.json
  --html/--csv/--json/--sarif/--sbom <file>
  --fail-on <severity>     exit 1 if any finding is LOW|MEDIUM|HIGH|CRITICAL or worse
  --baseline <old.json>    compare with an earlier --json report: new / resolved / unchanged findings
  --fail-on-new            with --baseline: exit 1 only for NEW findings (at --fail-on level, default LOW)
  --ignore-file <file>     suppressions (default <folder>/.cpdra-ignore)
  --render-png <file.png>  draw the dependency graph (+ <file>-libraries.png) without a screen
  --online                 OSV.dev, CISA KEV, EPSS and Maven Central (cached in ~/.cpdra/cache)
  --repo <dir>             extra local Maven repository; --no-m2 to skip ~/.m2/repository
  --no-transitive          direct dependencies only
  --tree-file <file>       use `mvn dependency:tree` output instead of resolving
  --max-depth <n>          folder scan depth (default 12, with a warning when it cuts)
  --test-scope include|downweight|exclude
  --trials <n> --seed <n>  Monte Carlo blast radius (0 = off)
  --help
```

Exit codes: **0** ok, **1** findings at or above `--fail-on`, **2** usage or I/O error.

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

### Graph view (GUI)
- Force-directed layout (Fruchterman-Reingold, on a background thread; separate groups are packed side by side).
- Wheel = zoom, drag background = pan, drag node = move it.
- **Click a node:** orange = projects that break if it breaks; blue = what it relies on.
- **Double-click / "Animate blast radius":** watch the failure spread hop by hop.
- Search box, severity filter, libraries on/off, tooltips with the score breakdown and metrics, loop edges in red.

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
| `samples/mock-repo` | small offline Maven repository for sample5 and the tests |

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
│              BaselineComparison, MonteCarloSimulator
├── export     ReportExporter, Html/Csv/Json/Sarif/CycloneDx exporters, ImageRenderer (--render-png)
├── config     AnalysisConfig (immutable, Builder), AppSettings, SuppressionFile, TestScopePolicy
├── util       Json, Xml (safe parser), Hashing, UnifiedDiff, HttpTransport
└── ui         MainWindow, GraphPanel, table models, SwingAnalysisListener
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
| Composite | `ChainRepository` (several repositories as one), `CombinedVulnerabilitySource` (OSV + built-in) |
| Immutable objects | `Version`, `Dependency`, `Project`, `AnalysisConfig`, `Workspace`, `RiskFinding`, `ViewState` |

## Tests

141 JUnit 5 tests:
- the 21 original test ideas, with expectations adapted where bugs were fixed;
- a regression test per version-1 bug;
- golden tests for the samples;
- graph algorithm tests on 20,000-node chains and rings;
- a parser fuzz test;
- transitive resolution against the mock repository;
- OSV/KEV/EPSS and Maven Central played back from recorded files (**tests never use the network**);
- scoring, suppression and baseline tests, headless rendering, and CLI exit codes.

Run with `mvn test`, or without Maven:

```sh
JUNIT_JAR=path/to/junit-platform-console-standalone-1.10.2.jar sh run-tests.sh
```
