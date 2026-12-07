# Performance

This page covers three things: how to measure BjteProbe's speed, how the evaluator stays fast, and the current figures.
For what the engine answers and how a scan is built, see [architecture](architecture.md); for the `bprobe` options mentioned here, see [cli](cli.md).

## How to measure

### A single `bprobe` run

The simplest measurement is a timed `bprobe` run.
Each run is a fresh JVM, so the time includes JVM start-up, reading the jars, and every fact the query needs for the first time:

```sh
$ cat targets.query
with domain spring { from method m, m.calls c select targets(c) }
$ time cli/build/bprobe --sources boot-4.2.classpath --query-file targets.query > targets.out
real    0m1.517s
$ head -3 targets.out
from method m, m.calls c
select targets(c)
-- 883 rows, complete, under scope App: targets(c)
```

That run was one fixture generation's main source set, with `bprobe.aot` beside the executable, on the machine described under [Current figures](#current-figures); seven runs there took 1.44 s to 1.52 s.
The time depends on the machine and on what else it is running, and varies from run to run, so repeat each run several times and take the median before you trust a number.

`bprobe` uses the JDK AOT cache `cli/build/bprobe.aot` when it is there.
`./gradlew :cli:bprobeAot` builds it, and so does `assemble`.
To time a run without the cache, move the file aside.
A cache that no longer matches the executable (the executable was rebuilt, or copied without its timestamps) is ignored without a message, so check `-Xlog:aot` (through `BPROBE_OPTS`) if the times look like a run without the cache.

### The harness (`spring/src/perfAudit`)

The harness is a separate Gradle source set, `perfAudit`, in the `spring` module.
`./gradlew build` compiles it, so a change that breaks it fails the build, but never runs it.
You run it through one task:

```sh
./gradlew :spring:perfAudit                                         # the main benchmark, every section
./gradlew :spring:perfAudit -PperfAudit.args="--quick"              # fewer repetitions and sizes: a smoke run
./gradlew :spring:perfAudit -PperfAudit.args="--sections=scan --projects=fixture:boot-4.2 --scan-reps=3"
./gradlew :spring:perfAudit -PperfAudit.main=dev.crain.bjteprobe.perfaudit.<Class> -PperfAudit.args="..."
```

- **Pinned JVM.** The task runs JDK 25 with `-Xms4g -Xmx4g -XX:+UseG1GC`.
  The child JVMs it starts for cold runs use the same flags, so runs can be compared.
- **Projects.** With no corpus, the harness measures the fixture matrix:
  - the `boot-2.7`, `boot-3.5` and `boot-4.2` fixtures, each with the libraries in its manifest;
  - `small`, a few pure-Java files compiled when the harness starts;
  - `synthetic:N`, N generated classes, to show how cost grows with size.

  The fixtures' other source sets are projects too (`fixture:boot-4.2-handoff`, `fixture:boot-4.2-reactive`, …) for the other entry points below; the main benchmark's `--projects=` only narrows the projects above.

  `-PperfAudit.corpus=<dir>` adds an external corpus: a directory of `.classpath` files in `bprobe`'s format (`classes=`, `resources=` and `lib=` lines).
  A relative path is resolved from the repository root.
  Each file is a project `corpus:<name>`; with more than one file, `corpus:all` scans every application at once, with the union of the libraries.
  An optional `<name>.anchors` file beside a `.classpath` file gives `type=`, `flowSubject=` and `flowSink=` for the shapes that name a class or a flow; without it the anchor is the application's largest class, and the flow shape is skipped.
- **Sections** of the main benchmark (`PerfAudit`), picked with `--sections=`:
  - `env`: the machine, JDK and JVM flags;
  - `cold`: the first scan and first query in fresh JVMs, split into phases (JVM start-up not counted);
  - `scan`: building a scan in a warm JVM, and each extraction strategy's own time;
  - `queries`: query shapes in text and in the Java DSL on a warm scan, with medians and p10–p90;
  - `synthetic`: the same shapes over the synthetic series;
  - `memo`: what is computed once per scan and what is computed again;
  - `heap`: the memory a scan retains;
  - `profile`: JFR recordings of the worst cases.

  Other options are `--reps=N`, `--warmup=N`, `--cold-runs=N`, `--scan-reps=N`, `--sizes=10,100,…`, `--projects=a,b`, and `--cold-warm=start|background`, which calls `Queries.warmUp()` before the scan or beside it.
  A shape whose estimated number of binding combinations is over `--limit` is skipped and listed rather than run.
