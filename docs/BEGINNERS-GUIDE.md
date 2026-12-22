# Beginner's guide: what this project is, why it exists, and how to use it

No experience needed. If a word is new, check the small dictionary at the end.
For the technical side (algorithms, architecture, design patterns), read [TECHNICAL-GUIDE.md](TECHNICAL-GUIDE.md).

---

## 1. The problem, explained with a building

Imagine a city where buildings rest on each other: the hospital stands partly on the bank, the bank on the
power station, and all of them on concrete delivered by one supplier. Now the supplier announces that one batch of
concrete was faulty. Which buildings are in danger? You can't tell by looking at one building. You need the map
of who rests on whom.

Software works exactly like that:
- A company's system is made of many **projects**, for example "billing", "patients", "reports".
- The projects **use each other**: "reports" needs "patients" to work.
- Each project also uses **libraries**: ready-made code written by other people, such as a library for writing
  log files. A typical project uses dozens of them, and those libraries use other libraries in turn.

When one piece has a problem, everything that uses it has the problem too. The most famous example is
**Log4Shell** (December 2021): a security hole in a small, very popular logging library let attackers take over
servers. Thousands of companies didn't even know they used that library, because it came in *through* other
libraries.

**This app draws the map and finds the dangerous spots before something goes wrong.**

## 2. What the app does, in one picture

```
 your projects  ──►  read every     ──►  draw the map of   ──►  find the      ──►  score each   ──►  suggest and
 (folder, zip,       pom.xml file        who uses whom          problems           project 0-100     test fixes
  GitHub link)
```

1. **Reads** the description file of every project (for Java projects it is called `pom.xml`). That file lists what
   the project needs.
2. **Draws the map**: which project uses which project and which library.
3. **Finds problems** (section 3).
4. **Scores** every project from 0 (safe) to 100 (urgent), and the whole system too.
5. **Suggests fixes**, tries each one in a simulation, and tells you which fix helps most for the least work. It can
   even write the changes for you as "patch" files. It never changes your files itself.

## 3. The problems it finds

| Problem | In plain words | Why it's bad |
|---|---|---|
| **Vulnerable library** | a library with a publicly known security hole | attackers know about the hole too |
| **Circular dependency** | A needs B, B needs C, C needs A | none of them can be changed or released alone; a loop is a design mistake |
| **Single point of failure** | one project that many others need | if it breaks, they all break |
| **Version conflict** | two projects use different versions of the same library | the system behaves differently in different places |
| **Missing version** | a project doesn't say which version it wants | tomorrow's build may silently get a different one |
| **SNAPSHOT version** | a project uses an unfinished "work in progress" version | it can change at any moment |

It also lists things that don't change the score but are worth knowing ("Extra checks"): libraries that are
several versions out of date, libraries whose license (for example GPL) may cause legal trouble in a commercial
product, and projects that are always changed together in the code history even though they don't officially
depend on each other.

## 4. What the score means

| Score | Level | What to do |
|---|---|---|
| 0–24 | LOW | fine; maybe some housekeeping |
| 25–49 | MEDIUM | plan fixes for the coming weeks |
| 50–100 | HIGH | fix soon |

Three things go into a project's score:
1. **Its own problems**: a critical security hole counts much more than a small housekeeping issue.
2. **Inherited risk**: if you depend on a dangerous project, part of its danger becomes yours.
3. **Importance**: a project that many others need gets a higher score, because its failure spreads.

The score for the whole system mixes the worst project with the average, so one disaster can't hide among many
healthy projects.

## 5. How to use it (5 minutes)

### Start the app
You need Java 17 or newer installed. Then, in the project folder:
- Windows: double-click `run.bat` (or type `run.bat` in a terminal)
- Mac/Linux: `sh run.sh`

The window opens on the **Start here** tab.

![Start here](screenshots/gui-start-here.png)

### Try the example
Press **"Try it now with the example hospital system"**. The dark bar at the top now shows the overall score and
one sentence telling you what to do, for example:
*"HIGH risk: 11 serious problem(s). Worst project: Patient Service (100/100). Go to "Fix it" and press "Find the best fixes"."*

### Look around
Every tab starts with a blue box: **What you see** and **What to do**. You can also hover over a tab name.

