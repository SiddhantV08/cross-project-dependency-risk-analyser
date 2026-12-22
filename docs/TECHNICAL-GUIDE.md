# Technical guide

How the analyser works inside: the tech stack, architecture, data flow, algorithms, scoring maths, design
patterns, security and testing. For a non-technical introduction (what it is for and how to use it), read
[BEGINNERS-GUIDE.md](BEGINNERS-GUIDE.md) first.

---

## 0. Tech stack (and why it is this small)

| Layer | Choice | Why |
|---|---|---|
| Language | **Java 17** (records, sealed interfaces, switch expressions, text blocks) | course requirement; modern Java keeps the model code short |
| GUI | **Swing** + Java2D | ships with the JDK; the same renderers draw the GUI and the headless PNGs |
| XML | JDK DOM parser, hardened (no DTDs/external entities) | Maven poms are XML; no library needed |
| HTTP | `java.net.http.HttpClient` | Maven Central, OSV.dev, CISA KEV, EPSS, GitHub, AI services |
| JSON | own ~200-line reader/writer (`util.Json`) | the only JSON needs are reports and API bodies; avoids Jackson/Gson |
| Tests | **JUnit 5** (the only dependency, test scope) | 201 tests; fakes for every network call |
| Build | Maven `pom.xml`, *and* a javac-only `run.sh`/`run.bat` | runs on any machine with a JDK |
| CI | GitHub Actions (`.github/workflows/ci.yml`) | tests + scanning the samples with the tool itself |
| Report | one self-contained HTML file: vanilla JS + SVG | opens offline, no CDN |

No framework, no database, no server. Each external service is optional and sits behind one interface
(`HttpTransport`), so tests swap it for a fake.

## 1. Architecture

```
            ┌──────────────── ui (Swing) ────────────────┐     ┌──────── cli ────────┐
            │ MainWindow, panels, UiHelp, charts, graph  │     │ CliOptions/CliRunner │
            └──────────────────────┬─────────────────────┘     └──────────┬───────────┘
                                   │ Observer (AnalysisListener)          │
            ┌──────────────────────▼──────────────────────────────────────▼───────────┐
            │ analysis: RiskAnalyzer ─ WorkspaceLoader ─ ScoringModel ─ MonteCarlo     │
            │ sim: WhatIfSimulator (Command), FixPlanner, AutoFix, PatchGenerator      │
            │ policy: Policy, PolicyRule, PolicyGates     ai: FindingExplainer         │
            ├─────────────────┬──────────────────┬───────────────────┬────────────────┤
            │ risk(+rules)    │ graph            │ vuln              │ export         │
            │ Strategy rules  │ Tarjan, Johnson, │ built-in DB, OSV, │ HTML/CSV/JSON/ │
            │ Template Method │ FAS, metrics     │ KEV, EPSS         │ SARIF/SBOM/PNG │
            ├─────────────────┴──────────────────┴───────────────────┴────────────────┤
            │ parser (pom → effective model)    resolve (transitive, repositories)     │
            ├──────────────────────────────────────────────────────────────────────────┤
            │ model (immutable: Version, Dependency, Project)  config  util (Json, Xml,│
            │ HttpTransport, ZipInput, RepoDownloader, UnifiedDiff, Hashing)            │
            └──────────────────────────────────────────────────────────────────────────┘
```

Dependencies point **downwards only**: the model knows nothing about the analysis, and the analysis knows
nothing about Swing. That is why the same engine drives the GUI, the CLI, the HTML report and the tests. The
rendered UML diagrams (class, sequence, activity, state, DFD) are in [diagrams/](diagrams/).

The core is a **pure function**: `RiskAnalyzer.analyze(Workspace) -> RiskReport`. All I/O (reading files,
downloads) happens before it, in `WorkspaceLoader`. Because both objects are immutable, the what-if simulator can
call it again on an edited copy, and undo is simply "keep the previous workspace".

## 2. Maven and pom.xml (the input)

**Maven** is the standard build tool for Java. Every Maven project has a `pom.xml` file ("Project Object Model")
that says who the project is and what it needs:

```xml
<project>
  <groupId>org.medicare</groupId>          <!-- organisation -->
  <artifactId>patient-service</artifactId> <!-- project name -->
  <version>1.0.0</version>
  <dependencies>
    <dependency>
      <groupId>org.apache.logging.log4j</groupId>
      <artifactId>log4j-core</artifactId>
      <version>2.14.1</version>            <!-- the vulnerable one -->
    </dependency>
  </dependencies>
</project>
```