- **Other entry points** (`-PperfAudit.main=dev.crain.bjteprobe.perfaudit.<Class>`):

  | Class | What it measures |
  |---|---|
  | `ColdStart` | The first statement in a fresh JVM apart from scanning: schema load, first parse and check, with and without `Queries.warmUp()` |
  | `FeatureShapes` | Every spring feature as a text shape (traces, requests, handlers, calls through Spring, beans and candidates, `flow`, dead code): first run and warm median per shape |
  | `QueryFiles` | Every statement of the shipped query files, first pass and warm, then per-file totals |
  | `CliIndexCheck` | The call-site prime: the first `targets(c)` cold, after a prime and beside one, in a fresh JVM or warm |
  | `CliCheck` | What `bprobe` does: a scan loaded and primed as the TUI does it (`index`), several scans priming on a pool (`parallel`), and reference answers per query file (`reference`) |
  | `CancelLatency` | Time from a cancel to the end of the run (`ttc`), the longest gap between cancellation checks (`gaps`), both on the heaviest cases (`worst-*`), answers after a cancel equal to a fresh run's (`answers`), and the cost of the checks (`checks`, `checkcost`) |

  For example:

  ```sh
  ./gradlew :spring:perfAudit -PperfAudit.main=dev.crain.bjteprobe.perfaudit.QueryFiles -PperfAudit.args="--passes=2"
  ./gradlew :spring:perfAudit -PperfAudit.main=dev.crain.bjteprobe.perfaudit.CliCheck -PperfAudit.args="index all beside"
  ./gradlew :spring:perfAudit -PperfAudit.main=dev.crain.bjteprobe.perfaudit.CancelLatency \
      -PperfAudit.args="ttc 1 --projects=fixture:boot-4.2"
  ```

  Each class's Javadoc gives its arguments.
- **Output.** Tables are printed as Markdown and written to `spring/build/perf-audit/results-<time>.md`.
  A scan section on `fixture:boot-4.2` begins like this (trimmed):

  ```
  | project | app classes | jars | classes on classpath | input | platform | index | scan | extract | **total** | alloc (extract) |
  |---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
  | fixture:boot-4.2 | 314 | 106 | 21752 | 17.0 ms (12.8–29.1) | 10.6 ms (7.50–17.2) | 2.09 ms (1.48–3.37) | 0.034 ms (0.026–0.043) | 491 ms (447–1,023) | **513 ms (477–1,072)** | 1.20 GiB |
  …
  | grammar.traces | 457 |
  ```

  Here `index` is the class index (eager only for the class-name map), `scan` is the vocabulary and `Scan.of`, and `extract` reads every relation the project has.
  Most of that is Spring Security's filter-chain traces (`grammar.traces`).

### Comparing two trees: `compare-trees.sh`

```sh
spring/src/perfAudit/compare-trees.sh BEFORE_TREE AFTER_TREE [--rounds=N] [--out=DIR] [--main=CLASS] \
    [--delta=ARGS] [--fixtures-from=TREE] [--corpus=DIR] [-- harness args]
```

It compiles the harness in both trees.
Then it runs the trees in turn (before, after, before, after, …; 3 rounds by default), so drift on the machine can't pass for a difference, and it logs the load before each run.
Last, `PerfDelta` compares every table cell.
A difference is **real** only when the two trees' ranges of run medians don't overlap.
It is listed when it is also at least 3% and at least 0.005 ms (`--delta=--all` lists every cell).

- `--fixtures-from=TREE` makes both trees read TREE's built fixtures.
  Use it when a change touches the fixtures, so the comparison is engine against engine on the same input.
  TREE must have run the harness once.