| Tab | Use it to... |
|---|---|
| **Projects** | see every project's score, worst first; click one to see why |
| **Dependency map** | see the picture; click a project to see what breaks if it breaks |
| **All problems** | read every problem and its fix; **Explain** gives a plain-English explanation |
| **Matrix** | the same map as a grid (handy for very big systems); the panel on the right explains how to read it |
| **Failure simulation** | see which projects do the most damage when they fail |
| **Fix it** | try fixes safely: the app finds the best fixes and shows the score before and after |
| **Extra checks** | outdated libraries, license risks, your team's own rules |
| **Warnings** | files that couldn't be read |

![Projects](screenshots/gui-projects.png)

### Fix things
Go to **Fix it**. It works in three numbered steps:
1. **Find the best fixes.** The app tries every sensible fix *in a simulation*, measures how much each one lowers
   the score, and lists them with the most risk removed for the least work first. Press **Try all fixes** (or select
   one and press **Try the selected fix**).
2. **See the effect.** The big boxes at the top show the score before and after (89 HIGH → 8 LOW for the hospital
   example). Below, each project's score before and after, and the list of problems that disappear.
3. **Save the changes as patch files.** These are small files describing the exact edits, which a developer
   reviews and applies. Your own files are never changed.

**Undo**, **Redo** and **Start over** work like in a text editor, because nothing real has changed yet.

![Fix it](screenshots/gui-whatif.png)

### Analyse your own projects
- **Open folder or zip...**: a folder (or .zip file) that contains projects with `pom.xml` files.
- **Open GitHub link...**: paste the address of a public GitHub repository, for example
  `https://github.com/spring-petclinic/spring-petclinic-microservices`.
- Tick **Online** if you want the newest security and version data from the internet. Without it, everything
  works offline with the built-in data.

### Save a report
**Export report...** saves the results as:
- **PDF** (the default): a printable report to email or hand in, with the scores, the recommended fixes, every
  problem and the pictures;
- **web page** (`.html`): interactive (sort, filter, click the map), works offline in any browser;
- **CSV** for Excel, or **JSON** for other programs.

## 6. Questions people ask

**Do I need to understand the code to use it?** No. Open a folder, read the top bar, follow "What to do".

**Does it change my files?** Never. It only reads them. Fixes are written as separate patch files.

**Does it need the internet?** No. Internet is only used if you tick "Online", paste a GitHub link, or choose an online AI model
for "Explain".

**Does "Explain" need an account or internet?** No. Out of the box it uses a built-in explanation that works
offline for everyone. If you want more detailed, AI-written answers, open "AI settings...":
- **free and online:** a free Google Gemini key (get it at aistudio.google.com in a minute and paste it in);
- **free and private:** Ollama, a program that runs an AI model on your own computer;
- **paid:** Claude.

**Is the AI option safe for company code?** It sends only the problem description: library names, versions and the
security-hole ID. Your project names are replaced by labels like "internal-module-1", and the app shows you the
exact text before sending. With Ollama or the built-in option, nothing leaves your computer at all.

**Does it only work for the examples?** No. It reads the standard file format every Java/Maven project uses. It was
tested on real open-source systems, including Apache Maven itself (97 modules, analysed in 2.5 seconds).

**Why not use machine learning?** The questions it answers have exact answers ("is version 2.14.1 inside the
vulnerable range?", "is there a loop?"). Exact rules are always right and can explain *why*; a trained model would
only guess. Real-world data from a machine-learning model (EPSS, which predicts which security holes attackers
will use) is used in Online mode.

**Can a team use it in their build pipeline?** Yes. There is a command-line mode, and a "policy file" where a team
writes its own rules (for example "no GPL libraries" or "no project may score above 60"). The build fails when a
rule is broken. See the README.

## 7. Small dictionary

| Word | Meaning |
|---|---|
| Project | one piece of the system that is built on its own (a service, an app, a shared module) |
| Library | ready-made code written by someone else and reused |
| Dependency | something a project needs; "A depends on B" = A uses B |
| Transitive dependency | something you get indirectly: you use A, A uses B, so you also have B |
| pom.xml | the file in a Java project that lists its name, version and dependencies (used by the tool "Maven") |
| Version | the release number of a library, such as 2.17.1; higher usually means newer |
| CVE | the public ID of a known security hole, such as CVE-2021-44228 (Log4Shell) |
| Blast radius | how many projects break if this one breaks |
| Patch | a small file that describes exact changes to a file; a developer can apply it with one command |
| SBOM | "software bill of materials": a list of everything your software contains |
| CI / pipeline | the automatic build that runs whenever someone changes the code |
