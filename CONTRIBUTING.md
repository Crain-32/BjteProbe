# Contributing to BjteProbe

## Building

You need JDK 25; Gradle's toolchain support finds it (or downloads one through the Foojay resolver). Use the wrapper:

```sh
./gradlew build                    # compile, test every module against every fixture, build cli/build/bprobe
./gradlew :spring:test             # one module's tests
./gradlew :cli:bprobe              # the executable only
```

`gradle.properties` turns on the configuration cache, the build cache and parallel execution. If a build behaves
oddly after you change build logic, `./gradlew clean build --no-build-cache` rebuilds from nothing; run it before
you send a change that touches `build-logic/`, `settings.gradle.kts` or a fixture.

The fixture builds print javac notes about deprecated APIs. That is expected: each fixture uses its Spring generation's
own API, including the parts later generations deprecate.

## The fixture matrix

`fixtures/boot-2.7`, `fixtures/boot-3.5` and `fixtures/boot-4.2` are small Spring applications, one per Spring Boot
generation, compiled but never run. Each holds the same scenarios written in its generation's idiom, in several source
sets (`main`, `reactive`, `findings`, …) where scenarios can't share one application. Every engine test that reads a
scan is parameterised over all of them, through the manifest each fixture publishes
(`fixtures/<name>/build/fixture/manifest.txt`: its source sets, their class directories and their libraries in
classpath order).

When you add behaviour, add the scenario that exercises it to every fixture where the generation supports it, so the
next generation is checked against it too. Adding a fixture for a new generation is described in
[docs/spring-versions.md](docs/spring-versions.md).

## Goldens

Most tests compare their output with a golden file under `<module>/src/test/resources/golden/`, one per fixture where
the answer depends on the generation. The Spring goldens are mostly the results of the query files in
`spring/src/test/resources/queries/`.

```sh
./gradlew test -PupdateGolden      # rewrite the goldens from the actual output
git diff -- '*/golden/*'           # then read every change
```

**Read every golden diff before committing.** Each difference is either the change you meant (say so in the commit
message) or a regression. A change that is meant for one generation must leave the other generations' goldens alone.
A build without `-PupdateGolden` must pass before you commit.

## Where Spring knowledge belongs

Only the fact layer knows which Spring generation it is looking at. Functions and queries are never written for a
version. Put what you know about Spring in one of these places:

- **Vocabulary tables** (`spring/.../vocabulary/`, and each library module's `*Vocabulary`): a class or method name,
  with the version range it exists in (`moved`, `since`, `before`). Every strategy and grammar that uses the symbol
  follows.
- **Grammars** (`spring/.../grammar/`): the shape of a builder DSL such as `HttpSecurity`, as transitions with typed
  effects.
- **A `FactStrategy` with an `Applicability`** (`InRange(component, range)`, `Present(symbol)`, `Absent(symbol)`):
  when how a fact is derived changes between releases, add a strategy whose range starts at that release and end the
  old one's there; don't edit one strategy to branch on the version.

Inside `spring`, each area (`security`, and in future `outbound` and `lineage`) registers its names under its own
domain, `spring.<area>`, and uses no other area (only `lineage` may use `outbound`). The shared packages (`beans`,
`grammar`, `vocabulary`, `web`, …) use no area, and every area may use them; `SpringSchema`, which registers every
area's names, is the one exception. `AreaDependencyTest` enforces this.

Never put a fully-qualified Spring class name as a string constant in engine code, and never check a version above
the fact layer. See [docs/extending.md](docs/extending.md) for the extension points.

## Tests

- Unit tests sit next to the code they test (`<module>/src/test/java`). Engine tests that need a scan use the fixture
  matrix through `testkit` (`Fixture`, `Golden`; spring's tests read a scan with `FixtureScan`).
- The test task sets `bjteprobe.checkReads`: a relation, function or attribute that reads partitions it doesn't
  declare fails the tests.
- A fix for a wrong answer comes with the fixture scenario that shows it, and the golden change it makes.
- The `cli` module's `ExecutableTest` runs the built `bprobe` file as a process.

## Performance

`spring/src/perfAudit` is a benchmark harness, run with `./gradlew :spring:perfAudit`. Measure before and after a
change to the evaluator, the dataflow or the call-site index, and say what changed in the pull request.
[docs/performance.md](docs/performance.md) describes the entry points and the current figures.

## Commits and pull requests

- Commit in reviewable steps; each commit builds and passes its tests.
- Commit messages say what changed and why, in plain words.
- Pull requests are merged with a merge commit, not squashed, so each step stays in the history.
- Code style: 4-space indentation, lines wrapped at 120 columns, Javadoc on public types that says what they mean
  rather than how they came about.