- `--corpus=DIR` makes both trees also measure an external corpus (`-PperfAudit.corpus`).
- Without arguments after `--`, `PerfAudit` runs every section but `profile`.
  That takes about 6 minutes per run.
- Read the output with care.
  A difference that only shows up inside a long run can be an order effect, so rerun that project alone (`-- --sections=scan --projects=…`).
  Comparing a tree with itself (A/A) shows the noise floor.
- The script reads `/proc/loadavg` and `/proc/meminfo`, so it runs on Linux only.

## How the evaluator stays fast

A statement is checked against the installed schema and then run by the scan's `Evaluator` (`query/src/main/java/dev/crain/bjteprobe/query/eval/Evaluator.java`).
There is one evaluator per scan, held in a weak map, so it is dropped with the scan or by `Queries.release(scan)`.
It runs one statement or one prime step at a time per scan, under a `ReentrantLock`, and a waiting statement can be cancelled.

### Facts are computed once per scan

- **Relations.** `FactStore` runs each extraction strategy at most once per scan, for each combination of values of the settings the strategy depends on.
  It assembles each relation once per such combination and keeps the rows for the scan's lifetime.
  A second statement reading `bean` re-reads a list that already exists.
- **Version contexts.** A statement that assumes a library version (`assuming version("spring-boot", "3.2.0")`) gets a `FactStore` of its own, since a different set of strategies applies.
  Profile and `config closed` assumptions don't create a store: the functions that care read them.
- **Per-scan memos.** `FactAccess.memo` keeps a value per scan and version context that strategies and functions share.
  Examples: the merged annotations, the bean and advice model behind `targets(c)`, the flow search, `objectClass(b)` per bean, and the matcher requests.
- **Function answers.** `ReadMemo` keeps per-entity answers (`binding(p)`, `writesBody(h)`, `responseType(h)`) for later statements.
  It records what the first computation read: each relation's rows and each setting's value.
  A later call reuses the answer only if those reads give the same result in its own context, and it reports them to its statement as the computation would have.

### The class index

`ClassFileCodeIndex` maps each class name to the first classpath entry that has it.
That is the only eager work.
Classes are parsed with the JDK ClassFile API on first use and cached.
The most recently parsed class models (32) are kept, so lifting a class's methods one at a time parses the class once.

### Joins

The evaluator runs a nested loop over the bindings in the order the query writes them.
There is no join reordering, and the `where` clause is evaluated once per complete combination.
What keeps this cheap:

- **Cheap rows.** Binding a row adds one `Env` frame (a name, a value, and a link to the frames before it) instead of copying a map.
  `Fact.and` returns the fact unchanged when the other side is plain (TRUE, complete, no evidence, no assumptions), which most rows are.
  It shares one side's evidence or assumptions when only that side has any (the other side's evidence only when it is one item), and copies otherwise.
- **Hash joins and coarse keys at the last binding** (`Levels`).
  Two kinds of top-level conjunct bucket the last binding's rows once per statement:
  - an equality `x == y` between two values, bucketed by `hashCode()`;
  - a call to a keyed function, such as `covers(..)`, bucketed by the function's coarse key.

  In both cases one side reads only the last binding's row and the other only what is bound before it.
  Each earlier row then visits only its own bucket plus the rows whose bucket is `ANY`: no value, or the `Bool` UNKNOWN, which may compare UNKNOWN with anything.
  The rows skipped are exactly those the conjunct makes FALSE.
  Every source is still read in full, so completeness and diagnostics don't change.
  Some joins are never bucketed:
  - an earlier binding, since skipping one of its rows would skip reading the sources after it;
  - `==` between an entity and a type, which matches subtypes;
  - a keyed function that covers library versions, since its call may be undetermined rather than FALSE.
- **Partitions.** A partitioned relation such as `trace` is read one partition at a time when a conjunct equates the partition key with a value already bound (`s.root == r.root`).
  Its read is also narrowed by equalities, or an `or` of them, on an attribute the partitions share (`s.grammar == "httpSecurity"`), and by the head's attribute (`c.outcome == "ROOT"`).
  Each such read is of one chain, and as complete as that chain; the partition is read once for each row bound before it, including rows the where clause drops, and each of those reads counts towards the statement's completeness ([Partitions and completeness](query-language.md#partitions-and-completeness)).