`groupId:artifactId` is the unique name of a project or library; this app calls it the **key**. Real poms are more
complicated than this, and the parser handles all of the following:

- **Properties**: `<version>${log4j.version}</version>`, where the value is defined elsewhere.
- **Parent poms**: a child inherits properties and settings from a parent pom, which can have its own parent.
- **dependencyManagement**: the parent says "whoever uses log4j, use 2.17.2", and children leave the version out.
- **BOMs** (`scope=import`): a whole list of managed versions imported from another pom (Spring Boot does this).
- **Scopes**: `test` dependencies are only used by tests, so they are not shipped and count for less.
- **Transitive dependencies**: you use A, A uses B, so you also ship B. Log4Shell usually arrived this way.

## 3. The pipeline (what happens when you press "Analyse")

```
folder/zip/GitHub link ──► 1. find build files ──► 2. parse XML ──► 3. resolve versions (parents, properties, BOMs)
          ──► 4. resolve transitive dependencies ──► 5. build the graph ──► 6. run the risk rules
          ──► 7. score projects ──► 8. simulate fixes / Monte Carlo ──► 9. show (GUI) or export (HTML, JSON...)
```

| Step | Package | What it does |
|---|---|---|
| 1 | `parser` (ProjectLoader) | walks the folder and finds `pom.xml`, `build.gradle` and `package.json`; skips `target/`, `.git/` and `src/` fixtures |
| 2 | `parser` (PomParser) | reads the XML with the JDK's built-in DOM parser, with external entities disabled (blocks XXE attacks). A broken file becomes a warning and never crashes the app |
| 3 | `parser` (EffectiveModelBuilder) | computes the "effective" pom the way Maven does: walks the parent chain, fills in `${properties}`, applies managed versions and BOMs |
| 4 | `resolve` | reads library poms from `~/.m2`, the bundled mock repository, or Maven Central (`--online`), using Maven's rules: nearest version wins, exclusions, optional, scope propagation |
| 5 | `graph` | nodes = projects and libraries, edges = "uses" |
| 6 | `risk.rules`, `policy` | six built-in rules plus the policy-file rules, each a separate Strategy class |
| 7 | `analysis` (ScoringModel) | the score formula (section 5) |
| 8 | `sim`, `analysis` | what-if simulator, fix plan, Monte Carlo |
| 9 | `ui`, `export` | Swing window; HTML, CSV, JSON, SARIF and SBOM files |

## 4. The algorithms (computer-science part)

| Algorithm | Used for | Idea in one line |
|---|---|---|
| **Tarjan's SCC** | finding circular dependencies | one depth-first pass groups nodes that can all reach each other (a "strongly connected component" = a tangle of loops) |
| **Johnson's algorithm** | listing every loop inside a tangle | enumerates each elementary cycle exactly once (capped at 200) |
| **Greedy feedback-arc-set** | "which dependency should I cut?" | repeatedly removes the edge that breaks the most loops, preferring edges into rarely-used projects |
| **BFS** (breadth-first search) | blast radius | walks the dependents level by level: "if X breaks, who is hit?" |
| **Topological order / condensation** | dependency depth, matrix order | after shrinking each tangle to a single node the graph has no loops, so it can be ordered |
| **Fruchterman-Reingold** | drawing the graph | physics simulation: nodes repel, edges pull like springs, and it settles into a readable picture |
| **Monte Carlo simulation** | probabilistic blast radius | 10,000 random "what if these projects fail" trials; average how many projects go down |
| **LCS diff** | patch files | longest common subsequence between the old and new pom gives the `-`/`+` lines of a unified diff |
| **Maven version ordering** | "is 2.16.0 older than 2.17.1?" | `1.0-alpha < 1.0-beta < 1.0-rc < 1.0-SNAPSHOT < 1.0 < 1.0-sp`; numbers use BigInteger so huge ones never crash |

Each algorithm is written iteratively (an explicit stack instead of recursion), so a graph with 20,000 nodes cannot
cause a StackOverflowError. The tests check this.

## 5. The score (maths part)

Full details are in [SCORING.md](SCORING.md). In short:

1. **Own risk**: each finding has a weight (LOW 1, MEDIUM 3, HIGH 7, CRITICAL 15), reduced ×0.25 for test-only
   libraries and raised ×1.5 if the CVE is *known to be exploited* (CISA KEV list). The weights are summed and
   passed through a **saturating curve**, `100 · (1 − e^(−sum/20))`. That way 5 criticals score higher than 3,
   but the score never passes 100.
