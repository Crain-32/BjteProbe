# BjteProbe

BjteProbe is a static-analysis tool for compiled Spring services.
It answers questions such as "what is this service's security configuration?", "what are its endpoints, and which security rule governs each?" and "can request data reach this sink?" from bytecode, without running the service.
A scan is read as **facts** (typed relations such as `bean`, `handler` and `property`), **functions** (computations such as merged-annotation lookup, call resolution and dataflow) and **queries** over both, written in a small text language or a Java DSL.

The **engine** (the code model, dataflow, and the query language with its evaluator) knows plain Java bytecode only.
Everything BjteProbe knows about Spring and its libraries comes from **domains**: extensions that plug into the engine and register relations, functions and vocabulary with it.
The spring domain is the main one; `jackson`, `servlet`, `validation`, `jpa` and `springData` are library domains.
Only the facts depend on the Spring generation the service was built with, and the spring domain keeps what recognises that generation's shapes in one place:

- **Vocabulary**: names that moved between versions (javax → jakarta, Boot 4's module split, Jackson 2 → 3).
- **Grammars and fact strategies**: code that takes a different shape (`WebSecurityConfigurerAdapter` vs a `SecurityFilterChain` bean, `antMatchers` vs `requestMatchers`).
- **Semantics**: the same API meaning something different, read from the scanned jars where possible.

Every answer is TRUE, FALSE or UNKNOWN, and an UNKNOWN says why: what the bytecode alone can't decide (a property set at deploy time, a library the scan doesn't have, a call too deep to follow) is never guessed.

## Quick start

You need JDK 25, and network access (or a warm Gradle cache) for the first build.
Build the `bprobe` executable and one of the test fixtures (a small Spring Boot 4.2 application), then describe the fixture to `bprobe` with a `.classpath` file listing its classes, resources and library jars:

```sh
./gradlew :cli:bprobe :fixtures:boot-4.2:fixtureManifest

mkdir -p build; m=fixtures/boot-4.2/build/fixture/manifest.txt
{ grep -E '^sourceSet\.main\.(classes|resources)=' $m | sed 's/^sourceSet\.main\.//'
  grep '^sourceSet\.main\.library\.' $m | cut -f2 | sed 's/^/lib=/'; } > build/boot-4.2.classpath
```

Ask for the endpoints:

```sh
echo 'from handler h select h.request, h.method orderedBy h.method' \
  | cli/build/bprobe --sources build/boot-4.2.classpath --with 'domain spring'
```

```
from handler h
select h.request, h.method
orderedBy h.method
-- 91 rows, complete: h.request | h.method
GET,HEAD /status (PATH_PATTERN) | fixture.annotations.ConventionController#status()
GET,HEAD /warehouse/list (PATH_PATTERN) | fixture.handlers.AbstractListController#list()
…
```

Or run one of the shipped queries, such as the security rules:

```sh
cli/build/bprobe --sources build/boot-4.2.classpath --query-file spring/src/test/resources/queries/security-rules.query
```

On your own service, pass its Boot jar or war directly (`bprobe --sources my-service.jar`), or a `.classpath` file for a build directory.
`--with 'domain spring'` brings the Spring relations into scope, as `with domain spring { … }` does in a query file.
`bprobe --tui` opens a full-screen editor where you write and rerun queries against loaded scans.
See [docs/cli.md](docs/cli.md) for every option, and [docs/writing-queries.md](docs/writing-queries.md) to write your own queries.

## Supported versions

Spring Boot 2.7 → 4.x (Framework 5.3 → 7, Security 5.7 → 7), javax and jakarta, Jackson 2 and 3.
Every test runs against three fixture applications built with Boot 2.7.18, 3.5.16 and 4.2.0.
The engine runs on JDK 25 and reads class files with the JDK's ClassFile API.
See [docs/spring-versions.md](docs/spring-versions.md).

## Modules

`core` through `dataflow` are the engine; the library modules and `spring` are domains, which the engine finds on the class path and loads (see [docs/extending.md](docs/extending.md)); `testkit`, `cli` and the fixtures belong to neither.

| Module | What it is |
|---|---|
| `core` | Versions and ranges, three-valued logic, locations, evidence and diagnostics, the `Platform` and `Vocabulary` APIs, `Fact`, `Assumption`, `Applicability` |
| `query` | The query language: parsing toolkit, lexer, parser, printer, type checker, evaluator, Java DSL, and the schema registry that fact strategies and functions register with |
| `code` | The neutral code model: inputs, the code index and hierarchy, merged annotations, the SSA IR |
| `code-query` | The code model as queryable relations (`type`, `method`, `field`, call sites, uses), `reaches` with its call-dispatch SPI, and the live-code SPI behind `ignoreDeadCode` |
| `code-classfile` | Reading class files with the ClassFile API: archives (including Boot jars and wars), the index, the lifter to IR |
| `dataflow` | Abstract values with provenance, the intraprocedural fixpoint, summaries, call resolution, method models, builder grammars |
| `jackson`, `servlet`, `validation`, `jpa`, `spring-data` | Library domains, extensions of the engine: each library's vocabulary and what it keeps alive for `ignoreDeadCode` |
| `spring` | The spring domain, an extension of the engine holding everything about Spring, registered in `SpringSchema`: platform detection, vocabulary tables, annotation semantics, beans, environment, request handling, proxies, Reactor models, the HttpSecurity and HTTP client grammars, `flow` |
| `testkit` | Fixture manifests, golden files, synthetic archives |
| `cli` | The `bprobe` command line and its TUI |
| `build-logic/` | Convention plugins, including the fixture plugins |
| `fixtures/boot-*` | Small Spring apps, one per Boot generation, compiled but never run: the version matrix every test runs against |

## Build

Build and test with the usual Gradle tasks.
These two are specific to this project:

```sh
./gradlew :cli:bprobe              # build only the executable, cli/build/bprobe
./gradlew test -PupdateGolden      # rewrite golden files after an intended change
```

See [CONTRIBUTING.md](CONTRIBUTING.md) before sending a change.

## Documentation

- [docs/cli.md](docs/cli.md): running `bprobe`, its sources, output formats, exit codes and the TUI.
- [docs/writing-queries.md](docs/writing-queries.md): a guide with worked examples.
- [docs/query-language.md](docs/query-language.md): the query language reference.
- [docs/java-dsl.md](docs/java-dsl.md): queries from Java.
- [docs/domains.md](docs/domains.md): the domains (the engine's Spring and library extensions) and what each lets you query.
- [docs/architecture.md](docs/architecture.md): how the engine works, and how domains plug into it.
- [docs/extending.md](docs/extending.md): the extension points, and adding a library domain.
- [docs/spring-versions.md](docs/spring-versions.md): supported versions and adding a new Spring generation.
- [docs/limitations.md](docs/limitations.md): bounds, what answers UNKNOWN, and known wrong or missing answers.
- [docs/performance.md](docs/performance.md): measuring, how the evaluator stays fast, and current figures.
- [ROADMAP.md](ROADMAP.md): what is planned.

## License

BjteProbe is licensed under the GNU Lesser General Public License, version 3 ([LICENSE](LICENSE), which adds to the GPL-3.0 in [COPYING](COPYING)).
The `bprobe` executable bundles Lanterna (LGPL-3.0) and SnakeYAML (Apache-2.0); see [THIRD-PARTY.md](THIRD-PARTY.md).