- **Memoised definitions and subqueries.** Within one statement, a `def` call runs once for each list of argument values.
  A subquery runs once for each list of values of the outer variables it reads, so an uncorrelated subquery runs once.
  The key also holds the statement's completeness so far.
  A later call replays the first call's value, completeness and diagnostics, so the result is the same as running it again.
- **`exists` stops at its first TRUE row.** The rows after it aren't read.
  The result notes this with an INFO diagnostic, `STOPPED_AT_MATCH`, because their completeness and diagnostics are not in it.

### Warming, priming and the call-site index

- **`Queries.warmUp()`** loads the installed schema and runs the lexer, parser and checker once on a statement that reads no scan.
  This takes the schema's load (74 ms, the median in a fresh JVM, under [Current figures](#current-figures)) off the first query.
  Run beside the scan's loading, on a thread of its own, it overlaps with reading the jars.
  The engine never starts a thread itself; the caller decides when to warm up.
  The TUI calls it on its loader thread after each scan loads, before priming.
- **`Queries.prime(scan)`** builds ahead of time what a statement would build on first use, through each domain's `Primer`.
  The spring domain's primer, `CallSiteIndex`, has two parts:
  - **Indexing.** It builds the call-site index that the first `targets(c)`, `proxied(c)`, `advice(c)` or sink-only `flow` needs, one application method at a time, and then `m.callers`' index (the call graph reversed).
    A statement that arrives meanwhile gets the scan after the current method, builds whatever it still needs, and then the prime carries on.
  - **Warming.** It runs `from method m, m.calls c select targets(c)` once and drops the result.
    If a user statement starts on the scan, the warming is dropped for good.

  The answers are the same with or without a prime.
  `Prime.progress()` reports units done and in all.
  The TUI shows this as `indexing (n/m)` and then `ready`.
  It primes each scan in the background (`--no-index` turns this off), on a pool of at most five threads, so several scans prime in parallel.
- **The flow search** follows each value up through callers with no depth bound and no step budget; the statement's `timeout` is its only cost bound.
  Where the walk comes round to a recursive method again it follows the value as an opaque value of its sources, and a value still changing a fourth time round isn't followed (`FLOW_CYCLE`), so a search ends rather than running on.
- **Summaries nested deep** start again from the method they reached every 256 levels, so a chain of N calls costs about N²/256 extra steps.
  A cold `bprobe` flow through a chain of 1000 calls takes about 1.5 s, against 0.5 s through one of 10, reading the 1000 methods included.
  `bprobe`, the TUI and primes run statements on threads with a 32 MiB stack, which is address space reserved, not memory used, until a statement goes that deep.
  On a caller's thread with a smaller stack the first overflow lowers the bound for that thread, so later deep searches restart more often instead.

### Cancellation costs little

Statements check for cancellation at fixed check sites, for example once per row of each binding.
A check is a flag read.
On the fixture goldens, turning cancellation off would save less than the run-to-run noise.
The longest measured stretch without a check site is about 120 ms, with an external four-service corpus loaded as one scan under `scope All`.
It occurs while listing every class and while assembling rows, and it grows with the classpath.

### The `bprobe` start-up

`bprobe` is one executable jar with a shell header.
`bprobe.aot` is a JDK AOT cache, trained on the `boot-4.2` fixture with a `bean`, a `handler` and a `targets(c)` statement.
When it sits beside the executable, the header passes `-XX:AOTCache` and `-Xlog:aot=off`.
The engine's classes then come from the cache, and a stale cache is ignored without a message.
The cache isn't used when `BPROBE_OPTS` or the JVM's own option variables (`JDK_JAVA_OPTIONS`, `JAVA_TOOL_OPTIONS`, `_JAVA_OPTIONS`) hold an option that could clash with it, or could hold one unseen:

