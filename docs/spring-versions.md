# Spring versions

BjteProbe reads services built with any of these, and checks every answer against all three fixture generations:

| | Supported | Fixture generations |
|---|---|---|
| Spring Boot | 2.7 to 4.x | 2.7.18, 3.5.16, 4.2.0 |
| Spring Framework | 5.3 to 7.x | 5.3.31, 6.2.19, 7.1.0 |
| Spring Security | 5.7 to 7.x | 5.7.11, 6.5.11, 7.2.0 |
| Servlet API | `javax.servlet` (4.0) and `jakarta.servlet` (5.0 and later) | 4.0, 6.0, 6.1 |
| Jackson | 2 (`com.fasterxml.jackson`) and 3 (`tools.jackson`) | 2.13.5, 2.21.4, 3.1.8 |
| Reactor | as Boot brings it | 3.4.34, 3.7.19, 3.9.0 |

The engine never links Spring: it reads the scanned service's own jars.
So a service on another release in the range is read with the same rules, and a release outside it isn't refused, but facts whose rules start at a release (Boot 2.7's web-application-type deduction, say) have no strategy below the range.
Version-dependent behaviour that the spring domain knows of is listed in its vocabulary tables and fact strategies described below; what it doesn't model is in [limitations](limitations.md).

## The fixture matrix

Each generation is a small Spring Boot application under `fixtures/`, holding the same scenarios (the same packages and the same behaviour) written in that generation's idiom:

| Fixture | Boot | Java release | Notes |
|---|---|---|---|
| `fixtures/boot-2.7` | 2.7.18 | 11 | `javax.*`, Jackson 2, `WebSecurityConfigurerAdapter` and the `antMatchers` DSL; an extra `old` source set compiled for Java 8 (`StringBuilder` concatenation, `access$NNN` accessors) |
| `fixtures/boot-3.5` | 3.5.16 | 17 | `jakarta.*`, Jackson 2 |
| `fixtures/boot-4.2` | 4.2.0 | 21 | `jakarta.*`, Jackson 3, Boot 4's module split |

The versions are in `gradle/libs.versions.toml` (`boot27`, `boot35`, `boot42`); the Framework, Security, Jackson and Reactor versions are the ones each Boot manages.
Besides `main`, each fixture has source sets that are scanned on their own (`reactive`, `findings`, `handoff`, `ignores`, `grammarreads`, `beanparity`, `reach`, `route`, `deep`), and 2.7 and 4.2 have a `noparams` set compiled without `-parameters`.
`./gradlew :fixtures:boot-3.5:fixtureManifest` writes `fixtures/boot-3.5/build/fixture/manifest.txt`, which lists each source set's classes, resources and libraries; the [README](../README.md#quick-start) turns it into a `.classpath` file, whose format is in [cli](cli.md#the-classpath-file).

Every golden test is parameterised over the three fixtures, with one golden per generation.
Most Spring goldens are the results of the query files in `spring/src/test/resources/queries/`.

## How version facts work

Version dependence lives only in the fact layer.
Functions and queries never check a version: a query that asks about beans or security rules reads the same on every generation, and the facts underneath it differ.
There are three kinds of version dependence, each with one place in the code.

### Platform detection: which versions the scan has

`SpringPlatform` (in `spring/src/main/java/dev/crain/bjteprobe/spring/platform/`) works out each component's version, for the components in `SpringComponents`: `spring-framework`, `spring-boot`, `spring-security`, `jackson2`, `jackson3`, `servlet-api` and `reactor-core`.
Library domains name components of their own in their vocabularies (`validation-api`, `persistence-api`, `spring-data-commons`), but no detector works out their versions.
The spring domain registers it as a `PlatformDetector` (`SpringPlatformDetector`) through `META-INF/services`.

1. **Artifacts.** Each library jar names and versions itself through `pom.properties`, its manifest or its file name.
   A component's primary artifact (`spring-core` for the Framework, `spring-security-core` for Security) gives the exact version, and the rest of its family must agree; a disagreement is a `MIXED_VERSIONS` warning.
2. **References.** The types the application code was compiled against narrow the versions down even when no library was given: `jakarta.servlet.*` means Framework 6 or later and Boot 3 or later, `org.springframework.boot.restclient.*` means Boot 4.
   A vocabulary candidate narrows a component only when that component's own jars define the type (a `javax.inject.Inject` reference says which spelling Spring honours, not which Spring the code was built against).

The result is a `Platform` of `Detected` components (in `core`), each with an exact `Version` or only a `VersionRange`.
The `component` relation shows it:

