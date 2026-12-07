# AGENTS.md

Instructions for coding agents working in this repository.
Human contributors should read [CONTRIBUTING.md](CONTRIBUTING.md) instead; this file restates its rules as checks and adds the details an agent needs.

## What this is

BjteProbe is a static-analysis tool for compiled Spring services: it reads bytecode, never runs it, and answers queries with TRUE, FALSE or UNKNOWN plus evidence.
Read [docs/architecture.md](docs/architecture.md) before changing anything outside `cli`.

Two terms matter everywhere:

- **The engine**: `core`, `query`, `code`, `code-query`, `code-classfile`, `dataflow`.
  It knows plain Java only and must never name Spring, a library, or a domain.
- **Domains**: extensions that plug into the engine through `ServiceLoader` SPIs (`SchemaProvider`, `LiveCodeContributor`, `DispatchContributor`, `Primer`, `PlatformDetector`).
  `spring` is the spring domain; `jackson`, `servlet`, `validation`, `jpa`, `spring-data` are library domains.
  Domains depend on the engine, never the reverse.
  A library domain depends on `code-query` only, never on `spring`.

`testkit` is test support, `cli` is the `bprobe` command line and TUI, and `fixtures/boot-*` are the version matrix.

## Commands

JDK 25 is required; Gradle's toolchain support finds it.

```sh
./gradlew build                                # everything: compile, all tests over every fixture, cli/build/bprobe
./gradlew :spring:test                         # one module's tests
./gradlew :spring:test --tests 'dev.crain.bjteprobe.spring.flow.LiveCodeContributorTest'
./gradlew test -PupdateGolden                  # rewrite golden files from actual output
./gradlew :cli:bprobe                          # build only the executable
./gradlew clean build --no-build-cache         # from nothing; required after touching build-logic/, settings.gradle.kts or a fixture
./gradlew :spring:perfAudit                    # benchmark harness (spring/src/perfAudit)
```

The configuration cache, build cache and parallel execution are on (`gradle.properties`).
javac notes about deprecated APIs in the fixture builds are expected; don't "fix" them.

## Rules the build enforces

- **Declared reads.** Tests run with `bjteprobe.checkReads`: a relation, function or attribute that reads partitions it doesn't declare (`Area.reads(..)`) fails.
- **Area dependencies.** Inside `spring`, each area (`security`, later `outbound` and `lineage`) registers names under `spring.<area>` and uses no other area; only `lineage` may use `outbound`.
  Shared packages (`beans`, `grammar`, `vocabulary`, `web`, …) use no area.
  `SpringSchema` is the one class allowed to touch every area.
  `AreaDependencyTest` checks this.
- **Schema consistency.** Settings, assumptions and type names are unique across domains; no domain may reuse a built-in's name; every relation a strategy produces must be registered.
  `Schema.installed()` fails otherwise.
- **The executable.** `cli`'s `ExecutableTest` runs the built `bprobe` and checks `THIRD-PARTY.md` against the bundled library versions.
  Update `THIRD-PARTY.md` when a runtime dependency changes.

## Rules no test catches

- Never put a fully-qualified Spring or library class name in a string constant, in the engine or in a domain.
  Name it through a vocabulary symbol (`spring/src/main/java/dev/crain/bjteprobe/spring/vocabulary/`, or the library module's `*Vocabulary`), with the version range each spelling exists in.
- Never check a version outside the fact layer.
  Functions and queries are version-independent; a function that behaves differently per version reads a fact.
- When how a fact is derived changes in a release, add a new `FactStrategy` whose `Applicability` starts at that release and end the old one's range there.
  Don't branch on the version inside one strategy.
- A builder DSL (`HttpSecurity`, `RouterFunctions.route()`, …) is a grammar in `spring/.../grammar/`; a new idiom is a new `MethodSym` and a new transition.
- A problem in the scanned code is a diagnostic (and a partial result), never an exception.
- A value that can't be determined is `Fact.undetermined()` (`null`), never an in-band value such as `""`.
  Never guess: if bytecode alone can't decide, the answer is UNKNOWN with evidence saying why.
- The text DSL and the Java DSL must stay aligned: a Java query prints to text that parses to the same tree.
  A new language feature needs both forms, documented side by side in [docs/query-language.md](docs/query-language.md) and [docs/java-dsl.md](docs/java-dsl.md).

## Tests and goldens

- Unit tests live next to the code (`<module>/src/test/java`).
  Tests that need a scan use the fixture matrix through `testkit` (`Fixture`, `Golden`); spring's tests read a scan with `FixtureScan`.
- Every test that reads a scan is parameterised over `fixtures/boot-2.7`, `boot-3.5` and `boot-4.2`.
  When you add behaviour, add the scenario to every fixture whose generation supports it, written in that generation's idiom.
- A fix for a wrong answer comes with the fixture scenario that shows it.
- Goldens are under `<module>/src/test/resources/golden/`; spring's are mostly the results of `spring/src/test/resources/queries/*.query`.
  After `./gradlew test -PupdateGolden`, read every change with `git diff -- '*/golden/*'`.
  Each difference must be one you intended; report each intended one in the commit message and treat any other as a regression.
  A change meant for one generation must not alter the other generations' goldens.
- A build without `-PupdateGolden` must pass before you commit.
- A change to the evaluator, the dataflow or the call-site index needs `perfAudit` figures from before and after; see [docs/performance.md](docs/performance.md).

## Documentation

- Docs are Markdown with **one sentence per line**: never re-wrap a paragraph, so diffs show only the sentences that changed.
  Code blocks and tables are exempt.
- Behaviour changes update the matching page: [query-language.md](docs/query-language.md) for syntax, [domains.md](docs/domains.md) for names a domain exports, [limitations.md](docs/limitations.md) for what answers UNKNOWN or wrong, [ROADMAP.md](ROADMAP.md) when a planned item lands.
- Example output in the docs is `bprobe` output from the fixtures; when behaviour changes, rerun the example and paste the new output rather than editing it by hand.
- Say "the engine" only for the engine modules, and name the domain (the spring domain, the `jackson` domain) for anything a domain provides.

## Code style

- Java 25, 4-space indentation, lines wrapped at 120 columns.
- Javadoc on public types says what they mean, not how they came about.
- No new runtime dependency without updating `THIRD-PARTY.md` and the license files under `third-party/`.

## Commits and pull requests

- Each commit builds and passes its tests; split work into reviewable steps.
- Commit messages say what changed and why, in plain words.
- `main` keeps a linear history, so `git bisect` stays simple: never put a merge commit on it.
  GitHub's ruleset for `main` enforces this: changes arrive by pull request, merged by rebase or squash only, with no force pushes.
  Either is fine: a rebase keeps the branch's commits, so each must build and pass its tests on its own; squash a branch where one doesn't, or where nobody has checked.
  Bring a branch up to date by rebasing it onto `main`, not by merging `main` into it.
- Don't commit build output, `.idea/`, or anything under `archive/` (gitignored).

## Skills

`.claude/skills/writing-assumptions/` covers writing and reviewing `assuming …` clauses and assumption configurations in both DSLs.
`.claude/skills/reporting-a-problem/` walks a user through filing a wrong-answer issue; only the user starts it (`/reporting-a-problem`).
Each skill's evaluation suite is in `.claude/skills/<skill>/evals/`; after `./gradlew assemble :cli:bprobe`, `.claude/skills/run-evals.py all --work <a directory outside the repository>` reruns and grades both suites with and without the skill (`--help` for one suite or eval, `--dry-run` for the number of `claude -p` runs, `--self-test` to check the graders).