- an AOT or CDS option (`-XX:AOT…`, `-XX:SharedArchiveFile`, `-XX:ArchiveClassesAtExit`, `-XX:DumpLoadedClassList`, `-XX:SharedClassListFile`);
- an option that switches class sharing (`-Xshare…`, `-XX:-UseSharedSpaces`);
- an options file (`-XX:VMOptionsFile`, `-XX:Flags=`);
- anything containing `@`, such as an `@argfiles` file.

## Current figures

The figures were measured on a 13th Gen Intel Core i9-13900KF (12 processors visible, 24 GiB), Temurin 25.0.5.1.
The harness JVMs ran with `-Xms4g -Xmx4g -XX:+UseG1GC`, and `bprobe` with its own defaults. "One service" is a service of an external four-service Spring Security corpus.
Times are medians, with min–max in parentheses.

**A scan in the TUI** (`CliCheck index`, 10 fresh JVMs).
The JVM loads the service from its `.classpath` file, calls `Queries.warmUp()`, primes the scan on a thread of its own until it is `ready`, then runs a statement:

| step | time |
|---|---:|
| load the scan | 205 ms (191–243) |
| `Queries.warmUp()` | 74 ms (70–104) |
| prime, to `ready` (indexing done at ~630 ms) | 1,033 ms (998–1,210) |
| first `targets(c)` over every call site, after `ready` | **5.0 ms** (4.4–14.1) |
| the same, second run | 4.0 ms (3.0–8.1) |
| the same statement first, with no prime | 1,034 ms (976–1,193) |

The prime moves the cost of the call-site index off the first statement.
A statement started during the indexing waits for whatever indexing is left, never for the whole prime and then more.
A statement started during the warming drops the warming and builds the rest itself.

**Four scans priming at once** (the four services, 10 JVMs each):

| | pool of 5 (the TUI's) | one at a time |
|---|---:|---:|
| all four `ready` | 1,442 ms (1,359–1,955) | 2,196 ms (2,036–2,521) |
| one service's first `targets(c)` after its `ready` | 8.9 ms (5.2–11.1) | 11.1 ms |
| CPU time | 8.5 s | 9.5 s |
| peak RSS | 1,654 MiB | 1,671 MiB |

**A cold `bprobe` run** (`bprobe --sources <service>.jar --query-file <q>`, the first query in a fresh process, wall time from the shell, 10 runs each).
JVM start-up is about 25–35 ms of each figure:

| first query | with `bprobe.aot` | without |
|---|---:|---:|
| `--version` | 41 ms (34–52) | 35 ms (30–41) |
| `bean` | 286 ms (252–375) | 457 ms (435–473) |
| `handler` | 876 ms (785–1,094) | 1,113 ms (1,090–1,421) |
| `targets(c)` | 1,026 ms (967–1,305) | 1,274 ms (1,244–1,496) |

Output is byte-identical with and without the cache.
A `.classpath` source instead of the Boot jar saves another 13–34 ms.

**Time to stop after a cancel** (`CancelLatency ttc`).
Every statement of the golden query files on each fixture generation, and the slow statements on one service, were each interrupted at 10 random moments.
The time runs from the interrupt to the end of the run.
In every case the answer after a cancel equalled a fresh run's.

| project | cancelled | median | p95 | p99 | max |
|---|---:|---:|---:|---:|---:|
| `boot-2.7` goldens | 2,195 | 0.019 ms | 2.32 ms | 9.99 ms | 25.6 ms |
| `boot-3.5` goldens | 2,055 | 0.018 ms | 2.72 ms | 9.72 ms | 23.9 ms |
| `boot-4.2` goldens | 2,089 | 0.018 ms | 2.42 ms | 11.4 ms | 29.5 ms |
| one service (slow statements) | 205 | 0.046 ms | 1.58 ms | 3.12 ms | 13.6 ms |

On one service, a cold `bean` query needs under 0.5 s after JVM start-up; a cold `handler` or `targets(c)` query needs 0.8–1.3 s.
Known slow spots are listed in [limitations](limitations.md).