```
$ echo 'with domain spring { from component c select c.name, c.version }' \
    | bprobe --sources boot-2.7.classpath boot-3.5.classpath boot-4.2.classpath
== boot-2.7 ==
…
-- 6 rows, complete: c.name | c.version
"jackson2" | "2.13.5"
"reactor-core" | "3.4.34"
"servlet-api" | "4.0"
"spring-boot" | "2.7.18"
"spring-framework" | "5.3.31"
"spring-security" | "5.7.11"

== boot-3.5 ==
…
"jackson2" | "2.21.4"
"reactor-core" | "3.7.19"
"servlet-api" | "6.0"
"spring-boot" | "3.5.16"
"spring-framework" | "6.2.19"
"spring-security" | "6.5.11"

== boot-4.2 ==
…
"jackson3" | "3.1.8"
"reactor-core" | "3.9.0"
"servlet-api" | "6.1"
"spring-boot" | "4.2.0"
"spring-framework" | "7.1.0"
"spring-security" | "7.2.0"
```

On the 4.2 fixture's classes alone, with no libraries, only ranges are known, from the references:

```
$ echo 'with domain spring { from component c select c.name, c.version, c.range }' \
    | bprobe --sources fixtures/boot-4.2/build/classes/java/main
…
-- 4 rows, complete: c.name | c.version | c.range
"servlet-api" | "" | "[5.0,)"
"spring-boot" | "" | "[4.0,)"
"spring-framework" | "" | "[6.1,)"
"spring-security" | "" | "[6.5,)"
```

`Version` (in `core`) parses versions as jars write them (`5.3.31`, `5.2.0.RELEASE`, `6.0.0-M1`, `7.0.0-SNAPSHOT`) and orders the numeric parts, then the qualifier (`-SNAPSHOT` before `-M1` before `-RC1` before the release).
`VersionRange` is a Maven-style range (`[5.7,6.0)`, `[6.0,)`, `(,6.0)`, `[5.3.31]`); membership looks at the numeric part only, so a pre-release of 6.0 is in `[6.0,7.0)`.

### Vocabulary: names that moved

A `Symbol` (in `core`) is a version-independent name for something Spring code uses: a type (`TypeSym`), a method (`MethodSym`), a configuration property (`PropertySym`) or a classpath resource (`ResourceSym`).
Each lists its `Candidate` spellings, each with the range of a component's versions it is expected in.
The tables are in `spring/src/main/java/dev/crain/bjteprobe/spring/vocabulary/` (`SpringFramework`, `SpringBoot`, `SpringSecurity`, `SpringWeb`, `JakartaEe`, `Jackson`, …), written with the helpers in `Spell`:

```java
// @Inject: javax before Framework 7.0, jakarta from 6.0.
public static final TypeSym INJECT = type("jakarta.inject.Inject",
        before("javax.inject.Inject", SPRING_FRAMEWORK, "7.0"),
        since("jakarta.inject.Inject", SPRING_FRAMEWORK, "6.0"));
// @Named as a component: javax before 6.0, again from 6.1 until 7.0, jakarta from 6.0.
public static final TypeSym NAMED = type("jakarta.inject.Named",
        before("javax.inject.Named", SPRING_FRAMEWORK, "6.0"),
        between("javax.inject.Named", SPRING_FRAMEWORK, "6.1", "7.0"),
        since("jakarta.inject.Named", SPRING_FRAMEWORK, "6.0"));
```

`moved(..)` writes a type that changed package at a release.
A spelling dropped and brought back gets one candidate per range (`between`).
Each range bound names the release that made the change, checked with `javap` against the jars or with `git grep` across Spring's tags, often with a comment recording the check (see `SpringSecurity.PATH_PATTERN_REQUEST_MATCHER`); a comment marks a bound whose exact release is unverified.
A symbol is keyed to the component that reads it: `@RolesAllowed` to Security, which reads it, not to the Framework.

A `Vocabulary` resolves a symbol for one scan.
It looks at the classpath first, because real classpaths mix versions (Boot 4 with its Jackson 2 module, Boot 2.7 with Security 5.8); versions decide only when the classpath can't.
The result (`Resolved`) says how it knows: found, absent, chosen from the detected versions, or every candidate that might apply when the versions are unknown.
Strategies, grammars and functions name symbols, never class names.

### Fact strategies: the same API meaning something else

When a release changes what Spring does, rather than what it is called, the relation gets one `FactStrategy` per behaviour, each with an `Applicability` (in `core`):

- `InRange(component, range)`: the component is at a version in the range;
- `Present(symbol)` / `Absent(symbol)`: a spelling is or isn't on the classpath.

Which config-document activation keys Boot honours is an example (`ProfileActivationStrategies`):

