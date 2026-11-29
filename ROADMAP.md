# Roadmap

What BjteProbe is planned to answer next.
Nothing here is built yet; [docs/limitations.md](docs/limitations.md) describes what the current release does in each of these areas (usually: answers UNKNOWN, or says nothing).

The **engine** (the code model, dataflow and the query language and its evaluator) knows plain Java only.
What BjteProbe knows about Spring and its libraries comes from **domains**, extensions that plug into the engine: the spring domain, and the library domains `jackson`, `servlet`, `validation`, `jpa` and `springData` (see [docs/domains.md](docs/domains.md)).
Each item below says which of them it changes.

## Outbound calls

Which other services a service calls, and with what:

- in the spring domain, client call sites traced through a URI grammar for `RestTemplate`, `RestClient` and `WebClient`, with the URI template as a value a query can compare;
- in the spring domain, `@HttpExchange` and Feign client interfaces, recognised through its vocabulary;
- in the spring domain, base URLs taken from bean configuration and properties;
- in the engine, several scans in one workspace, so a client call in one service can be joined to the endpoint it reaches in another.
  Ids already carry the scan's name, and a join by value equality works across scans today.

Prerequisites in the engine: its JDK method models treat `Stream.collect` as producing a `List` whatever the collector, so a URL built with `collect(joining("/"))` is not followed correctly; and method models are keyed by owner and name rather than by vocabulary symbol.

## Field lineage

Where a field of a request or response body comes from, and where it goes:

- `flow` with a `route`: the calls between a value's origin and where it lands, not only that it gets there;
- sanitisers: a value that passes through one counts as clean for a sink;
- in the `jackson` domain, Jackson's property model per version (Jackson 2 and 3), so JSON property names map to fields and accessors;
- in the engine's dataflow, access-path summaries, generic binding, and models of collections and reactive types.

Gaps in the engine's dataflow to close first: objects made by one factory sharing heap fields; writes inside lambdas that a method model applies; a constructor's writes to other objects; and summaries that depend on constant arguments (Kotlin's `$default` and `copy$default` methods).

## Kotlin and Groovy

Kotlin metadata (nullability, default arguments, data classes), coroutines, and Groovy 3 and 4 as compiled into Spring applications.
This needs a Kotlin fixture first: the engine's handling of Kotlin lambdas, `Intrinsics` and `$default` methods has not been checked against real `kotlinc` output.

## Smaller improvements

**The query language**

- `coalesce(a, b)`: the first of its arguments with a value.
- An optional join, a union of row sources, and a union of queries.
- A conditional expression, and `exists` usable as an expression.
- Bool definitions without a binding (`def chainBefore(x, y) = <expr>`).
- General recursion in definitions.
  Walking a call graph has landed as the code built-in's `reaches(a, b)` (see [docs/query-language.md](docs/query-language.md#reachesa-b)); a definition still may not call itself.
- A collecting `list(..)` aggregate for `groupedBy`.
- An order on locations, so a query can list each pair once.
- Descending order, and `<=` / `>=`.
- `select` without `from`.
- A text attribute for a method's generic return type arguments.

**The engine**

- `reaches` reading method models, so a function object a JDK or Reactor call is known to call is TRUE through it rather than UNKNOWN, and dataflow narrowing which lambdas reach a library call's argument.
- A table of what JDK methods call back on their receiver and arguments (`HashMap#put` calling `hashCode`/`equals`, `LinkedHashMap#put` calling `removeEldestEntry`, copy constructors reading `entrySet()`), so `flow` and `targets(c)` see application overrides that the JDK calls.
- Type annotations in the code model, for JSpecify `@Nullable` and Kotlin nullability.
- Reading multi-release jar overlays.
- Join planning: bucketing every binding of a join (not only the last), reordering bindings, and pushing `where` conjuncts down; and hashing `==` between an entity and a type.
- Order-independent summaries for recursive call cycles, so an answer never depends on which method was analysed first.
- Typed keys for relation, strategy and diagnostic ids.
- The platform-detection SPI in `core`, over `core`'s own types (a class-presence function and the artifact coordinates), with `code` adapting an `Input` to it.

**The spring domain**

- Evaluating `@ConditionalOnClass`, `@ConditionalOnMissingBean` and the other non-property conditions, which answer UNKNOWN today.
- `@Aspect` pointcuts (AspectJ's expression language), so `advice(c)` lists aspects' advice as well as Spring's own.
- Spring Security's own filter order (`FilterOrderRegistration`, `SecurityWebFiltersOrder`) as a version fact, to place custom filters among Security's.
- Request data read in a router function (`request.param("q")`, `pathVariable`, `body`) as a `flow` source.
- An info diagnostic for a WebFlux router bean in a servlet application, which gives no row today.
- Following `spring.config.import` in the environment model.
- A `@Bean` method's returned class read from its summary, where the declared return type is wider.

**The library domains**

- Relations and functions of their own for `jackson`, `servlet`, `validation`, `jpa` and `springData`, and their vocabularies registered with the schema so queries can name their symbols.
- Each library domain's module (`jackson`, `servlet`, `validation`, `jpa`, `spring-data`) with its own test and fixture source sets, compiled against that library alone.

**Tests**

- A jars-only version matrix covering every minor release in the supported range, checked in both directions.

**The command line**

- Streaming output, so rows are written as they are produced rather than when every statement has finished.
- Showing a scan's input diagnostics (an unreadable nested jar, a missing class directory) in `bprobe`'s output.
- In the TUI's run-at-cursor (Ctrl-E), a failed symbol import stops only the statements that use its simple name.
- Import diagnostics (`IMPORT_CYCLE`, `IMPORTED_ERRORS`) that name the resolved file rather than the import as written.
- Recognising a user's own CDS/AOT JVM options word by word in the executable's header, so an `@` or `-Xshare` inside a `-D` value no longer turns the AOT cache off.
- A Gradle task that writes a fixture's `.classpath`, so `bprobe` can scan a fixture without a hand-written recipe.
