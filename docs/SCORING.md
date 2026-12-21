# How the risk score is calculated

Every project gets a score from 0 to 100, built from three parts. Each part is shown separately in the GUI
(project details, graph tooltips), the CLI, and the CSV, JSON and HTML reports:

```
score = (own risk  ⊕  inherited risk)  ×  criticality
```

All constants are in `AnalysisConfig` (immutable, Builder) and can be changed there.

## 1. Own risk: the project's own findings

Each finding has a weight:

| Severity | Weight |
|---|---|
| LOW | 1 |
| MEDIUM | 3 |
| HIGH | 7 |
| CRITICAL | 15 |

The weight is adjusted:
- **×0.25** if the finding is only in test, provided or system scope (`--test-scope downweight`, the default);
- **×1.5** if the vulnerability is *known exploited* (CISA KEV). Its severity was already raised one level;
- **÷√n** if one finding is charged to *n* projects (a loop of 3 projects: each gets 15/√3 ≈ 8.7). The group shares the
  blame, but each project still carries a real part.

The weights are added up and passed through a **saturating curve**:

```
own = 100 × (1 − e^(−Σw / K))        K = 20
```

| Σw | own |
|---|---|
| 15 (one CRITICAL) | 53 |
| 45 (three CRITICAL) | 89 |
| 75 (five CRITICAL) | 98 |

Version 1 added fixed points and capped them at 100, so 3 and 5 criticals scored the same. Here every extra problem
still counts, but no single project can go above 100.

## 2. Inherited risk: risk that flows in from dependencies

A project that depends on a toxic module is not "clean", even with no findings of its own:

```
inherited(p) = decay × max over internal dependencies d of  combine(own(d), inherited(d))      decay = 0.5
combine(a, b) = 100 − (100 − a)(100 − b) / 100          ("probabilistic OR": two 50% risks make 75%)
```

- Risk halves with every hop: one hop away gives 50%, two hops 25%, and so on.
- The **worst** dependency counts (`max`), not the sum, so having many healthy dependencies doesn't add risk.
- It is computed over the **condensation** of the graph (each loop collapsed into one node), providers first, so it
  takes one pass and always ends. Projects in the same loop don't inherit from each other: the loop finding already
  charges them, and inheriting around a loop would let risk feed back on itself.
- External libraries reach the score through their findings (direct and transitive), not through propagation.
  Internal projects are not expanded by the transitive resolver, so nothing is counted twice.

## 3. Criticality: how much breaks if it breaks

```
base  = combine(own, inherited)
score = min(100, base × (1 + 0.3 × blastRadius / (projects − 1)))
```

`blastRadius` is the number of projects that depend on this one, directly or indirectly. It is found by BFS over
production-scope edges. A shared core module with problems matters more than a leaf application with the same problems.

## Levels

| Score | Level |
|---|---|
| 0–24 | LOW |
| 25–49 | MEDIUM |
| 50–100 | HIGH |

## Overall score

```
overall = 0.5 × max(score) + 0.5 × weighted mean(score)      weight of a project = 1 + blastRadius
```

Version 1 used the plain mean, so one disaster among twenty clean projects scored about 5. The max term makes sure
the worst project is always visible. The weighted mean still rewards a mostly healthy workspace.

## Worked example: `samples/sample2-circular-banking`

Findings: Accounts → Payments → Notifications → Accounts is a CRITICAL loop; Loans ⇄ Credit Score is a HIGH loop;
Accounts, Payments and Notifications are each a MEDIUM single point of failure; Loans uses a LOW SNAPSHOT.

| Project | Σw | own | inherited | base | blast | score |
|---|---|---|---|---|---|---|
| Accounts | 15/√3 + 3 = 11.66 | 44.2 | 0 (its only dependency is in its own loop) | 44.2 | 4 | 44.2 × (1 + 0.3 × 4/4) = **57** |
| Loans | 7/√2 + 1 = 5.95 | 25.7 | 0.5 × 44.2 = 22.1 (from Accounts) | 42.1 | 1 | 42.1 × 1.075 = **45** |
| Credit Score | 7/√2 = 4.95 | 21.9 | 22.1 (via Loans' loop → Accounts) | 39.2 | 1 | **42** |

Overall: max = 57. Weighted mean = (3 × 57 × 5 + 45 × 2 + 42 × 2) / 19 = 54.2. Overall = 0.5 × 57 + 0.5 × 54.2 = **56**.

## Monte Carlo blast radius (expected impact)

The deterministic blast radius asks: "if this project breaks, how many others are affected?" The Monte Carlo view
asks a probabilistic question: "given how risky every project is, how many projects do we *expect* to be hit?"

- Each project fails on its own with probability `p = score/100 × 0.3`. The cap 0.3 is `maxFailureProbability`.
- A failure spreads to every dependent project.
- Over N runs (default 10,000, seeded, so the result is repeatable) we count the affected projects.
- The output is the distribution, the expected number of affected projects, and per project how often it was the
  *cause* of an impact ("most critical project" ranking).