```java
private static final VersionRange LEGACY_READ = VersionRange.between("2.4", "3.0");

/** Boot 2.4 to 2.7: both keys, the old one deprecated. */
public static final FactStrategy WITH_LEGACY_KEY = FactStrategy.of("profile-activation.with-legacy-key",
        Applicability.inRange(SpringComponents.SPRING_BOOT, LEGACY_READ), List.of(ConfigFacts.ACTIVATION_KEY), …);

/** Boot 3.0 and later: only on-profile; spring.profiles in a document stops the application starting. */
public static final FactStrategy ON_PROFILE_ONLY = FactStrategy.of("profile-activation.on-profile-only",
        Applicability.inRange(SpringComponents.SPRING_BOOT, VersionRange.atLeast("3.0")), …);
```

Every strategy whose applicability isn't FALSE runs, and the relation holds all their rows.
When the scan can't tell whether a strategy applies, it still runs, and its rows are `UNKNOWN` and carry the requirement they rest on as an assumption.
Strategies are registered in their area's part of `SpringSchema` (`schema.strategy(..)`); one strategy may produce several relations in one pass.

A query can ask what another version would do with `assuming version(component, version-or-range)`.
The classes are still the scanned ones; only the choice of strategies changes, and a `HYPOTHETICAL_VERSION` warning says so:

```
with domain spring {
// What the scan detected, and how sure it is.
from component c select c.name, c.version, c.range

// Which config-document activation keys this Boot honours: a version fact.
from activationKey k select k.key, k.status

// The same fact, for a Boot the scan wasn't built with.
from activationKey k select k.key, k.status assuming version("spring-boot", "2.7.0")
}
```

```
$ bprobe --sources boot-4.2.classpath --query-file versions.query
…
from activationKey k
select k.key, k.status
-- 2 rows, complete: k.key | k.status
"spring.config.activate.on-profile" | "HONOURED"
"spring.profiles" | "REJECTED"

from activationKey k
select k.key, k.status
assuming version("spring-boot", "2.7.0")
-- 2 rows, complete: k.key | k.status
"spring.config.activate.on-profile" | "HONOURED"  assuming version("spring-boot", "2.7.0")
    because profile-activation.with-legacy-key applies only under the assumed version @ -
"spring.profiles" | "HONOURED"  assuming version("spring-boot", "2.7.0")
    because profile-activation.with-legacy-key applies only under the assumed version @ -
diagnostic WARNING HYPOTHETICAL_VERSION: The scan has spring-boot 4.2.0, but the statement assumes version("spring-boot", "2.7.0"): strategies are chosen for the assumed version, and the classes are still the scanned ones @ -
```

A range that spans the change leaves both strategies undecided, so both run and every row says what it assumes:

```
$ echo 'with domain spring { from activationKey k select k.key, k.status assuming version("spring-boot", "[2.7,3.5)") }' \
    | bprobe --sources boot-4.2.classpath
…
-- 4 rows, complete: k.key | k.status
"spring.config.activate.on-profile" | "HONOURED"  [UNKNOWN]  assuming version("spring-boot", "[3.0,)")
    because profile-activation.on-profile-only applies only if version("spring-boot", "[3.0,)") @ -
"spring.profiles" | "REJECTED"  [UNKNOWN]  assuming version("spring-boot", "[3.0,)")
    because profile-activation.on-profile-only applies only if version("spring-boot", "[3.0,)") @ -
"spring.config.activate.on-profile" | "HONOURED"  [UNKNOWN]  assuming version("spring-boot", "[2.4,3.0)")
    because profile-activation.with-legacy-key applies only if version("spring-boot", "[2.4,3.0)") @ -
"spring.profiles" | "HONOURED"  [UNKNOWN]  assuming version("spring-boot", "[2.4,3.0)")
    because profile-activation.with-legacy-key applies only if version("spring-boot", "[2.4,3.0)") @ -
diagnostic WARNING HYPOTHETICAL_VERSION: …
diagnostic INFO UNVERIFIED_VERSION: The scan can't tell whether [profile-activation.on-profile-only, profile-activation.with-legacy-key] apply to activationKey, so their rows are UNKNOWN and say what they assume @ -
```

`spring/src/test/resources/queries/autoconfig.query` does the same for auto-configuration registration (`spring.factories` before Boot 3.0, the `AutoConfiguration.imports` file after).

### Grammars: idioms that changed