2. **Inherited risk**: if you depend on a risky project, half of its risk is passed to you. This is the
   "cross-project" part: a clean-looking project that uses a toxic module is not clean.
3. **Criticality**: projects that many others depend on get a boost, because their failure spreads.
4. **Overall score**: 50 % worst project + 50 % weighted average, so one disaster among 20 clean projects still
   shows up.

## 6. Vulnerability data

- **Offline (default)**: a built-in JSON database of 16 well-known CVEs. Each entry was checked against OSV.dev,
  with exact affected version ranges, for example Log4Shell = `[2.0-beta9, 2.15.0)` plus backport branches.
- **Online (`--online`)**:
  - **OSV.dev**, Google's free open vulnerability database, with every known Maven CVE.
  - **CISA KEV**, the US government's list of vulnerabilities *actually being exploited*.
  - **EPSS**, the probability that a vulnerability gets exploited in the next 30 days.
  - All three are cached in `~/.cpdra/cache`. If the network fails the app says so and continues offline.

## 7. Software-engineering / OOM part (design patterns)

| Pattern | Where | Why |
|---|---|---|
| **Strategy** | `RiskRule`, with one class per rule | add a rule without touching the others |
| **Template Method** | `AbstractRiskRule.check()` fixes the steps; subclasses fill in `findRisks()` | the common steps (filtering, suppression) live in one place |
| **Factory** | `ParserFactory` picks a pom/gradle/npm parser; `ReportExporter.forFile()` picks HTML/CSV/JSON... from the file name | callers don't need to know the concrete classes |
| **Singleton** | `VulnerabilityDatabase`, `AppSettings` (GUI preferences) | one shared instance |
| **Observer** | `AnalysisListener`; the window listens to the analyser | the analyser doesn't know about the GUI |
| **Builder** | `AnalysisConfig`, `RiskFinding`, `Project` | immutable objects with many optional fields |
| **Command** | what-if edits (`WhatIfCommand`) with undo/redo | each edit is an object that can be replayed or undone |
| **Composite** | `ChainRepository` (several repositories act as one), `Commands.All` | treat a group like a single item |
| **Decorator** | `SwingAnalysisListener` moves callbacks onto the GUI thread | thread safety in one place |
| **Strategy (again)** | `PolicyRule` is built from the policy file and runs like any built-in rule; `HttpTransport` is swapped for fakes in tests | new behaviour without touching the engine |

**Immutability**: configuration, findings and projects never change after they are created. The simulator
therefore makes edited *copies*, which is what makes undo/redo and background threads safe.

**Threads**: Swing requires GUI changes on one thread (the EDT). Long work (analysis, layout, fix plan) runs in
`SwingWorker` background threads, and results are handed back to the EDT.

## 8. Security inside the tool itself

