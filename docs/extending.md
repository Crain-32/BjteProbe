# Extending BjteProbe

BjteProbe's engine knows plain Java.
Everything BjteProbe knows about a framework or library comes from **domains**: modules that extend the engine through a few service-provider interfaces, found with `java.util.ServiceLoader`.
The spring domain and the library domains are such extensions; none of them is part of the engine.
This page describes each SPI, then walks through adding a library domain, using the real `jackson` module as the example.
What a domain is, and what the shipped ones provide, is in [domains.md](domains.md); the build, the fixture matrix and the goldens are in [CONTRIBUTING.md](../CONTRIBUTING.md).

## The service-provider interfaces

Each SPI is an interface listed, one implementation per line, in `src/main/resources/META-INF/services/<interface>` of the module that provides it.
The `bprobe` jar concatenates every module's service files (`cli/build.gradle.kts`), so a module on the classpath is all it takes.

| Interface | Defined in (engine) | Registered implementations (domains, and the code built-in) |
|---|---|---|
| `dev.crain.bjteprobe.query.schema.SchemaProvider` | `query` | `codequery.CodeSchema`, `spring.SpringSchema`, `jackson.JacksonSchema`, `servlet.ServletSchema`, `validation.ValidationSchema`, `jpa.JpaSchema`, `springdata.SpringDataSchema` |
| `dev.crain.bjteprobe.codequery.LiveCodeContributor` | `code-query` | `spring.flow.SpringLiveCode`, `jackson.JacksonLiveCode`, `servlet.ServletLiveCode`, `validation.ValidationLiveCode`, `jpa.JpaLiveCode`, `springdata.SpringDataLiveCode` |
| `dev.crain.bjteprobe.codequery.DispatchContributor` | `code-query` (its answers feed `code.calls.CallGraph`) | `spring.flow.SpringDispatch` |
| `dev.crain.bjteprobe.query.schema.Primer` | `query` | `spring.flow.CallSiteIndex` |
| `dev.crain.bjteprobe.code.input.PlatformDetector` | `code` | `spring.platform.SpringPlatformDetector` |

(Implementation names are relative to `dev.crain.bjteprobe`.)
Fact strategies, functions and vocabulary symbols are not services of their own: a `SchemaProvider` registers them.

### `SchemaProvider`

```java
public interface SchemaProvider {
    void contribute(Schema.Builder schema);
}
```

`Schema.installed()` builds one schema from every provider on the classpath.
What a provider registers on the `Schema.Builder` itself is a **built-in**, in scope in every query; only `CodeSchema`, the code built-in, does that.
Everything else goes under a domain: `schema.domain("spring.beans")` returns a `Schema.Area`, which registers