The security DSLs changed shape across generations (`antMatchers` to `requestMatchers`, `authorizeRequests` to `authorizeHttpRequests`, the `and()` chain to lambdas).
The typed grammars in `spring/src/main/java/.../spring/grammar` recognise every generation's methods through `MethodSym`s, and their effects record what differs as typed fields (`Authorize(Api)`, `Match(MatcherKind, …)`), so the 2.7, 3.5 and 4.2 traces of the same configuration have equal effects once those fields are left out.
A method a release removed has a `before` bound and never matches after it.
Access rules follow the same bounds: `hasAllRoles` and `hasAllAuthorities` are rules from Security 7.0, and the expression API's `hasIpAddress` before 7.0.
`not()` (on the expression `AuthorizedUrl` before 7.0, on the manager one from 6.3) sets a flag that negates the rule after it, as Security does, so a second `not()` changes nothing: `not().not().hasRole("A")` is one negated rule.
A call the grammar doesn't recognise after `not()` returns the same `AuthorizedUrl` with the flag still set, so the step is opaque in the `NEGATED` state and the rule that follows is still negated.

## Adding a new Spring generation

A new Boot, Framework or Security release can't break the build, since the engine doesn't link Spring.
It can only change what the scanned jars contain, and the goldens catch every such change.
Supporting it takes four steps.

### 1. Add the fixture

1. Add the version to `gradle/libs.versions.toml` (`boot43 = "4.3.0"`).
2. Copy the nearest generation (`cp -r fixtures/boot-4.2 fixtures/boot-4.3`).
   Point `fixture { boot(..) }` at the new version and set each source set's `release` to what the generation targets.
   `settings.gradle.kts` picks up every `fixtures/*` with a build file.
3. Keep every scenario (the same packages and the same behaviour), written in the new generation's idiom.
   If the release deprecates an idiom, keep a source set or a class that still uses it while it compiles: the matrix is only as good as the idioms it holds.

### 2. Run the matrix

```sh
./gradlew build                  # fails: the new fixture has no goldens yet
./gradlew build -PupdateGolden   # writes them under */src/test/resources/golden
```

Never accept a new golden without reading it.
Diff it against the previous generation's:

```sh
diff spring/src/test/resources/golden/vocabulary/boot-4.2.txt spring/src/test/resources/golden/vocabulary/boot-4.3.txt
diff spring/src/test/resources/golden/queries/beans/boot-4.2.txt spring/src/test/resources/golden/queries/beans/boot-4.3.txt
```

Every difference is either an expected change or one of the cases below.

### 3. Read the differences

| Golden | What a difference means | Where to fix it |
|---|---|---|
| `platform/` | A component's version is missing or wrong | `SpringComponents` (artifact names), `SpringPlatform` |
| `vocabulary/` | A symbol is `ABSENT` that should be there: a class or method moved or was renamed | Add a candidate in `spring/.../vocabulary/*` with `moved`, `since` or `before`. Every strategy and grammar using the symbol follows |
| `vocabulary/` (test `noCandidateIsPresentOutsideItsExpectedRange`) | A range in the tables is wrong | Fix the bound using the release that made the change; check it in the jar (`javap`) or with `git grep` across Spring's tags. A spelling dropped and brought back gets one candidate per range (`between`) |
| `annotations/`, `queries/beans/`, `queries/environment/`, `queries/autoconfig/`, `queries/web/`, `queries/handlers/` | The same API means something else: for handlers, a mapping combined, a parameter bound or a body written differently | Read it from the jars first (annotation defaults, meta-annotations, configuration metadata). Otherwise add a fact strategy, below |
| `grammar/`, `queries/grammar/` | A DSL call shows `(kept)`, `(opaque)` or `(dropped)` where the previous generation's was recognised, or the effects differ in more than their version fields (an `Api`, a `MatcherKind`) | Add a `MethodSym` to the vocabulary and a transition to the grammar in `spring/.../grammar`, with a typed effect |
| `queries/endpoints/`, `queries/security-endpoints/`, `queries/security-findings/` | A consumer's answer moved: a chain, a rule, a binding or a call through a proxy resolved differently. These compose the goldens above, so read those first | Fix the primitive the answer rests on, never the query file; change a query file only where the language now says it better |
| `bodies/`, `flow/`, `summaries/` | The compiler emits a new shape (a new `invokedynamic` bootstrap, a new desugaring) | `Lifter` normalisations in `code-classfile`, or a `MethodModel` for a new library method. `LifterCorpusTest` and `DataflowCorpusTest` lift and analyse every method on the new classpath |

**When the "how" of a fact changes, add a strategy; don't edit one.** Give the new behaviour a strategy whose range starts at the release that changed it, and end the old strategy's range there.
The existing generations keep their rows, and their goldens prove it.

### 4. Check before you commit

- `./gradlew build` passes without `-PupdateGolden`.
- Every golden difference is understood.
  For a moved symbol, the old generations' goldens don't change.
- Each new range bound names the release that changed it, with a comment if the exact release is unverified.
- The fixture scenario for anything you fixed is in the new fixture, so the next generation is checked against it.

See [extending](extending.md) for the SPIs behind this, and [contributing](../CONTRIBUTING.md) for the build and the golden workflow.