The input is untrusted (someone else's zip or repo), so the tool defends itself:

- **XML**: DTDs and external entities are disabled (XXE), and DOCTYPE bombs are refused.
- **Paths**: coordinates like `../../etc` are rejected before they are used as file paths.
- **Zips**: "zip slip" entries are refused, size and entry count are capped, and only build files are unpacked.
- **Patches**: the tool *never* edits your poms. It writes `.patch` files that you review and apply yourself.
- **HTML report**: every name is escaped, and the embedded JSON cannot close its `<script>` tag.
- **Links**: only https GitHub/zip links; user:password URLs and `..` sub-paths are refused; downloads are capped at
  500 MB; `GITHUB_TOKEN` is only ever sent to api.github.com.
- **AI**: credentials come from the environment or the `ant` sign-in and are never stored; project names are
  anonymised (whole-word matching) before anything leaves the machine; the GUI shows the exact text first.

## 9. Output formats

| Format | For whom |
|---|---|
| GUI (Swing) | interactive exploration: graph, matrix, simulator |
| HTML | a single file that works offline and can be shared with a teacher or a team |
| CSV | Excel |
| JSON | other programs; also the baseline for "what changed since last scan" |
| **SARIF** | the standard format GitHub code scanning reads, so findings show up in pull requests |
| **CycloneDX SBOM** | "Software Bill of Materials", the industry-standard list of everything you ship |
| exit codes 0/1/2 | CI pipelines: `--fail-on HIGH` fails the build when a HIGH finding appears |

## 9a. Newer features, technically

**Policy file** (`policy` package). `Policy.parse` turns `.cpdra-policy.json` into an immutable object; bad
entries become warnings, never exceptions. Its rules run as one more Strategy (`PolicyRule`) inside the same
Template Method, so they are scored, suppressible and exported for free. It reuses the license and staleness code
from `Insights` (refactored to work from graph + repository, so it can run *during* the analysis). Gates are
evaluated after scoring (`PolicyGates`) and attached to the immutable report; the CLI turns a failed gate into
exit code 1.

**GitHub links** (`util.RepoDownloader`). The link is parsed into a `Target` (owner/repo/ref/sub-folder),
downloaded as GitHub's zipball through `api.github.com` (no git needed), streamed to disk with a size cap, then
unpacked by `ZipInput`, which writes **only build files**. That is safer and faster than cloning, because source
code is never written to disk. Sub-folder links resolve inside the single top folder GitHub puts in its archives.

**Staleness** (`resolve.MavenMetadata`, `Insights.staleness`). `maven-metadata.xml` lists every published version
of a library; `PomRepository.availableVersions` reads it from local repositories or Maven Central (24 h cache).
The newest *comparable* stable version is chosen: same flavour (`-jre` stays `-jre`), no pre-releases, and no
date-style versions like `20040616`, which Maven ordering would otherwise rank above `3.2.2`.

**Explain a finding** (`ai` package). `FindingExplainer` builds the anonymised prompt and caches answers; *who*
answers is an `AiProvider` (Strategy), chosen by `AiProviders` (Factory):
- `BuiltInExplainer`: no AI at all. Rule-specific text filled with the finding's facts, so the feature works for
  every user, offline, with no account.
- `OpenAiCompatibleProvider`: one class for every service that speaks the common "chat completions" format.
  Google Gemini (free key), a local Ollama (no key, nothing leaves the machine), Groq or OpenRouter only differ in
  URL, key and model.
- `ClaudeProvider`: the Claude Messages API (`claude-opus-5-5`, effort `medium`, server-side refusal fallback).
  Only `text` blocks are read, and `stop_reason` (`refusal`, `max_tokens`) is checked.

"Auto" takes the first that is set up: Claude credentials, then `GEMINI_API_KEY`, then `CPDRA_AI_URL`, then a
running Ollama (probed at `localhost:11434/api/tags`), then built-in. HTTP errors become readable messages (401 →
key help, 429 → free limit, 404 → unknown model), and the GUI falls back to the built-in text on any failure.
Why no shared key ships with the app: a key inside a public program can be copied by anyone, and the free tiers
are rate-limited per key. Free *keyless* public AI services were tried and rejected: during testing, one replied
at most once every 45 seconds per network and its chat endpoint was broken.

**PDF report** (`util.PdfDocument`, `export.PdfExporter`). A ~300-line PDF 1.4 writer written from the
specification: a catalog, a page tree, the 14 standard fonts (Helvetica, so no font embedding is needed), one
Flate-compressed content stream per page and lossless RGB image XObjects, with an exact cross-reference table
(byte offsets). Text is wrapped with the Adobe Helvetica glyph widths. `PdfExporter` lays out the report with a
cursor that starts a new page when a block does not fit, repeats table headers on every page, keeps headings with
their first lines, and adds "page x of y" footers at the end. Charts reuse the same Java2D renderers as the window,
drawn at 2x for print. A test parses the cross-reference table and checks every offset, and inflates the page
streams to check the content.

**Beginner-friendly UI** (`ui.UiHelp`). A "Start here" tab, a "What you see / What to do" banner on every tab,
tooltips, and a one-sentence verdict after each analysis. All help texts live in one class. The "Fix it" tab is a
guided three-step flow (find, see the effect, save) with the hand-made edits folded away; the matrix has a "how to
read this grid" panel with an example sentence generated from the loaded projects; the failure simulation states
its result in a sentence ("Protect X first"). The window uses the native look of the operating system with fonts
of at least 13 pt.

**Real-world hardening** (found by running real repositories, each with a regression test): build files inside a
module's `src/` are test fixtures and are skipped; SNAPSHOT dependencies between modules of the same reactor
build are normal and no longer flagged; when a parent/BOM can't be read offline, one LOW "unverifiable" finding
per project replaces dozens of false "missing version" findings.

## 9b. Testing strategy

| Kind | Examples |
|---|---|
| Regression | one test per version-1 bug (long numeric versions, inherited properties, missed cycles, wrong CVE ranges) and per real-world issue |
| Golden | the exact scores and findings of the 5 sample systems are locked in |
| Property / fuzz | 200 random diffs must round-trip; random garbage poms must never throw out of the loader |
| Scale | Tarjan and Johnson on 20,000-node chains and rings (proves the iterative versions) |
| Integration | patches are applied to a temp copy and re-analysed: the score must equal the simulated one |
| Fakes, never network | recorded OSV/KEV/EPSS/Maven Central files, a fake GitHub, a fake Claude API |
| Headless UI | charts and graph rendered to PNG; HTML checked for self-containment and script injection |

Run: `mvn test`, or `sh run-tests.sh` without Maven. CI runs both paths on every push.

## 9c. Performance (measured on a laptop)

| Input | Projects | Time |
|---|---|---|
| sample systems | 4–10 | well under 1 s (incl. 10,000 Monte Carlo trials) |
| spring-petclinic-microservices (GitHub link, incl. download) | 9 | ~3 s |
| Apache Maven repository (1,600 pom files) | 97 | 2.5 s |

## 9d. How to extend it

- **A new rule:** extend `AbstractRiskRule`, implement `findRisks(context, results)`, and register it in
  `RiskAnalyzer.withDefaultRules`. Scoring, suppressions, every export and the fix planner pick it up automatically.
- **A new ecosystem:** implement a parser and add it to `ParserFactory` (`package.json` and `build.gradle` are
  examples).
- **A new report format:** implement `ReportExporter` and add it to `forFile`/`forFormat`.
- **A new vulnerability source:** implement `VulnerabilitySource` and combine it with `CombinedVulnerabilitySource`.

## 10. Why there is no machine-learning model (and where one *could* fit)

The question "can we train a model so it works on any project?" comes up often. The short answer is that it
already works on any project, and a model would make it *worse* at its core job:

- **Nothing is learned from the samples.** The samples are demo inputs. The rules read the standard Maven file
  format, which is the same for every project in the world. Proof: it was run on two real repositories it had
  never seen, spring-petclinic-microservices (9 projects) and Apache Maven (97 modules, 1,600 pom files,
  2.5 seconds). Running them found real-world gaps: fixture poms in `src/`, reactor SNAPSHOTs, and unreadable
  parent poms. Those were fixed in code, and every fix has a test.
- **The questions have exact answers.** "Is log4j 2.14.1 inside the Log4Shell range?" and "Is there a loop
  A → B → A?" are facts. A parser and a graph algorithm answer them 100 % correctly and can explain why (the
  dependency path, the CVE). A trained model would only *guess* them with some error rate.
