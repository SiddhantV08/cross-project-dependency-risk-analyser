# Cross-Project Dependency Risk Analyser, version 2

A Java 17 Swing desktop app (and headless CLI) that scans a folder of Maven projects, builds the dependency graph
between them, and finds the risks: circular dependencies, vulnerable libraries, version conflicts, single points of
failure, missing versions and SNAPSHOT dependencies. Each project gets a 0-100 risk score that also accounts for
the risk it **inherits** from the projects it depends on.

Version 2 rebuilds the original course project (`../dependency-risk-analyser/`). It fixes its bugs and adds real
analysis. Every behavioural difference is listed in [CHANGES.md](CHANGES.md).

> This README is filled in phase by phase. Phase 1 (correctness and foundations) is done.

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
  --ignore-file <file>     suppressions (default <folder>/.cpdra-ignore)
  --repo <dir>             extra local Maven repository; --no-m2 to skip ~/.m2/repository
  --max-depth <n>          folder scan depth (default 12, with a warning when it cuts)
  --test-scope include|downweight|exclude
  --trials <n> --seed <n>  Monte Carlo blast radius (0 = off)
  --help
```

Exit codes: **0** ok, **1** findings at or above `--fail-on`, **2** usage or I/O error.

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

## Code layout

```
com.cpdra
├── Main                      window or CLI
├── cli        CliOptions, CliRunner (exit codes)
├── model      Version (Maven ordering, BigInteger), VersionRange, Dependency, Project (immutable, Builder), Scope
├── parser     PomParser, EffectiveModelBuilder (parent chain, properties, BOMs), ProjectLoader, ParserFactory
├── resolve    PomRepository, LocalRepository, DependencyResolution
├── graph      DependencyGraph, StronglyConnectedComponents (Tarjan), CycleFinder (Johnson), FeedbackArcSet, ProjectMetrics
├── vuln       VulnerabilityDatabase (+ builtin-vulnerabilities.json), VulnerabilityEntry, AffectedRange, Cvss3
├── risk       RiskRule, AbstractRiskRule, RiskFinding, Severity, AnalysisContext
│   └── rules  Circular, Vulnerable, VersionConflict, SinglePointOfFailure, MissingVersion, Snapshot
├── analysis   RiskAnalyzer, AnalysisListener, ScoringModel, ProjectScore, RiskReport, Workspace, MonteCarloSimulator
├── export     ReportExporter, Html/Csv/Json/Sarif/CycloneDx exporters
├── config     AnalysisConfig (immutable, Builder), AppSettings, SuppressionFile, TestScopePolicy
├── util       Json, Xml (safe parser), Hashing, UnifiedDiff, HttpTransport
└── ui         MainWindow, GraphPanel, table models, SwingAnalysisListener
```

## Design patterns (OOM)

| Pattern | Where |
|---|---|
| Strategy | `RiskRule`; every rule is interchangeable |
| Template Method | `AbstractRiskRule.check()` is final (de-duplicates findings); subclasses implement `findRisks()` |
| Factory | `ParserFactory.forFile()`, `ReportExporter.forFile()` / `forFormat()` |
| Singleton | `VulnerabilityDatabase.getInstance()` (built-in data), `AppSettings.getInstance()` (GUI preferences) |
| Observer | `AnalysisListener`; `MainWindow` listens to `RiskAnalyzer` through `SwingAnalysisListener` (Decorator → EDT) |
| Builder | `AnalysisConfig`, `Project`, `RiskFinding` |
| Immutable objects | `Version`, `Dependency`, `Project`, `AnalysisConfig`, `Workspace`, `RiskFinding` |

## Tests

113 JUnit 5 tests: the 21 original test ideas (expectations adapted where bugs were fixed), a regression test per
version-1 bug, golden tests for the four samples, graph algorithm tests (20,000-node chains and rings), a parser fuzz test, and CLI exit
code and report-format tests. Run with `mvn test`, or without Maven:

```sh
JUNIT_JAR=path/to/junit-platform-console-standalone-1.10.2.jar sh run-tests.sh
```