- `relation(RelationDef)` and the `strategy(FactStrategy)`s that give its rows;
- `function(Fn1)`, `function(Fn2)` or `function(FunctionDef)`; `definition(Def)` for a Java DSL definition;
- `assumption(AssumptionDef)`, `setting(SettingDef)`, `flow(FlowDef)`, `type(QType)`;
- `navigation(MultiAttr)`: an attribute added to a type the domain doesn't own (`t.annotation` on `Type`);
- `variant(Variant)` and `family(Family)`: variants of an entity type (the grammars of `trace`);
- `word(SettingDef, String)`: a word for another's setting (`Beans` for `scope`);
- `implies(MultiAttr, MultiAttr)`: what a built-in navigation means where this domain is in scope, read by a getter of the domain's own;
- `shapes(MultiAttr)`: that the domain shapes a built-in navigation through an SPI, not a getter (`m.callers`, the call graph reversed, follows the domain's `DispatchContributor`), so a print of a query that uses it names the domain;
- `reads(..)`: which partitioned relations the name registered just before reads, so a statement shows their problems (the test build sets `bjteprobe.checkReads` and fails on an undeclared read);
- `includes(String... paths)`: the domains this one brings in for `ignoreDeadCode` (`schema.domain("spring").includes("jackson", …)`);
- `symbols(..)`, `attributes(..)`, `matcher(..)` and `component(..)`, which belong to no domain: a symbol's attributes and what `==` means between two types hold wherever the types are.
  The types `attributes(..)` and `matcher(..)` use are registered under the area's domain, though, as `type(..)` would register them, so a query names those types only where that domain is in scope.

Relations, functions and definitions share one namespace per domain; settings, assumptions and type names must be unique across domains, and no domain may take a built-in's name.
The schema checks these when it is built, and fails on a strategy that produces an unregistered relation.

### `FactStrategy` and `Applicability`

A relation's rows come from its strategies: one way of extracting facts, for the versions where it applies.

```java
public interface FactStrategy {
    String id();
    Applicability applicability();
    List<RelationDef<?>> produces();
    void extract(Extraction extraction);
    default List<SettingDef<?>> settings() { return List.of(); }
    default List<Applicability.InRange> covers() { return List.of(); }

    static FactStrategy body(String id, Applicability.InRange versions, List<RelationDef<?>> produces, Consumer<Extraction> extract);
    static FactStrategy of(String id, Applicability applicability, List<RelationDef<?>> produces, Consumer<Extraction> extract);
    static FactStrategy of(String id, Applicability applicability, List<RelationDef<?>> produces, List<SettingDef<?>> settings,
            Consumer<Extraction> extract);
}
```

`Applicability` (in `core`) is a list of requirements that must all hold: `Applicability.InRange(Component component, VersionRange range)`, `Applicability.Present(Symbol symbol)` and `Applicability.Absent(Symbol symbol)`, built with `Applicability.inRange(..)`, `Applicability.present(..)` and `and(..)`; `Applicability.ALWAYS` has none.
Every strategy whose applicability isn't FALSE runs, and their rows are combined:

- **TRUE:** the strategy runs and its facts stand.
- **UNKNOWN** (the platform can't tell): it runs anyway, and each fact becomes UNKNOWN, carrying the undecided requirement as an assumption (`version("spring-boot", "[2.4,3.0)")`).
- **FALSE:** it doesn't run.

A strategy may produce several relations from one pass, and runs once per scan and version context.
`extract` adds rows with `Extraction.add(relation, fact)`, reads other relations with `rows(..)`, and reports problems with `diagnose(..)` and `partial()`: a problem in the scanned code is a diagnostic, never an exception.
A strategy that is its relations' **body** for some versions declares them (`covers()`, or `FactStrategy.body(..)`), which is what `NO_BODY` reads (see [domains.md](domains.md)).

When the "how" changes in a release, add a strategy whose range starts there and end the old one's there; don't edit the old one to branch on the version.
`AutoConfigFacts` (`spring/src/main/java/dev/crain/bjteprobe/spring/autoconfig/`) is a small real example: one relation, three strategies.

```java
public static final RelationDef<Registration> REGISTRATION = RelationDef.of("registration", Registration.TYPE);

/** Boot 2.7 and later: META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports. */
public static final FactStrategy IMPORTS_FILE = FactStrategy.of("auto-config.imports-file",
        Applicability.inRange(RegistrationFiles.IMPORTS.component(), RegistrationFiles.IMPORTS.expected()), List.of(REGISTRATION),
        extraction -> RegistrationFiles.imports(extraction.scan().require(CodeIndex.class))
                .forEach(entry -> add(extraction, entry, Mechanism.IMPORTS_FILE)));
```

`SPRING_FACTORIES` covers the versions before Boot 3.0 that read `spring.factories`, and `SPRING_FACTORIES_IGNORED` the versions after, where it adds no row and warns `IGNORED_REGISTRATION` instead.
`SpringSchema` registers all three under `spring.autoconfig`.

### Functions

A function is an `Fn1` or `Fn2` handle, registered with `Area.function(..)`:

```java
public static <A, R> Fn1<A, R> of(String name, QType<R> result, String param, QType<A> type,
        BiFunction<A, FunctionContext, Fact<R>> body);
public Fn1<A, R> covering(Applicability.InRange... versions);
```

`covering(..)` declares the versions its body is for, as a strategy's `covers()` does.
For example, in `Roles`:

```java
public static final Fn1<String, Role> ROLE = Fn1.of("role", Role.TYPE, "name", Prim.STRING, Roles::role).covering(SECURITY);
```

A function reads facts through its `FunctionContext`, never the version: what differs by version is in the facts it reads.

### Vocabulary tables

Code never spells a library class name.
It names a **symbol** (`core`'s `Symbol`: `TypeSym`, `MethodSym`, `PropertySym`, `ResourceSym`), whose `Candidate`s are the spellings it has had, each with the component and version range it is expected in:

```java
public record Candidate(String name, Component component, VersionRange expected) { … }
```

A scan's `Vocabulary` resolves a symbol to the spellings present on the classpath first, and falls back on the versions only where the classpath can't tell (real classpaths mix generations).
Spring's tables are under `spring/src/main/java/dev/crain/bjteprobe/spring/vocabulary/`, written with the helpers in `Spell` (`always`, `since`, `before`, `between`, `moved`), and registered with `schema.symbols(SpringVocabulary.symbols())`; that registration is what lets a query write `@RestController`, and what the vocabulary goldens check against real jars.
A library module keeps its own table (`JacksonVocabulary`); its contributor reads it through `LiveCode.Round.names(symbol)`.
No library domain registers its table, so a query can't name its symbols: `jackson.TypeReference` in a query is a literal class name, not the symbol ([type names and symbols](query-language.md#type-names-and-symbols)).

### Grammars

A builder DSL (`HttpSecurity`, `RouterFunctions.route()`, `RestClient.builder()`) is modelled as a grammar in `spring/src/main/java/dev/crain/bjteprobe/spring/grammar/`: states, transitions on vocabulary `MethodSym`s, and a typed effect per transition.
The dataflow tracer (`dataflow`'s `Tracer`) runs each grammar over the application's methods, and the spring domain registers each grammar as a variant of `trace`'s rows, its attributes as readings of its effect.
A new idiom is a new `MethodSym` and a new transition.
For calls a state has no transition for, pick an `Unrecognised` policy in `g.unrecognised(..)`; `Unrecognised.keepSelf(otherwise)` suits a builder whose unknown methods return the builder itself (see [architecture](architecture.md) for how the tracer decides that).

### `LiveCodeContributor`

```java
public interface LiveCodeContributor {
    String domain();
    void contribute(LiveCode.Round round);
}
```

A domain's extension of `ignoreDeadCode`'s entry points (see [domains.md](domains.md)).
`domain()` is the path of a domain a `SchemaProvider` registers; the contributor runs only under `ignoreDeadCode`, and only where that domain (one of its areas, the namespace above it, or a domain that includes it) is in scope.
`contribute` is called once the walk from the engine's own entry points stops, and again after every further stop, until no contributor adds anything.

`LiveCode.Round` gives `facts()` (the scan's facts), `index()` (the `CodeIndex`), `first()`, `reachedSince()` and `classesSince()` (what was reached since this contributor's last call), `names(Symbol)` (a symbol's spellings on this classpath) and `reached(MethodRef)`; and takes `entry(MethodRef)` (an entry point), `made(TypeName)` (a class something makes: every method of it and its application supertypes is reached) and `everything(String reason)` (nothing is dead).
One instance serves every scan, so a contributor keeps no state; what it has seen is the round's.
`codequery.JavaBeans.bind(round, type, extra)` makes a bound type whole, with its subtypes and its properties' types, for a contributor whose library binds objects.

Nothing in the text DSL defines a contributor; a query sees only its effect.

### `DispatchContributor`

```java
public interface DispatchContributor {
    String domain();
    Object key(FunctionContext context);
    Optional<Dispatch.Targets> targets(CallSite call, FunctionContext context);
}
// in code: dev.crain.bjteprobe.code.calls
public interface Dispatch {
    Optional<Targets> targets(CallSite call);
    record Targets(Fact<List<MethodRef>> methods) {}
}
```

A domain's answer to which methods a call may run, for the engine's one call graph (`code.calls.CallGraph`), which the code built-in's `reaches(a, b)` walks; the graph and the walk are the engine's.
The graph lives in `code`, which knows no query types: a statement binds the contributors it has in scope to its context as one `Dispatch` (`codequery.CallGraphs.dispatch`), and `CallSite` is a `code` type (`code.calls.CallSite`).
It runs where its `domain()` is in scope, chosen as a `LiveCodeContributor` is, and is asked about each `invokevirtual`, `invokeinterface`, `invokespecial` and `invokestatic` in code the walk reaches.
An answer lists every method the call may run, and may list some it can't; a contributor that can't list them all answers empty, which leaves the call to the class hierarchy.
`methods` is TRUE where each listed method may run (with an `AMBIGUOUS` note where they are branches of one choice), UNKNOWN with the reason where each may or may not, with the assumptions it rests on.
`key` is what the answers depend on besides the scan (the settings it reads, through `context` so a result names them, and the assumptions where it reads them): the walk is memoised by it.
Where two contributors answer one call, the call runs what both list, so a domain only ever narrows what a call runs.
A dispatch that reads partitioned relations declares them for `CodeFunctions.REACHES` with `Schema.Builder#reads`.

### `Primer`

```java
public interface Primer {
    String domain();
    String query();
    Job start();

    interface Job {
        boolean step(FunctionContext context, BooleanSupplier stop);
        int done();
        int total();
    }
}
```

A primer builds ahead of time what a domain's statements would otherwise build on first use, so a front end can prime a scan (`Queries.prime(scan)`) knowing nothing of the domain.
`query()` is a statement, checked inside `with domain <domain()>`, whose context the prime runs in: the memos it fills are keyed by that context, so a later statement finds them.
`start()` returns a job the scan's evaluator runs in steps (the **indexing**), under the scan's lock, stopping between units of work when `stop` says so; afterwards `query()` is run once and dropped (the **warming**), unless a statement from the query has already started on the scan.
The spring domain's `CallSiteIndex` primes the call-site index behind `targets(c)`, `proxied(c)`, `advice(c)`, `flow` and `m.callers`, with the query `from method m, m.calls c select targets(c)`.
`bprobe --tui` primes each scan in the background.

### `PlatformDetector`

```java
public interface PlatformDetector {
    Optional<Platform> detect(Input input, TypeReferences references);
    default int priority() { return 0; }
}
```

A detector says which components and versions a scanned input has, which classes are on its classpath and whether its libraries are complete; empty when it doesn't recognise the input.
`PlatformDetectors.detect(input, references)` asks the installed detectors highest `priority()` first, then by class name; the first that recognises the input decides, and the others that recognised it are named in a `PLATFORM_DETECTORS` info.
With none, the scan gets a bare platform (no components, classes present where the input or the JDK has them) and a `NO_PLATFORM` warning; queries still run.
Spring's detector (`SpringPlatformDetector`, wrapping `SpringPlatform.detect`) also detects the components the library domains gate on (`jackson2`, `jackson3`, `servlet-api`, …).

## Adding a library domain: the `jackson` module

`jackson/` is a complete library domain: it tells `ignoreDeadCode` what Jackson calls by reflection.
It registers no relation or function, but the steps are the same for a domain that does.

### 1. The module

`jackson/build.gradle.kts`:

```kotlin
plugins {
    id("bjteprobe.java-conventions")
}

dependencies {
    api(project(":code-query"))
    testImplementation(project(":testkit"))
}
```

A library module depends on `code-query` only (and through it `query`, `code` and `core`), never on `spring`: it knows plain Java and its own library.
Add it to the module list in `settings.gradle.kts`, before the modules that use it:

```kotlin
listOf("core", "query", "code", "code-query", "code-classfile", "dataflow", "jackson", "servlet", "validation", "jpa", "spring-data", "spring", "testkit", "cli")
```

### 2. The vocabulary

`JacksonVocabulary` lists, as `TypeSym`s, what the domain reads: the annotations Jackson reads on a property's methods (`MEMBER_ANNOTATIONS`), the annotations whose class values Jackson makes (`CLASS_ANNOTATIONS`), the mappers (`MAPPERS`), `TYPE_REFERENCE` and Boot's `JSON_COMPONENT`.
Jackson 2 (`com.fasterxml.jackson.databind`) and Jackson 3 (`tools.jackson.databind`) share `com.fasterxml.jackson.annotation`, so each symbol lists both spellings:

```java
private static TypeSym databind(String id, String suffix) {
    return type("jackson." + id, candidate("com.fasterxml.jackson.databind." + suffix, JACKSON2), candidate("tools.jackson.databind." + suffix, JACKSON3));
}
```

### 3. The schema provider

`JacksonSchema` registers the domain, so a query may name it (`with domain jackson`) and another domain may include it:

```java
public final class JacksonSchema implements SchemaProvider {
    public static final String DOMAIN = "jackson";

    @Override
    public void contribute(Schema.Builder schema) {
        schema.domain(DOMAIN);
    }
}
```

A domain that exports names registers them here, on the area: `schema.domain(DOMAIN).relation(..).strategy(..).function(..)`, with its strategies gated by an `Applicability` on the library's components.
A domain path is names joined by dots, so a name with a hyphen (Spring Data) is written `springData`.

### 4. The facts: a live-code contributor

`JacksonLiveCode implements LiveCodeContributor`, with `domain()` returning `JacksonSchema.DOMAIN`.
On each call it looks at the classes reached since its last call: each class value of a `CLASS_ANNOTATIONS` annotation on them is made; the nested classes of a `@JsonComponent`/`@JacksonComponent` class are made; a `TypeReference` subclass's type argument is bound.
Then, in the methods reached since, a class literal passed to a mapper call (`mapper.readValue(json, Dto.class)`) is bound.
Binding is a public rule, so the library that hands Jackson its types can call it:

```java
public static void bound(LiveCode.Round round, GenericType type) {
    Set<String> members = names(round, JacksonVocabulary.MEMBER_ANNOTATIONS);
    JavaBeans.bind(round, type, method -> creator(method) || method.annotations().stream().anyMatch(annotation -> members.contains(annotation.type().binaryName())));
}
```

Spring's contributor calls `JacksonLiveCode.bound(..)` for a handler's `@RequestBody` and response types, which Spring's message converters give Jackson.
Every name comes from a vocabulary symbol through `round.names(..)`, never a literal.

### 5. The services

`jackson/src/main/resources/META-INF/services/dev.crain.bjteprobe.query.schema.SchemaProvider`:

```
dev.crain.bjteprobe.jackson.JacksonSchema
```

`jackson/src/main/resources/META-INF/services/dev.crain.bjteprobe.codequery.LiveCodeContributor`:

```
dev.crain.bjteprobe.jackson.JacksonLiveCode
```

### 6. Inclusion by spring

`spring` depends on the module (`api(project(":jackson"))` in `spring/build.gradle.kts`) and includes the domain, so `with domain spring, ignoreDeadCode` runs jackson's contributor too:

```java
schema.domain("spring").includes(JacksonSchema.DOMAIN, ServletSchema.DOMAIN, ValidationSchema.DOMAIN, JpaSchema.DOMAIN, SpringDataSchema.DOMAIN);
```

`cli` depends on `spring`, so the module and its service files are in `bprobe`.

### 7. Tests and goldens

The library modules' rules need a Spring application to show, so their tests are in spring's test source set and run over every fixture of the matrix:

- `spring/src/test/java/dev/crain/bjteprobe/spring/flow/LiveCodeContributorTest.java` checks that each module's contributor is installed and which contributors each `with domain` runs (`jackson` alone runs jackson's only).
- `LiveDomainsFixtureTest` runs `targets(c)` on `fixture.ignores.domains`, the `ignores` source set of every fixture (`fixtures/boot-*/src/ignores/java/fixture/ignores/domains/`), off and under `ignoreDeadCode`, in text and Java: each `Json*Port` there is reached only through a Jackson mechanism (a setter, a getter, a creator, a nested type, a `@JacksonComponent`'s serializer), and must stay.
- `LiveDomainsTest` compiles a small application per case against each generation's libraries and checks each library domain's rule runs where its domain is in scope and not elsewhere.

There is no Jackson-specific golden; the `ignores` source set's classes are in the `code-classfile` and `dataflow` goldens like every fixture's.
A domain that registers relations gets query goldens: add a query file under `spring/src/test/resources/queries/` (or the module's own), run `./gradlew test -PupdateGolden`, and read every golden diff ([CONTRIBUTING.md](../CONTRIBUTING.md)).

```console
$ ./gradlew :spring:test --tests 'dev.crain.bjteprobe.spring.flow.LiveCodeContributorTest' --tests 'dev.crain.bjteprobe.spring.flow.LiveDomainsFixtureTest'
```

### 8. Using it in a query

On the Boot 4.2 fixture's `ignores` source set (make its `.classpath` file with the recipe from [Running the examples](writing-queries.md#running-the-examples), `s=ignores` and the file named `build/boot-4.2-ignores.classpath`), `Target#run()` calls `port.go()` on a field set by hand-made objects.
Under `with domain spring, ignoreDeadCode`, the ports made only in dead code drop, and `JsonComponentPort`, made only in a `@JacksonComponent`'s nested serializer that Jackson's rule makes live, stays:

```console
$ echo 'with domain spring, ignoreDeadCode { from method m, m.calls c where m == fixture.ignores.domains.Target#run() select targets(c) }' \
    | bprobe --sources build/boot-4.2-ignores.classpath
from method m, m.calls c
where m == fixture.ignores.domains.Target#run()
select targets(c)
-- 1 row, complete, under ignoreDeadCode, scope App: targets(c)
[fixture.ignores.domains.BeanPort#go(), fixture.ignores.domains.ConfigImportPort#go(), fixture.ignores.domains.FormSetterPort#go(), fixture.ignores.domains.JsonComponentPort#go(), fixture.ignores.domains.JsonCreatorPort#go(), …]
    …
    because Target.port is assigned a new JsonComponentPort in fixture.ignores.domains.Makes#jsonComponent(), which makes a Target itself, with new: an object made with new, not a bean, so never proxied @ f.i.d.Target#run:15
    …
```

`with domain jackson` on its own runs only jackson's contributor, but `targets(c)` is the spring domain's, so in text the domain is used through `spring`:

```console
$ echo 'with domain jackson, ignoreDeadCode { from method m, m.calls c where m == fixture.ignores.domains.Target#run() select targets(c) }' \
    | bprobe --sources build/boot-4.2-ignores.classpath
<stdin>:1:119: error UNKNOWN_FUNCTION: There is no function or definition named targets here: targets is in domain spring (spring.dataflow): add 'with domain spring'
  with domain jackson, ignoreDeadCode { from method m, m.calls c where m == fixture.ignores.domains.Target#run() select targets(c) }
                                                                                                                        ^^^^^^^^^^
```

## Where Spring knowledge belongs

Only the fact layer knows which version of a library it is looking at; functions and queries are never written for a version.
Put what you know about Spring (or any library) in one of these places:

- **a vocabulary table**, for a class or method name and the versions it exists in;
- **a grammar**, for the shape of a builder DSL;
- **a `FactStrategy` with an `Applicability`**, for a fact whose derivation changes between releases.

Never put a fully-qualified class name in a string constant, in the engine or in a domain, and never check a version above the fact layer.
[spring-versions.md](spring-versions.md) describes supporting a new Spring generation, and [CONTRIBUTING.md](../CONTRIBUTING.md) the rest of the workflow.