- **There is no training data.** Supervised learning needs thousands of projects labelled "risky / safe" by
  experts. No such dataset exists for this.

Places where ML *would* make sense, as future work:

1. **Predicting exploitation.** This is EPSS, which the app already uses with `--online`: it is a machine-learning
   model run by FIRST.org that estimates how likely each CVE is to be exploited. Using a model trained on real
   global attack data is better than training a weak one locally.
2. **Learning the score weights.** If a company records which projects actually had incidents, a logistic
   regression could tune the weights 1/3/7/15. The formula stays explainable, and only the numbers are learned.
3. **Reading free text.** A language model could summarise long CVE descriptions or suggest a fix when no fixed
   version exists.

## 11. Glossary

| Term | Meaning |
|---|---|
| CVE | public ID for one vulnerability, e.g. CVE-2021-44228 (Log4Shell) |
| CVSS | severity score of a CVE, 0–10 |
| Transitive dependency | a dependency of a dependency |
| Blast radius | how many projects break if this one breaks |
| SCC | strongly connected component: a group of nodes that can all reach each other (a tangle of loops) |
| Fan-in / fan-out | how many use me / how many I use |
| Instability (Martin) | fan-out / (fan-in + fan-out): 0 = stable foundation, 1 = easy to change |
| SNAPSHOT | an unfinished Maven version that can change at any time |
| Reactor | a multi-module Maven build: modules built together in one run |
| BOM | "bill of materials" pom: just a list of recommended versions |
| Staleness | how far behind the newest release a library is |
| DSM | dependency structure matrix: a grid of who-uses-whom, where loops appear as blocks |
| EDT | Swing's event dispatch thread, the only thread allowed to touch the GUI |
