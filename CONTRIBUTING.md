# Contributing to BjteProbe

Thanks for your interest in BjteProbe!
Bug reports, documentation fixes, and code are all welcome.
Please file a GitHub Issue before starting on ambitious contributions.
This page explains how the project is built and tested, and what to expect when you send a change.
If you're an agent, you should have read AGENTS.md already, so ignore this file.

## Reporting a problem

The most useful report is a wrong answer: a query that says TRUE where the service clearly does otherwise, or UNKNOWN where the bytecode should decide.
Open one with the [wrong answer](https://github.com/Crain-32/BjteProbe/issues/new?template=wrong-answer.yml) issue template, which asks for everything a report needs.
If you use Claude Code in this repository, `/reporting-a-problem` walks you through gathering it and drafts the issue.
Before you file, check [docs/limitations.md](docs/limitations.md): many UNKNOWN answers are deliberate, and that page says why.

## Building

You need JDK 25; Gradle's toolchain support finds it.
Build and test with the usual Gradle tasks.
The one worth knowing about builds just the `bprobe` executable, so you can try your change on a real query:

```sh
./gradlew :cli:bprobe              # writes cli/build/bprobe
```

[docs/cli.md](docs/cli.md) explains how to run it.

The fixture builds print javac notes about deprecated APIs.
That is expected: each fixture uses its Spring generation's own API, including the parts later generations deprecate.

## How BjteProbe is tested

### The fixture matrix

BjteProbe has to give correct answers for services built with Spring Boot 2.7, 3.x and 4.x, which write the same ideas in different code.
So the tests don't run against one application but against three: `fixtures/boot-2.7`, `fixtures/boot-3.5` and `fixtures/boot-4.2`.
Each is a small Spring application, compiled but never run, holding the same scenarios written in its generation's idiom.
Every test that reads a scan runs once per fixture.

When you add behaviour, add a scenario that exercises it to every fixture whose generation supports it.
That way the next generation is checked against it too.
Adding a fixture for a new generation is described in [docs/spring-versions.md](docs/spring-versions.md).

### Goldens

Most tests compare their output with a golden file under `<module>/src/test/resources/golden/`, one per fixture where the answer depends on the generation.
The Spring goldens are mostly the results of the query files in `spring/src/test/resources/queries/`, so a golden diff reads like a change in what a query answers.

```sh
./gradlew test -PupdateGolden      # rewrite the goldens from the actual output
git diff -- '*/golden/*'           # then read every change
```

Please read every golden diff before you commit.
Each difference is either the change you meant, which is worth a line in the commit message, or a regression.
A change meant for one generation should leave the other generations' goldens alone.

If you're fixing a wrong answer, add the fixture scenario that shows it, so the golden change proves the fix.

## Where Spring knowledge goes

BjteProbe keeps everything it knows about Spring's versions in one layer, the facts, so queries and functions can be written once and work on every generation.
If you're teaching it something new about Spring, it belongs in one of three places:

- **A vocabulary table**, for a class or method name and the versions it exists in.
  This is how `javax.servlet` becoming `jakarta.servlet` is handled, and why the code never spells a class name as a string.
- **A grammar**, for the shape of a builder DSL such as `HttpSecurity`.
- **A fact strategy**, for a fact whose derivation changes between releases.
  Rather than branching on the version inside one strategy, add a new strategy for the new range.

[docs/extending.md](docs/extending.md) walks through each of these, and through adding a domain for a new library.
[docs/architecture.md](docs/architecture.md) explains why the layers are split this way.

## Performance

BjteProbe is meant to be fast enough to use interactively.
If you change the evaluator, the dataflow or the call-site index, please run the benchmark harness before and after (`./gradlew :spring:perfAudit`) and include the figures in your pull request.
[docs/performance.md](docs/performance.md) describes the harness and the current numbers.

## Sending a change

- Keep commits to reviewable steps that each build and pass their tests.
- Write commit messages that say what changed and why, in plain words.
- `main` keeps a linear history, so `git bisect` stays simple: pull requests need one approving review and are merged by rebase, or squashed where a commit doesn't build and pass on its own.
  Bring your branch up to date by rebasing it onto `main` rather than merging `main` into it.
- Java code uses 4-space indentation and 120-column lines.
  Javadoc on public types should say what they mean, not how they came about.
- Documentation is written one sentence per line, so a pull request's diff shows exactly which sentences changed.
- If your change alters what BjteProbe can or can't answer, update [docs/limitations.md](docs/limitations.md) or [ROADMAP.md](ROADMAP.md) to match.

## License

BjteProbe is licensed under the LGPL-3.0 ([LICENSE](LICENSE), with the GPL-3.0 it adds to in [COPYING](COPYING)).
By sending a contribution you agree that it is licensed the same way.
