# Architecture

This page explains how BjteProbe works: what a query reads, what a result carries, how the modules fit together, how compiled code becomes something a query can ask about, and how the engine stays fast enough to use interactively.
For the language itself see [query language](query-language.md); for the Spring knowledge, [domains](domains.md); for adding knowledge, [extending](extending.md); for numbers, [performance](performance.md); for what it gets wrong, [limitations](limitations.md).

## The engine and its domains

The **engine** is the part of BjteProbe that knows plain Java only: the code model, dataflow, the query language and its evaluator, and the code built-in (`type`, `method`, `field`).
Everything about a framework or library is a **domain**, an extension that plugs into the engine and registers its names with it: the spring domain (`spring`) and the library domains (`jackson`, `servlet`, `validation`, `jpa`, `springData`).
The engine never names a domain; it finds them on the class path (see [Modules](#modules) and [extending](extending.md)).

## Facts, functions and queries

BjteProbe has three layers.
The engine provides the layers and evaluates them; the domains fill them with relations, strategies and functions:

| Layer | What it is | Version-aware? | Written in |
|---|---|---|---|
| **Facts** | Typed relations extracted from a scan: beans, methods, annotations, properties, handlers, trace steps, ... | Yes. Fact strategies and their applicability live here, and only here | Java (`FactStrategy`) |
| **Functions** | Computations easier to write as code: merged-annotation lookup (`has`), environment resolution, SpEL evaluation, dataflow, `covers`/`overlaps` | No. A function that behaves differently per version reads a fact | Java (`Fn1`, `Fn2`), or the text DSL (`def`) |
| **Queries** | Selection over facts and functions | No | The text DSL or the [Java DSL](java-dsl.md), one syntax tree |

The dependency rule: facts use nothing above them; functions read facts, call other functions and may run queries; queries use both.
One evaluator with cycle detection keeps recursion between them safe.
A text `def` and a Java function share one call syntax, so a function can be prototyped in text and later ported to Java without changing its callers.

Names are grouped in **domains**.
The language's primitives (the `timeout` setting among them) and the code built-in (`type`, `method`, `field`, `reaches`, the `scope`, `flowDepth` and `ignoreDeadCode` settings) are always in scope; everything else belongs to a domain a query brings in with `with domain spring { ... }`.
See [domains](domains.md).

### Version-independent queries, version-specific facts

A query is checked once, independent of any scan: the domain fixes each name and its signature.
Each scan then binds the bodies.
A **fact strategy** (`FactStrategy`) is one way of extracting a relation, with an `Applicability`: the component versions it is right for.
On a scan:

- where the platform says a strategy applies (the normal case: exact versions read from the jars), it runs and its facts stand as they are;
- where the platform can only say UNKNOWN, it runs anyway, and its facts carry its requirement as an assumption (`version("spring-boot", "[2.4,3.0)")`).
  Strategies for different versions then give "TRUE under A, FALSE under B" rather than a merged answer;
- where it doesn't apply, it doesn't run.

A strategy may also declare the library versions it is the **body** for (`FactStrategy.covers`, `Fn1.covering`).
On a scan with the library at a version no body covers, the relation is partial with a `NO_BODY` warning naming the relation, the library and the version, and a function's value is undetermined.
On a scan without the library no body is needed: no rows, and complete, since an application without Spring Security has no security chains.

A version in a query's `assuming` narrows the detected platform before gating, so `assuming version("spring-boot", "3.2.0")` asks what a 3.2 application would do.
Only the behavioural strategies change; the classpath still holds the detected version's classes.
The facts of each version context are kept in a `FactStore` of their own.

Spring classes and members are named through a **vocabulary**: the engine defines symbols (`core/Symbol`) and resolves them, and each domain keeps its own tables (the spring domain's in `spring/vocabulary/*`).
A symbol lists its spellings with the versions each is expected in (`javax.servlet.Filter` before 5.0 of the servlet API, `jakarta.servlet.Filter` from 5.0), and `ClasspathVocabulary` resolves them against the scanned jars.
Queries write `@Transactional` or `Repository`, never a class name, so they don't depend on the version either.
How versions are detected and how a new Spring generation is added is in [spring versions](spring-versions.md).

## What a result carries

Every fact and every query row is a `Fact<T>` (`core/Fact.java`):

```java
record Fact<T>(T value, Tri truth, Completeness completeness, List<Evidence> evidence, SortedSet<Assumption> assumptions)
```

- **Truth** is `TRUE`, `FALSE` or `UNKNOWN`.
  Rows whose truth is FALSE are dropped.
  UNKNOWN rows are kept, with the reason as evidence: an UNKNOWN is always "unknown because ...", never a silent guess.
- **A value the engine can't determine** has no value (`Fact.undetermined()`, a `null`), never an in-band one such as `""`.
  Results print it as `UNKNOWN`, unquoted, in every column type, so the string `"UNKNOWN"` stays distinct, and comparing it with anything is UNKNOWN.
  A value that exists but may not hold is printed as the value with an `[UNKNOWN]` label.
- **Completeness** is `PARTIAL` when part of what decides the row is known to be missing: an unreadable class, a depth cut, an unmodelled call.
  A result is partial when anything it read was, so an empty partial result means "nothing found, but something may be hidden", not "nothing there".
- **Evidence** says why, nearest first, each with a location (`because @Order(3) on fixture.order.AnnotatedOrder`).
- **Ambiguity** is a kind of evidence: a note that a row holds on one branch of a choice the scan can't make, such as a call on a field where several beans could be injected.
  Such a row is TRUE in the sense of "may", printed with an `[AMBIGUOUS]` label; Java reads it with `Fact.ambiguous()`.
- **Assumptions** are the ones the row's truth relied on: those the query stated that settled it, and the applicability of strategies the platform couldn't decide.
  Not every assumption the query stated.

`exists` is TRUE if any row is TRUE, FALSE only if there are no rows and everything behind the answer is complete, and UNKNOWN otherwise.
Labels propagate through joins and function calls: a row's label is the union of what settled it, and for `a and b` that is false because `a` is, only `a`'s.

A statement's `Result` adds its completeness, its diagnostics (`INFO`, `WARNING`, `ERROR`, each with a stable code such as `FLOW_CUT` or `NO_BODY`), and the settings the answer depended on.
Here the files decide most beans' conditions, but no file activates a profile, so `@Profile("staging & !legacy")` is the runtime's to decide.
`configBeans()` is the definition in [writing-queries](writing-queries.md#definitions-and-imports), the beans declared in `fixture.config`, so the statement needs it before it:

```
from configBeans() b
where enabled(b)
select b.name
-- 10 rows, complete: b.name
"auditConfig"
"cloudOnlyService"  [UNKNOWN]
    because @Conditional is decided by the running application @ f.c.CloudOnlyService
…
"stagingBanner"  [UNKNOWN]
    because @Profile("staging & !legacy"): the config files activate no profiles, so the runtime decides which are active @ f.c.StagingOnlyConfig#stagingBanner
…
```

With `assuming config closed` the files are the whole configuration, the `default` profile is active, and the two staging beans drop out (8 rows).

### The configuration rule

Assumptions change what a result means, so they are written in the query (`assuming profiles("prod"), config closed`).
Without them, the engine reads the configuration files this way:

- The files decide what they say.
  A property they set decides `@ConditionalOnProperty`; profiles they activate (`spring.profiles.active` or `.include`) decide `@Profile`.
- A default written in the code decides too: a placeholder's default (`${app.x:5}` is `5` when no file sets `app.x`) and `@ConditionalOnProperty`'s `matchIfMissing`.
  The runtime could override them, as it could any value in the files; the evidence says the default was used.
- What the files leave unsaid is the runtime's.
  A property they don't set, read with no default, is UNKNOWN; so are profiles they don't activate, since deployments usually set them (`SPRING_PROFILES_ACTIVE`).
- SpEL follows the same rule: Spring resolves the placeholders first, so an expression's value carries the labels of the properties it read.
- `config closed` makes the files the whole configuration: a missing property is missing, and with no profiles activated the default profiles apply (`spring.profiles.default`, else `default`).
  `profiles(...)` sets the active profiles outright.

The [writing queries](writing-queries.md) guide covers assumptions in practice.

## Modules

`core`, `query`, `code`, `code-query`, `code-classfile` and `dataflow` are the engine.
The library modules and `spring` are domains: extensions that depend on the engine, never the other way round.

| Module | Contents | Depends on |
|---|---|---|
| `core` | `Fact`, `Tri`, `Completeness`, `Evidence`, `Assumption`, `Applicability`, versions and ranges, `Platform`, `Symbol` and `Vocabulary`, `Scan`, `Cancellation` | none |
| `query` | The language: lexer, parser, syntax tree, type checker, plans, evaluator, printer; the Java DSL; the schema registry (relations, functions, settings, assumptions, domains) filled by `SchemaProvider`s; the shared parsing toolkit (`query.syntax`); priming | `core` |
| `code` | The code model: `CodeIndex`, types, methods, fields, merged annotations, the SSA IR (`code.ir`), inputs and `PlatformDetector`; the call graph (`code.calls`: `CallSite`, `CallGraph` over a `Dispatch`, the `Reachability` walk) | `core` |
| `code-query` | The code built-in: the `type`, `method` and `field` relations, `==`/`===` against references, `reaches`, the dispatch SPI (`DispatchContributor`) bound into the call graph (`CallGraphs`), the `scope`, `flowDepth` and `ignoreDeadCode` settings, and live-code analysis (`LiveCode`, `LiveCodeContributor`) | `code`, `query` |
| `code-classfile` | Reads class files with the JDK's `java.lang.classfile` API: inputs (directories, jars, Boot jars, wars), `ClassFileCodeIndex`, and the bytecode-to-SSA `Lifter` | `code` |
| `dataflow` | Abstract values, intraprocedural dataflow, method summaries, call resolution, method models, `FlowSearch`, and builder grammars with their tracer | `code` |
| `jackson`, `servlet`, `validation`, `jpa`, `spring-data` | Domain modules, one per library, each registering its `LiveCodeContributor`: which of the application's code that library runs or binds, for `ignoreDeadCode` | `code-query` |
| `spring` | Domain module, the spring domain: fact strategies for platform, annotations, environment, SpEL, auto-configuration, beans, web, security and grammars; its functions; `flow`; the vocabulary; its `Primer` and `PlatformDetector` | `code`, `code-query`, `dataflow`, `query`, the five library modules; SnakeYAML |
| `testkit` | Test support: the fixture matrix, golden files | JUnit, AssertJ |
| `cli` | `bprobe`: the one-shot command and the TUI (see [cli](cli.md)) | `spring`, `code-classfile`, `query`; Lanterna |

```text
               core
              /    \
         query      code ----------------+
            \      /   \                  \
           code-query   dataflow     code-classfile
               |            |              |
  jackson, servlet,         |              |
  validation, jpa,          |              |
  spring-data               |              |
               \            |              |
                 spring ----+              |
                    \                      |
                     cli ------------------+
```

Each line joins a module (above) to one that depends on it (below); `spring` also depends on `query`, `code` and `code-query` directly, and `cli` on `query`.

Every module's tests use `testkit`.
The only runtime dependencies outside the JDK are SnakeYAML (YAML configuration files) and Lanterna (the TUI); see [third-party notices](../THIRD-PARTY.md).
The engine needs JDK 25.

The engine never loads or runs scanned classes.
It finds its domains with `ServiceLoader`, through five service-provider interfaces a domain implements: `SchemaProvider` (names), `LiveCodeContributor` (live code), `DispatchContributor` (what a call runs, for `reaches`), `Primer` (priming) and `PlatformDetector` (versions).
A front end that puts `spring` on its class path gets the spring domain and the library domains it includes without naming them.
See [extending](extending.md).

## The code model

`CodeIndex` (`code`) is the program as the engine sees it: every class the scan can reach, read lazily, without running anything.
It gives types (`TypeInfo`: supertypes, annotations, fields, methods, generic signatures), the class hierarchy, resources (`application.yml`, `META-INF/spring/*.imports`), and a method's body as SSA.
An implementation never throws for a problem in the scanned code: it leaves a type missing, records it in `missingTypes()`, and adds a diagnostic, and the facts that needed it become partial.
A problem with the input itself (a nested jar that can't be read, a `classes=` path that doesn't exist, a war with no `WEB-INF/classes`) is different: the input skips what it can't read and records a diagnostic (`UNREADABLE_ARCHIVE`, `MISSING_INPUT`, `NO_APPLICATION_CLASSES`) with the scan's `Platform`, which no statement's result includes and which makes nothing partial; `bprobe` doesn't print it ([limitations](limitations.md)).

`ClassFileCodeIndex` (`code-classfile`) implements it over an `Input`: application classes and resources, plus library jars.
`librariesComplete` says whether the libraries are the whole runtime class path, which lets the vocabulary say a class is absent rather than unknown.

Annotations are merged as Spring merges them (`code.annotations`): meta-annotations, `@AliasFor`, and repeatable annotations, with Spring's own search rules.
`has` searches the element itself, written or through meta-annotations (Spring's `DIRECT` search), not its supertypes.

### The SSA IR

`Lifter` turns a method's bytecode into a `Body` in static single-assignment form, following Braun et al., "Simple and Efficient Construction of Static Single Assignment Form" (2013):

- **Blocks** in reverse postorder, entry first, unreachable code left out.
  Each has `Phi`s, `Stmt`s and a `Terminator` (`Goto`, `Branch`, `Switch`, `Return`, `Throw`).
- **Statements** assign an `Expr` to a `Var`, evaluate one, or store (`PutField`, `PutStatic`, `ArrayPut`).
  Operands are always variables, so every expression is one step: `Invoke`, `New`, `GetField`, `Op`, `Cast`, `InstanceOf`, `FnRef`, `Concat`, `Caught`, constants, and `Opaque` for what isn't modelled.
- **Local slots and operand-stack positions** at block boundaries are both variables, so a value that crosses blocks on the stack (a ternary inside a call's arguments) gets a phi too.
- **Exceptions.** Blocks are split after every call and throw inside a try range; each is a predecessor of the handler.
  Implicit exceptions (a null dereference) get no edge of their own.
- **Normalisations**, so code reads the same whatever compiler produced it: `StringConcatFactory` call sites and `StringBuilder` chains both become `Concat`; `LambdaMetafactory` call sites become `FnRef`; calls to the `access$NNN` accessors older javac generated are replaced by what the accessor does.

Every statement keeps its bytecode offset and source line, which is what evidence locations point at.

## Dataflow

The `dataflow` module, part of the engine, computes what values the code may hold.
It knows nothing of Spring: the spring domain gives it call resolution, models and grammars.

### Abstract values with provenance

A `Val` is what the analysis knows a variable holds: a constant, a parameter, `this`, a static field, a field of a value, an allocated object (`Obj`, keyed by its allocation site) or array, a call result nothing answered (`Call`), a lambda or method reference (`Fn`), a string concatenation, a container's contents, one of several values (`OneOf`), a value an area models itself (`Domain`, such as spring.web's `RequestPattern`), or an approximation: `Opaque` (with why) and `Cut` (stopped at a bound).

Every value can say which **sources** fed it (a parameter, a field path, a call's result, an allocation), and approximations keep them.
An `Opaque` value still says which inputs fed it; that is what `flow` is built on.

`Dataflow` runs over one method's body in the style of sparse conditional constant propagation: only reachable blocks are evaluated, and a branch on a known constant makes only one successor reachable.
It reaches a fixpoint because of bounds: a merge of more than 8 alternatives becomes opaque; a phi that changes more than 3 times is widened; parts nested deeper than 16, or past 256 parts, are cut, keeping the top.
The heap is flow-insensitive and keyed by allocation site.
A slot of an object or array that escapes into a lambda, or into a call that may write it, is not fixed: reading it gives an opaque value that says why.
The bounds are listed in [limitations](limitations.md).

### Summaries and call resolution

`Summaries` makes it interprocedural.
A call is answered, in order, by:

1. a **method model** (`MethodModel`): what a library method does to values, for methods whose effect matters and whose code isn't worth analysing.
   `JdkModels` covers collections, maps, `Optional`, streams and a few utilities; spring's `ReactorModels` treats `Mono` and `Flux` as containers of what they will emit;
2. the **summary** of each method the `CallResolver` says may run: the callee's return and the fields it writes on objects its caller can reach, in terms of its own parameters, which the caller applies by substitution;
3. nothing: the result stays a `Call` value, and the call is a **gap**.

A summary records its gaps (calls it didn't follow that were given its caller's values), so a search can tell "no flow" from "maybe hidden behind an unmodelled call".
Summaries have no depth bound; they are computed one recursion cycle at a time, leaves first.
Tarjan's algorithm over the calls summaries follow finds the strongly connected components on demand, and the methods of a cycle are solved together: from no summary for any of them, each is computed in turn in a fixed (sorted) order, with calls among them answered by the others' current summaries, until a round changes no summary.
After 4 rounds (`Summaries.WIDEN_AFTER`) a call inside the cycle answers with what the callee returns made opaque, keeping its sources; a cycle that hasn't settled after 12 rounds (`Summaries.MAX_ROUNDS`) leaves the calls inside it unanswered (gaps), with an info diagnostic `SUMMARY_CYCLE`.
`Summaries` keeps which calls those are, and those cut at the nesting bound, so a search reading a value one returned can say why it may be missing something.
So a summary is the same whichever method was asked first.
The Java stack holds at most 256 summaries computed one inside another (`Summaries.MAX_NESTING`): where the search gets that deep, it unwinds as a cancel does, the method it reached is summarised first, from the top, and the search starts again and finds that summary kept.
A chain of calls of any length is read through this way, at about N²/256 extra steps for a chain of N, and the answer doesn't change.
A recursion cycle longer than 256 methods can't be solved within the bound: its calls past it are left unanswered, with an info diagnostic `SUMMARY_DEPTH`.
256 nested summaries take about 2 MiB of Java stack under the spring domain, more than a thread's default 1 MiB, so `bprobe`, the TUI and primes evaluate on threads with a 32 MiB stack (`EngineThreads`).
On any other thread (the Java API on a caller's own) a `StackOverflowError` inside a search is the bound's trigger too: the search unwinds as from the bound, its state is reset to the outermost call's, and it starts again with half the depth it reached as the bound, which the thread keeps, so later searches on it stop before the stack runs out.
The answer for a chain doesn't change; a cycle longer than such a lowered bound is cut, and the summaries read with it cut are dropped from the cache when the search ends, so they don't answer for a thread that holds more.
An overflow anywhere else in a statement ends only that statement, partial, with the warning `STACK_OVERFLOW`.

Call resolution starts from class hierarchy analysis (`ChaResolver`): static, special and constructor calls run what they name; a virtual call on an object allocated in view runs that class's method; any other runs the implementations the receiver's type and its application subtypes provide, up to a limit.
Which method a class runs for a call is `Hierarchy.dispatch`, the JVM's selection (JVMS 5.4.6) over `Hierarchy.overrides` (JVMS 5.4.5); every dispatch in the engine and the domains, and `m.overridden`, goes through those two.
The spring domain narrows it with the bean model.
A call on a bean's field runs the method of each bean Spring could inject there (`enabled(b)` not FALSE under the statement's assumptions); a field assigned `new X(..)` runs `X`'s method; a bean a `@Bean` method builds with `Proxy.newProxyInstance` runs its `InvocationHandler`.
Where several beans could serve a call, the call is a branch with an `AMBIGUOUS` note.
`flow` resolves calls exactly as the `targets(c)` function answers them (`TargetsResolver`), so a query can inspect the dispatch `flow` used.
One dispatch serves both: the call graph's edges are the domain's `DispatchContributor` answers (`targets(c)` under the spring domain, the class hierarchy where it doesn't list every method), and a `CallResolver` only narrows them for a calling context, dropping targets its values rule out, never adding one.
So every call `flow` follows is an edge of the graph `reaches` walks (a test checks it over every fixture), and where `reaches(a, b)` is FALSE no flow goes from `a` to `b` through calls.

### Builder grammars

Much Spring configuration is a builder DSL: `http.authorizeHttpRequests(a -> a.requestMatchers("/admin/**").hasRole("ADMIN"))`.
A **grammar** (`dataflow.grammar.Grammar<S, E>`) describes one as data: a state enum `S`, a sealed effect type `E`, the root types a trace starts from, and transitions keyed by vocabulary method symbols, so a method that doesn't exist in a generation never matches.

The `Tracer` follows values, not syntax: a chain, a local variable and a lambda's parameter trace the same way, and a traced value passed to an application helper is followed into it, so a helper's steps are part of its caller's chain.
Every state declares what happens to a call it has no transition for (`Unrecognised`): keep the state, drop the value, or make it opaque until a later call decides which state it was in.
`Unrecognised.keepSelf(otherwise)` keeps the state only where the call returns the type of the value it was called on (the call's owner, the receiver's type or a supertype of the owner, never `Object`, which is what an unbound type variable erases to), and applies `otherwise` where it doesn't.
A call on an opaque value that is declared to return the type of a value it is nested in returns to that value's frame (outcome `RETURNED`; `frameOptions().sameOrigin()` returns to `headers()`' configurer), closing the scopes between.
Return types are bound from the generic signatures (`StaticType`); a type variable nothing binds falls back to its erasure, and a step whose outcome rests on one notes it (`H erased to HttpSecurityBuilder`).
Each step records its outcome (`ROOT`, `RECOGNISED`, `RESOLVED`, `RETURNED`, `KEPT`, `OPAQUE`, `DROPPED`, `CUT`, `HANDED`) and the step whose result it was called on (`receiver`), so an access rule pairs with its matcher by value, not by position.
Arguments are read as the code fixes them, through constants, static final fields and a helper's caller's arguments; what isn't fixed is marked.

Spring's grammars (`httpSecurity`, `serverHttpSecurity`, `authority`, `httpClient`, `webMvcFn`, `webFluxFn`) become one `trace` relation of typed steps; see [the Java DSL](java-dsl.md#typed-traces).
`trace` is partitioned by chain (`root`): a chain where a value was dropped, cut or handed to code the tracer doesn't follow is partial on its own, and a query restricted to another chain stays complete.

### `flow`

A flow follows a **subject** (a field, `B#foo`, or every field of a class, `B`) from a **source** (where a value comes out of a method: its return) to a **sink** (where it goes into one: its parameters), or either alone:

```text
flow B#foo source A#x(..)                 // forward: where does foo from A.x's return go?
flow B#foo sink C#y(..)                   // backward: what reaches C.y's parameters?
flow B#foo source A#x(..) sink C#y(..)    // both: the paths between them
flow B#foo source A#x(..) through D#z(..) sink C#y(..)    // only the paths through a call that runs D.z
```

With the fixture's own classes, inside `with domain spring { ... }` (`param 1` pins the sink's parameter):

```
flow fixture.lineage.LedgerRecord#salary source fixture.lineage.LedgerRecord#of(..)
flow fixture.lineage.PayEntry#salary sink fixture.lineage.LedgerDto#new(..)
flow fixture.lineage.LedgerRecord#salary source fixture.lineage.LedgerRecord#of(..) sink fixture.lineage.LedgerDto#new(..) param 1
```

Rows are `FlowRow`s with `start`, `end`, `param`, `at` (where inside the value, `arg0.amount`), `kind` (`DIRECT` copy, `DERIVED` computed from it, `CUT` stopped at a bound), `field`, `site`, `via`, `origin`, `route` (the calls the value crossed, source to sink), `legs` (the route cut at the ends and waypoints) and `waypoints` (the call crossed at each waypoint).
A row is a flow that *may* happen, and one route: two routes between the same ends are two rows.
The query module checks and binds `flow`; what it means is a `FlowDef` the spring domain registers, over `FlowSearch`:

- **Only the methods between the ends are analysed** as the top level, with calls answered by models and by summaries, and calls resolved knowing the beans.
  The ends' **chop** (`code.calls.Chop`) is read off the call graph `reaches` walks: the source side is everything reached from the methods calling a source (or entered by a source parameter) and every caller above them; the sink side, the methods calling a sink (or, for `return`, the sink's own) and every caller above them.
  A sourced flow analyses its source side; ends are looked for where both sides meet.
  A sink that may be a library's method has no sink side, since library code nothing follows may call it unseen; calls nothing follows (`FLOW_UNMODELLED`) are still looked for on the whole source side, or everywhere without a source, so the chop changes no answer.
  A source side that is empty (nothing calls the source) is a complete "no flow" with no method analysed.
  Each `through` waypoint adds a side: the methods a value crossing it may be in (those whose code makes a call that runs the waypoint's methods, or is one of its call sites, and every caller above them).
  Waypoints in order take the methods on all their sides, alternatives (`or`) those on any; the search is confined to the methods between the source's, the sink's and the waypoints' sides, and waypoints no call could cross as they combine give a complete "no flow".
  Summaries of callees outside the chop are computed where a call needs them.
  A sink-only flow reads the search with every method analysed, which `targets(c)` reads too; a sourced one is kept per scan, version context, source and chop, over summaries kept per source.
- **Sink only** reads the arguments at each call of a sink for the subject: a read of its field, or an object of its class.
  A value that still depends on the method's parameters or `this` is substituted into each caller and read again, with no bound on how far up; the statement's `timeout` is the only cost bound.
  Where the walk comes round to a method again (recursion), from the second time the value is followed as an opaque value of its sources, which going round again rarely changes, so the walk meets a value it followed before and ends; where it still changes, a fourth time round isn't followed (`FLOW_CYCLE`).
- **Source and sink** is the same search, keeping only what came out of a source's return: the source's methods aren't summarised, so their results stay visible.
  It never runs once per (source, sink) pair.
- **Routes.** The search follows values breadth first and each hit records the calls the value crossed (`FlowSearch.Hit.route`), visiting a method at most once on a route; a route through a recursion cycle is read going round it once and the row is labelled `[RECURSIVE: a ↔ b]`.
  The spring domain turns each crossing into the code built-in's `CallSite` and cuts the route at the waypoints, matching each at the first call from where the last one was (alternatives each from the same place, the next waypoint from the earliest crossed); a route that doesn't cross the waypoints as they combine is no row.
  A search that reaches the statement's `timeout` keeps the routes found so far, shortest first, partial, with the warning `TIMEOUT`.
- **Source only** looks below the source's callers for where its results leave analysed code: arguments of calls nothing answers, returns of methods nothing calls, static fields.
- **Objects** are read through what their constructor and the method stored in them.
  An object met again inside itself isn't read again (a cycle cuts nothing); objects of one allocation site nested in each other are read at most `flowDepth` deep (default 16).
- **Completeness:** partial, with a diagnostic, when a value read was cut (`FLOW_CUT`), an object holding the subject went into a call nothing follows (`FLOW_UNMODELLED`), a value going round a recursive method a fourth time wasn't followed (`FLOW_CYCLE`), or a value read was returned by a call inside a recursion cycle left unanswered (`SUMMARY_CYCLE`, `SUMMARY_DEPTH`).

Some ends have no return or parameter in application code: Spring writes a handler's return to the response and binds a `@RequestBody` parameter from the request.
The spring domain supplies these as **synthetic** sources and sinks, since which returns become a body is version-dependent and belongs in the fact layer.
What `flow` doesn't see is in [limitations](limitations.md).

### `reaches` and call dispatch

`reaches(a, b)`, the code built-in's call-graph walk, lives once in the engine (`code`: `Reachability`, over `CallGraph`, in `code.calls`).
The graph reads no query types: a call site is a `code` type, and what a domain says a call runs reaches it as a `Dispatch`, the contributors a statement has in scope bound to its settings and assumptions (`CallGraphs`, in `code-query`).
A domain contributes only which methods a call site may run, through the `DispatchContributor` SPI, chosen by the domains in scope as `LiveCodeContributor`s are; the spring domain's (`SpringDispatch`) is `targets(c)`.
Its answer is a `Dispatch.Targets`: a core `Fact` of the methods (TRUE, or UNKNOWN with the reason, with `AMBIGUOUS` notes and assumptions), so neither `code` nor `code-query` needs `dataflow` types.
An answer lists every method the call may run; a contributor that can't (the spring domain's call resolution gave up) answers nothing, and the class hierarchy answers, so a domain only narrows what a call runs.
Where two contributors in scope answer one call, the call runs what both list: adding a domain only makes an answer more precise.
Outside every domain the engine's own dispatch is the class hierarchy.

The walk is two breadth-first searches over one graph, each method's steps read once: over TRUE steps, for what is surely reached, and over every step, for what possibly is.
So the answer doesn't depend on the order calls are read in, a cycle ends because a method is expanded once, and each answer names a shortest path.
A start's reach is memoised per scan, per dispatch in scope and per the key each dispatch gives (the settings and assumptions it reads, read through the statement so its result names them), and each `b` is tested against it: a join `from method m, method n where m == X and reaches(m, n)` walks once.
Each method the walk expands is a cancellation check site.
What it answers UNKNOWN is in [limitations](limitations.md).

### Joins no value equality expresses

Some links between facts aren't equality: a security matcher `/admin/**` and the handler mappings it protects.
Each side is a **denotation** (`RequestPattern`, in spring.web): the set of requests a mapping or matcher reaches, as alternatives of HTTP methods, a path in its dialect (Ant, PathPattern, regex, servlet URL pattern) and dispatcher types.
The dialect is part of the value, stamped from the version facts by whoever builds it, because the two sides of a link usually have different dialects (that difference is the classic bypass), so the relations are pure functions of their two values:

- `covers(a, b)`: every request `b` matches, `a` matches too;
- `overlaps(a, b)`: some request matches both;
- `moreSpecific(a, b)`: for a request both match, Spring prefers `a`, by the dialect's comparator.

A pattern built from text the engine can't fully read has **holes** (a value the code doesn't fix, a placeholder that resolves to UNKNOWN).
A relation is TRUE only if it holds whatever the holes are, FALSE only if it holds for none, and UNKNOWN otherwise, citing the hole: `covers("/admin/**", "/admin/" + ?)` is TRUE, `overlaps("/public/**", "/admin/" + ?)` is FALSE, `covers("/admin/**", ? + "/x")` is UNKNOWN.
Each answer rests on a proof or a concrete witness, so an imprecise answer is UNKNOWN, never wrong.

These functions are **keyed** (`Fn2.keyed`): each pattern has a coarse key (its first literal segment, or `ANY`), and two patterns with different keys never match a common request.
When a where clause calls one on the last binding and a value known before it, the evaluator buckets that binding's rows once and compares each earlier row only with its bucket and `ANY`, with the same answer and far fewer calls.
`==` between two values is a hash join under the same rules.

## Settings

Settings change precision, cost and scope, not what a fact means, so they are scoped rather than written into each query.
Text uses `with` blocks, Java a `ScopedValue` (see [the Java DSL](java-dsl.md#settings)):

| Setting | Default | What it does |
|---|---|---|
| `domain` | none | Brings domains into scope; nested blocks add to it |
| `scope` | `App` | Which classes `type`, `method` and `field` list: `App`, `All`, a package (`"com.acme.*"`), a jar (`"spring-web"`), `Beans`, composed with `and`, `or` and lists |
| `flowDepth` | 16 | How deeply `flow` reads objects of one allocation site nested in each other |
| `ignoreDeadCode` | off | Code no entry point is known to reach contributes nothing (see [domains](domains.md)) |
| `timeout` | 60 | How many seconds a statement may run before it stops, keeping what it finished (0: no limit); the only cost bound on summaries and on `flow`'s walk up through callers |
| `verbosity` | `short` | How a result shows call sites and places: short names or binary names and descriptors; display only |
| `assumptions` | none | Switches on named assumption configurations (`assumptions noTx = ...`) |

A statement reads its settings **when it is built** and keeps them: a Java statement may be built in one place and run in another, only `StructuredTaskScope` forks inherit scoped values, and caches key on the settings.
A strategy or function declares the settings it reads, and the result lists those the answer depended on, so a cut says where it was cut and an absence under `App` doesn't read as an absence everywhere:

```
with domain spring {
    with flowDepth 32 {
        flow fixture.lineage.Leaf#salary source fixture.lineage.Chain#hop12(..)
    }
    flow fixture.lineage.Leaf#salary source fixture.lineage.Chain#hop12(..)
}
```
```
flow fixture.lineage.Leaf#salary
source fixture.lineage.Chain#hop12(..)
-- 1 row, complete, under flowDepth 32: flow
fixture.lineage.Chain#hop12(fixture.lineage.PayEntry) -> fixture.lineage.Chain#start(fixture.lineage.PayEntry) at return.salary DIRECT
    …

flow fixture.lineage.Leaf#salary
source fixture.lineage.Chain#hop12(..)
-- 1 row, complete, under flowDepth 16: flow
fixture.lineage.Chain#hop12(fixture.lineage.PayEntry) -> fixture.lineage.Chain#start(fixture.lineage.PayEntry) at return.salary DIRECT
    …
```

## Evaluation

A text document is parsed (a hand-written lexer and recursive-descent parser, with error recovery, so one run reports several syntax errors), then checked: names are resolved against the installed schema and the domains in scope, types checked, annotation and grammar variables narrowed, and the statement turned into a typed `Plan`.
Nothing runs while a document has errors.
A Java DSL query skips parsing: it is already a tree, equal to the one its printed text parses to, and checks to the same plan.

The `Evaluator` (one per scan) runs plans against `FactStore`s, one per version context.
A relation's strategies run at most once per scan, version context and value of the settings they depend on, however many statements read it.
A strategy that throws gives a `STRATEGY_FAILED` diagnostic and partial rows, not an exception; a relation read while it is being extracted is a cycle, reported as `RELATION_CYCLE`.

A statement is cancelled by interrupting the thread running it: it stops at its next check with `Cancellation.Cancelled`, consuming the interrupt, and whatever it finished building stays for the next statement.

A statement's `timeout` uses the same check sites.
`Evaluator.run` arms a `Cancellation.Deadline` on the thread for the statement's timeout (adding it to a set one daemon thread checks every 100 ms); that thread interrupts the statement's thread when it expires, and the next check site, seeing the deadline expired, throws `Cancellation.TimedOut`, a kind of `Cancelled`, so whatever lets a cancel through lets it through and leaves what it was building unbuilt.
The evaluator catches its own deadline's `TimedOut` and returns what the statement finished: a `select`'s rows so far (a row is added whole, with its ordering keys, or not at all), a grouped `select`'s groups so far, or UNKNOWN for an `exists`, partial, with a `TIMEOUT` warning.
Closing the deadline takes back an expiry no check site saw, so no interrupt of it outlives the statement.
Checking costs nothing more: the deadline is read only once the thread is interrupted.
Priming's warming runs no deadline.

## Priming and caching

Most of the cost of a first query on a scan is building things later queries reuse.
The engine keeps them:

- **Per JVM:** the installed schema, built once from every provider.
  `Queries.warmUp()` loads it, the parser and the checker ahead of the first statement.
- **Per scan:** the class index (classes are read lazily and kept), the facts of each version context, method bodies and their dataflow, summaries, the `flow` search, the bean and advice model behind `targets(c)`, `proxied(c)` and `advice(c)`, and the **call-site index**: for every application method, the calls it makes (call instructions, the functions models applied, allocations), resolved through the class hierarchy and the beans.
  `m.callers` under a domain reads the call graph reversed, built once per scan and dispatch key.
- **Per scan and assumptions:** function answers memoised for an entity (`ReadMemo`), each kept with the relation rows and settings it read, and reused only when those read the same in the new context.
- **Per scan, start and dispatch:** what `reaches` walked from a method, kept with each dispatch's key.
- **Per statement:** definition calls and subqueries; `exists` stops at its first TRUE row.

A front end can build the expensive parts before the first query asks for them.
`Queries.prime(scan, settings, assumptions)` returns a `Prime` that runs each domain's `Primer` in two parts:

- **Indexing** builds the call-site index a method at a time, then `m.callers`' index.
  It runs under the scan's evaluator lock in small units, yields to any statement that asks for the lock, and resumes after it; a statement that needs the index carries on building it from where the prime stopped.
- **Warming** runs a representative statement once and drops its result, so what such a statement memoises (the `trace` relation, say) is built.
  It is abandoned for good once a user statement starts on the scan.

Answers are the same with or without a prime.
The TUI primes each scan in the background (`bprobe --tui`, unless `--no-index`).
`Queries.release(scan)` cancels a scan's primes and drops everything memoised for it.
Measurements and the details of each cache are in [performance](performance.md).
