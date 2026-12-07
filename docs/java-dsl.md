# The Java DSL

BjteProbe has two ways to write a query: the text DSL, which `bprobe` reads (see [query language](query-language.md)), and a Java DSL for code that runs queries in-process, such as the engine's own tests or a team's validation tests against its service.
Both build **the same syntax tree**: a Java query prints as text that parses back to an equal tree, and runs with the same result.
The difference is when mistakes are caught.
Text is checked when the query is checked, with errors pointing at the source; Java is checked by javac, so reading an attribute a variable doesn't have, or comparing a `String` with a number, doesn't compile.

The classes live in `query/src/main/java/dev/crain/bjteprobe/query/dsl/` (the language) and next to each domain's facts (`BeanFacts.BEAN`, `Bean.NAME`, `GrammarFacts.TRACE`, ...).
Every Java example on this page is compiled and run against the Boot 4.2 fixture; every text block next to it is what the Java query prints.

## Setting up

Depend on the `spring` module, which brings in `query`, `code-query` and the library domains, and on `code-classfile`, which reads class files.
Static imports keep queries short:

```java
import static dev.crain.bjteprobe.query.dsl.Def1.param;
import static dev.crain.bjteprobe.query.dsl.Dsl.count;
import static dev.crain.bjteprobe.query.dsl.Dsl.exists;
import static dev.crain.bjteprobe.query.dsl.Dsl.from;
import static dev.crain.bjteprobe.spring.beans.BeanFacts.BEAN;
import static dev.crain.bjteprobe.spring.beans.BeanFacts.enabled;
import static dev.crain.bjteprobe.spring.environment.ConfigAssumptions.configClosed;
import static dev.crain.bjteprobe.spring.environment.ConfigAssumptions.profiles;
```

The examples below use these; other classes (`Bean`, `Var`, `Query`, `Row2`, …) are ordinary imports.

### Building a scan

A `Scan` is one service: its classes, its libraries, the platform (versions) detected from them, and a class index.
This builds one from the lines of a `.classpath` file (`classes=`, `resources=`, `lib=`; see [cli](cli.md)), as `bprobe` does:

```java
Inputs.Builder builder = Inputs.builder();
for (String line : Files.readAllLines(classpathFile)) {
    if (line.startsWith("classes=") || line.startsWith("resources=")) {
        builder.application(Path.of(line.substring(line.indexOf('=') + 1)));
    } else if (line.startsWith("lib=")) {
        builder.library(Path.of(line.substring(4)));
    }
}
Input input = builder.librariesComplete(true).build();
Platform platform = PlatformDetectors.detect(input, ClassFileTypeReferences.of(input));
CodeIndex index = ClassFileCodeIndex.of(input);
Vocabulary vocabulary = new ClasspathVocabulary(platform, index);
Scan scan = Scan.of("employee-service", platform, vocabulary, Map.of(CodeIndex.class, index));
```

`Inputs.archive(path)` opens a Boot jar and `Inputs.war(path)` a war instead.
Close the `Input` when you are done with the scan, and call `Queries.release(scan)` to drop what the engine memoised for it.

### Running text from Java

You don't need the Java DSL to query from Java: `Queries.run` parses, checks and runs a text document, and returns one `Result` per statement.

```java
Queries.Ran ran = Queries.run("adhoc", """
        with domain spring {
            from bean b where b.class has @Controller select b.name
        }
        """, scan);
for (Result result : ran.results()) {
    System.out.println(result.render());
}
```

```
from bean b
where b.class has @Controller
select b.name
-- 23 rows, complete: b.name
"anyMethodController"
"bindingController"
…
```

Syntax and type errors throw `Queries.QueryException`, whose message renders every problem with a caret into the text.
`Queries.run(name, text, scan, library)` also resolves `import def ... from "file.query"` through a `Library`.

## Queries side by side

### Variables, `exists` and `select`

A variable is bound to a relation and named explicitly, because Java can't see a lambda parameter's name at run time and the printed text must say what the variable is called.

```java
Var<Bean> b = BEAN.as("b");
Query<Tri> named = exists(from(b).where(b.get(Bean.NAME).eq("userService")));
Tri answer = named.run(scan).rows().getFirst();       // FALSE on the fixture
```
```
with domain spring {
    exists bean b
    where b.name == "userService"
}
```

`select` gives typed rows: `Row1` to `Row4` for one to four columns, read with `first()` to `fourth()`.

```java
Query<Row2<String, Location>> controllers = from(b).where(b.get(Bean.CLASS).has(SpringFramework.CONTROLLER))
        .select(b.get(Bean.NAME), b.get(Bean.SOURCE));
for (Row2<String, Location> row : controllers.run(scan).rows()) {
    String name = row.first();
    Location source = row.second();
}
```
```
with domain spring {
    from bean b
    where b.class has @Controller
    select b.name, b.source
}
```

The query's document is wrapped in `with domain spring { ... }` because `BEAN` is the spring domain's: a query built from a domain's handles derives the domains it needs (see [domains](domains.md)).
Attribute constants (`Bean.NAME`, `Bean.CLASS`) sit next to each fact's record.

### Five or more columns: `Row`

With five or more terms, or an array of terms, `select` returns `Query<Row>`, and each column is read by the term that selected it, typed by that term:

```java
Term<String> name = b.get(Bean.NAME);
Term<String> kind = b.get(Bean.KIND);
Term<TypeName> klass = b.get(Bean.CLASS);
Term<TypeName> declaredBy = b.get(Bean.DECLARED_BY);
Term<Long> order = BeanFacts.ORDER.callOrUnknown(b);
Query<Row> wide = from(b).where(declaredBy.get(CodeTypes.PACKAGE).eq("fixture.order"))
        .select(name, kind, klass, declaredBy, order);
for (Row row : wide.run(scan).rows()) {
    String n = row.get(name);
    Long o = row.get(order);       // null where the order is undetermined
}
```
```
with domain spring {
    from bean b
    where b.declaredBy.package == "fixture.order"
    select b.name, b.kind, b.class, b.declaredBy, !order(b)
}
```

An equal term built again reads the same column; a term that wasn't selected throws `IllegalArgumentException` naming the columns.
A value the engine can't determine is `null` in every row type (text prints it `UNKNOWN`).

### Functions and assumptions

A Java function is a typed handle (`Fn1`, `Fn2`) registered by its domain.
`call(x)` is `f(x)`, and `callOrUnknown(x)` is `!f(x)`, which turns "no value" into UNKNOWN and keeps the row.
Some domains also give a static shortcut, such as `BeanFacts.enabled(b)`.
Assumptions are `Assumed` values passed to `assuming`:

```java
Var<Bean> c = ANNOTATED_WITH.call(SpringFramework.REST_CONTROLLER).as("c");
Query<Row1<String>> enabledControllers = from(c).where(enabled(c)).select(c.get(Bean.NAME))
        .assuming(profiles("prod"), configClosed());
```
```
with domain spring {
    def annotatedWith(a: Annotation) =
        from bean b
        where b.class has a
        select b

    from annotatedWith(@RestController) c
    where enabled(c)
    select c.name
    assuming profiles("prod"), config closed
}
```

`profiles`, `configClosed`, `autoconfigured` and `notAutoconfigured` are in `ConfigAssumptions` (spring).
`Assumed.version(component, versionOrRange)` is the built-in `version(...)`; the `Component` constants for the spring domain's libraries (`SPRING_BOOT`, `SPRING_FRAMEWORK`, `SPRING_SECURITY`, `JACKSON2`, `JACKSON3`, `SERVLET_API`, `REACTOR`) are in `dev.crain.bjteprobe.spring.platform.SpringComponents`:

```java
Query<Row1<String>> onBoot3 = from(b).where(enabled(b)).select(b.get(Bean.NAME))
        .assuming(Assumed.version(SpringComponents.SPRING_BOOT, "3.0.0"));
```
```
with domain spring {
    from bean b
    where enabled(b)
    select b.name
    assuming version("spring-boot", "3.0.0")
}
```

The code built-in's `reaches(a, b)` is `CodeFunctions.REACHES`, an `Fn2` whose second argument is a `Method` term or a method reference (`TypeRef.method`); it needs no domain, and under `with domain spring` it follows `targets(c)`:

```java
Var<MethodRef> m = CodeFacts.METHOD.as("m");
Query<Row2<MethodRef, Tri>> outbound = from(m)
        .where(m.subtypeOf(TypeRef.named("fixture.reach.ReachController").method("fetch")))
        .select(m, CodeFunctions.REACHES.call(m, TypeRef.of(SpringFramework.REST_TEMPLATE).method("getForObject")));
```
```
from method m
where m == fixture.reach.ReachController#fetch(..)
select m, reaches(m, RestTemplate#getForObject(..))
```

A bound method is a term like any other: `CodeFunctions.REACHES.call(m, n)` for `from method m, method n where ... and reaches(m, n)`.

A named configuration (text's `assumptions staging = ...` and `with assumptions staging { ... }`) is an `Assumptions`, declared once with `Assumptions.named(name, assumed...)` and switched on for the statements built inside `Settings.inheritAndOverride().assumptions(...).call(...)`.
The printed document declares it before the block:

```java
static final Assumptions STAGING = Assumptions.named("staging", profiles("staging"));

Query<Row2<String, Tri>> staged = Settings.inheritAndOverride().assumptions(STAGING).call(() ->
        from(b).where(b.get(Bean.NAME).eq("stagingBanner")).select(b.get(Bean.NAME), enabled(b)));
```
```
assumptions staging = profiles("staging")

with domain spring, assumptions staging {
    from bean b
    where b.name == "stagingBanner"
    select b.name, enabled(b)
}
```

On the fixture its one row is `"stagingBanner" | TRUE  assuming profiles("staging")`.
A statement's own `assuming` replaces the configuration's premise about the same thing and adds to the rest.

### Definitions: `Def0` to `Def3`

A Java definition has the shape of a text `def`, and a query that calls it carries it into its document, so the printed text runs on its own.
`Def0` to `Def3` take none to three parameters and return the rows of a one-column query:

```java
static final Def1<TypeSym, Bean> ANNOTATED_WITH = Def1.def("annotatedWith", param("a", Builtins.ANNOTATION), a -> {
    Var<Bean> b = BEAN.as("b");
    return from(b).where(b.get(Bean.CLASS).has(a)).select(b);
});

static final Def0<Bean> CONFIG_BEANS = Def0.def("configBeans", () -> {
    Var<Bean> b = BEAN.as("b");
    return from(b).where(b.get(Bean.DECLARED_BY).get(CodeTypes.PACKAGE).eq("fixture.config")).select(b);
});

static final Def2<String, String, Bean> IN_PACKAGE_NAMED = Def2.def("inPackageNamed",
        param("p", Prim.STRING), param("n", Prim.STRING), (p, n) -> {
            Var<Bean> b = BEAN.as("b");
            return from(b).where(b.get(Bean.DECLARED_BY).get(CodeTypes.PACKAGE).eq(p).and(b.get(Bean.NAME).eq(n))).select(b);
        });
```

`param` is `Def1.param`.
A call is a source, bound with `as`; arguments are values or terms:

```java
Var<Bean> x = IN_PACKAGE_NAMED.call("fixture.web", "named").as("x");
Query<Row2<String, TypeName>> q = from(x).select(x.get(Bean.NAME), x.get(Bean.CLASS));
```
```
with domain spring {
    def inPackageNamed(p: String, n: String) =
        from bean b
        where b.declaredBy.package == p and b.name == n
        select b

    from inPackageNamed("fixture.web", "named") x
    select x.name, x.class
}
```

`Def3.def(name, param(..), param(..), param(..), (a, b, c) -> query)` takes three.
A body is built when first needed, so a domain's provider may register a definition before the schema exists; a definition a domain exports is called by name rather than copied into the document.

A definition whose body is `exists` is a `Bool`, called in a where clause (`Def.exists`, giving `Exists0` to `Exists3`):

```java
static final Exists1<TypeName> HAS_FIELD = Def.exists("hasField", param("t", CodeTypes.TYPE), t -> {
    Var<FieldRef> f = CodeFacts.FIELD.as("f");
    return from(f).where(f.get(CodeTypes.FIELD_OWNER).eq(t));
});

Var<TypeName> t = CodeFacts.TYPE.as("t");
Query<Row1<String>> fieldless = from(t).where(t.get(CodeTypes.PACKAGE).eq("fixture.web").and(HAS_FIELD.call(t).not()))
        .select(t.get(CodeTypes.NAME));
```
```
def hasField(t: Type) =
    exists field f
    where f.owner == t

from type t
where t.package == "fixture.web" and not hasField(t)
select t.name
```

This one needs no `with domain` block: `type` and `field` are the code built-in's, always in scope.

### Navigation, annotations and spreads

A multi-valued attribute is a source too (`MultiAttr`), bound with `as`.
Against a symbol, `subtypeOf(SYM)` is text's `==` (the branch: the annotation written directly or through a meta-annotation; the type or a subtype) and `eq(SYM)` is `===` (the node).
Reading an annotation's typed attribute needs the variable narrowed to it, as text does; Java's `a.get(PreAuthorize.VALUE)` prints the qualified form:

```java
Var<MethodRef> m = CodeFacts.METHOD.as("m");
Var<MergedAnnotation> a = m.get(AnnotationFacts.METHOD_ANNOTATIONS).as("a");
Query<Row2<MethodRef, String>> preAuthorized = from(m, a).where(a.subtypeOf(SpringSecurity.PRE_AUTHORIZE))
        .select(m, a.get(PreAuthorize.VALUE).get(Spel.TEXT));
```
```
with domain spring {
    from method m, m.annotation a
    where a == @PreAuthorize
    select m, a.@PreAuthorize.value.text
}
```

A query that reads the attribute without the narrowing compiles, but fails its check with `NEEDS_NARROWING` when it runs.

Text's union of annotations (`a == @PreFilter or a == @PostFilter`, then the attribute they share read bare) is an `AttrUnion`, made with `AttrSym.union(..)` from the members' attributes; a source's `of(union)` narrows the variable where it binds, and `a.get(union)` reads the shared attribute:

```java
AttrUnion<Spel> filters = AttrSym.union(PreFilter.VALUE, PostFilter.VALUE);
Var<MergedAnnotation> a = m.get(AnnotationFacts.METHOD_ANNOTATIONS).of(filters).as("a");
Query<Row4<MethodRef, TypeName, Spel, String>> filtered = from(m, a)
        .select(m, a.get(MergedAnnotation.ANNOTATION), a.get(filters), a.get(PreFilter.FILTER_TARGET));
```
```
with domain spring {
    from method m, m.annotation a
    where a == @PreFilter or a == @PostFilter
    select m, a.annotation, a.value, a.@PreFilter.filterTarget
}
```

javac rejects members whose attributes have different value types, and `AttrSym.union` fewer than two members or attributes with different names.

`Dsl.spread(list).as("p")` is text's `list* p`, a variable over the elements; the string tests (`startsWith`, `endsWith`, `contains`, `matches`) and `in` are static methods on `Dsl`.
The spread example is under [typed traces](#typed-traces).

### Grouping and ordering

```java
Query<Row2<TypeName, Long>> perAnnotation = from(m, a).select(a.get(MergedAnnotation.ANNOTATION), count())
        .groupedBy(a.get(MergedAnnotation.ANNOTATION)).orderedBy(count());

Query<Row3<String, TypeName, Long>> ordered = from(b).where(b.get(Bean.DECLARED_BY).get(CodeTypes.PACKAGE).eq("fixture.order"))
        .select(b.get(Bean.NAME), BeanFacts.OBJECT_CLASS.call(b), BeanFacts.ORDER.callOrUnknown(b))
        .orderedBy(BeanFacts.PRIORITY_ORDERED.call(b).then(BeanFacts.ORDER.call(b)));
```
```
with domain spring {
    from method m, m.annotation a
    select a.annotation, count()
    groupedBy a.annotation
    orderedBy count()
}

with domain spring {
    from bean b
    where b.declaredBy.package == "fixture.order"
    select b.name, objectClass(b), !order(b)
    orderedBy priorityOrdered(b), order(b)
}
```

`k1.then(k2)` is the comma: rows `k1` has no value for (here, beans that aren't `PriorityOrdered`) are ordered by `k2`.
`Ordering.by(k1).and(k2)` is text's `and`.

### Reading the answer

`query.run(scan)` returns an `Answer`: `rows()` are the typed values, `facts()` the same rows as `Fact`s with their truth, evidence and assumptions, and `result()` the `Result`, which says how complete the rows are and carries the diagnostics and the settings the answer depended on.
`query.evaluate(scan)` gives the `Result` alone, and `result.render()` the text `bprobe` prints.

```java
Var<Bean> cb = CONFIG_BEANS.call().as("b");
Query.Answer<Row1<String>> answer = from(cb).where(enabled(cb)).select(cb.get(Bean.NAME)).run(scan);
for (Fact<Row1<String>> fact : answer.facts()) {
    System.out.println(fact.value().first() + " " + fact.truth() + " " + fact.evidence());
}
Completeness completeness = answer.result().completeness();
```

On the fixture this prints, among others, `auditConfig TRUE []` and `stagingBanner UNKNOWN [Evidence[fact=@Profile("staging & !legacy"): the config files activate no profiles, so the runtime decides which are active, …]]`.
FALSE rows are never returned; `fact.ambiguous()` says whether a TRUE row only "may" hold because several beans could serve a call.
See [architecture](architecture.md#what-a-result-carries).

## Settings

Settings (`flowDepth`, `scope`, `ignoreDeadCode`, `timeout`, `verbosity`, `domain`) are held in a `ScopedValue` and overridden for a block of code.
A statement reads them **when it is built** and keeps them, printing them as a `with` block:

```java
Query<FlowRow> deep = Settings.inheritAndOverride().with(CodeSchema.FLOW_DEPTH, 32L).call(() ->
        Flow.of(TypeRef.named("fixture.lineage.Leaf").field("salary"))
                .source(TypeRef.named("fixture.lineage.Chain").method("hop12")).query());
```
```
with domain spring, flowDepth 32 {
    flow fixture.lineage.Leaf#salary
    source fixture.lineage.Chain#hop12(..)
}
```

Building it this way, rather than reading the setting when the query runs, means a query built inside `call(...)` may be run anywhere (only `StructuredTaskScope` forks inherit scoped values), and caches and results know what it was built with.
Definitions keep no settings; they run under the statement that calls them.
The scope is `.with(CodeScope.SETTING, CodeScope.ALL)`, dead code `.ignoreDeadCode()`, the time a statement may run `.timeout(Duration.ofMinutes(10))` (`.with(Schema.TIMEOUT, 600L)`, whole seconds, `Duration.ZERO` for no limit), how results show call sites and places `.verbosity(Rendering.Verbosity.FULL)` (`.with(Schema.VERBOSITY, Rendering.Verbosity.FULL)`; a front end overrides it with `result.render(Rendering.Verbosity.SHORT)` or `result.withVerbosity(..)`), and extra domains `.domain("spring")`.
A scope is `CodeScope.APP`, `CodeScope.ALL`, `CodeScope.of(app, packages, modules)` or the spring domain's `BeanFacts.BEANS`, combined with `and` and `or`: `BeanFacts.BEANS.and(CodeScope.of(false, List.of("com.acme"), List.of()))` prints `scope Beans and "com.acme.*"`, and `CodeScope.APP.or(CodeScope.of(false, List.of(), List.of("spring-web")))` prints `scope [App, "spring-web"]`.

```java
Query<Row1<MethodRef>> patient = Settings.inheritAndOverride().timeout(Duration.ofMinutes(10)).call(() ->
        from(m).where(m.get(CodeTypes.METHOD_NAME).eq("greet")).select(m));
```
```
with timeout 600 {
    from method m
    where m.name == "greet"
    select m
}
```

The deadline is armed when the statement runs, not when it is built; what a timed-out statement returns is in [the query language](query-language.md#settings).

`Flow.of(...)` (spring's `dev.crain.bjteprobe.spring.flow.Flow`) builds a `flow` of a field (`TypeRef.field`) or of a class (`Flow.of(TypeRef)`, text's `flow String`): `source`, `sink` (optionally with a parameter index, `.sink(m, 0)` for `param 0`) and `sinkReturn` take a method term (`TypeRef.method`, `TypeRef.constructors()`), a definition's call or a one-column query of methods, and `sourceParameters` and `sinkParameters` a definition's call or a one-column query of `Parameter`s.
`through` adds a waypoint between the source and the sink, as text's `through`; several are crossed in order.
`through(...)` takes a method term (`TypeRef.method`), a definition's call (`Source<MethodRef>`) or a one-column query of methods, crossed by a call that runs one of them; `throughCalls(...)` takes a definition's call (`Source<CallSite>`) or a one-column query of `CallSite`s, crossed by that call.
`through(Waypoint)` takes a `Waypoint` (spring's `dev.crain.bjteprobe.spring.flow.Waypoint`): `Waypoint.method`, `Waypoint.methods` and `Waypoint.calls` make one as `through` and `throughCalls` do, `.as("n")` names it (text's `as n`), and `.and(..)` and `.or(..)` combine waypoints as text's `and` and `or`.
A named waypoint's `.call()` is the `Term<CallSite>` its name stands for, to select or compare beside the flow's variable.
`.query()` is the flow on its own; `.as("f")` binds it like a relation:

```java
Var<FlowRow> f = Flow.of(TypeRef.named("fixture.lineage.PayEntry").field("salary"))
        .sink(TypeRef.named("fixture.lineage.LedgerDto").constructors()).as("f");
Query<Row2<MethodRef, String>> direct = from(f).where(f.get(FlowRow.KIND).eq("DIRECT")).select(f.get(FlowRow.START), f.get(FlowRow.AT));
```
```
with domain spring {
    from (flow fixture.lineage.PayEntry#salary sink fixture.lineage.LedgerDto#new(..)) f
    where f.kind == "DIRECT"
    select f.start, f.at
}
```

A waypoint with the route's calls read back (`repositoryReads`, `cachedCalls` and `bodies` are `Def0`s written as the text's in [the query language](query-language.md#routes-and-waypoints); the print declares them before the query, left out here):

```java
Var<FlowRow> f = Flow.of(TypeRef.named("fixture.route.Order").field("total"))
        .source(repositoryReads.call()).throughCalls(cachedCalls.call()).sinkReturn(bodies.call()).as("f");
Query<Row2<MethodRef, List<CallSite>>> firstLeg = from(f).select(f.get(FlowRow.END), Dsl.at(f.get(FlowRow.LEGS), 0));
```
```
with domain spring {
    from (flow fixture.route.Order#total source repositoryReads() through cachedCalls() sink bodies() return) f
    select f.end, f.legs[0]
}
```

Alternatives, each named, selected beside the flow's variable:

```java
Waypoint cache = Waypoint.calls(cachedCalls.call()).as("cache");
Waypoint hop = Waypoint.method(TypeRef.named("fixture.route.OrderService").method("walk")).as("hop");
Var<FlowRow> f = Flow.of(TypeRef.named("fixture.route.Order").field("total"))
        .source(repositoryReads.call()).through(cache.or(hop)).sinkReturn(bodies.call()).as("f");
Query<Row3<MethodRef, CallSite, CallSite>> where = from(f).select(f.get(FlowRow.END), cache.call(), hop.call());
```
```
with domain spring {
    from (flow fixture.route.Order#total source repositoryReads() through cachedCalls() as cache or through fixture.route.OrderService#walk(..) as hop sink bodies() return) f
    select f.end, cache, hop
}
```

`TypeRef.named("com.acme.Foo")` names an application type by its binary name; `TypeRef.of(SYMBOL)` a vocabulary symbol; `TypeRef.of(Foo.class)` reads only the class's name, never loading anything from the scan.
Only the symbols a domain registers can be named this way ([type names and symbols](query-language.md#type-names-and-symbols)): `TypeRef.of(SpringDataVocabulary.REPOSITORY)` prints `springData.Repository`, which the checker reads as a literal class name, as text does.

## Typed traces

The `trace` relation holds the steps of every builder grammar (`httpSecurity`, `serverHttpSecurity`, `authority`, `httpClient`, `webMvcFn`, `webFluxFn`), each row a `TraceStep<E>` that keeps its grammar's typed effect.
Every grammar shares the common attributes (`grammar`, `method`, `root`, `index`, `receiver`, `kind`, `outcome`, `location`, ...); each grammar, or a parent effect type its grammars share, declares its own as readings of the effect.

**Text narrows in the where clause**, and the checker verifies it: `s.matcherKind` without `s.grammar == "httpSecurity"` is a `NEEDS_NARROWING` error that says what to add.
**Java narrows where it binds the variable**, and javac verifies it: `TRACE.of(grammar)` is a `Var<TraceStep<SecurityEffect>>`, so another grammar's attribute on it doesn't compile.
The narrowing is printed first in the where clause:

```java
Var<TraceStep<SecurityEffect>> s = GrammarFacts.TRACE.of(HttpSecurityGrammar.GRAMMAR).as("s");
Query<Row3<MethodRef, MatcherKind, List<String>>> matchers = from(s).where(s.get(TraceStep.KIND).eq("Match"))
        .select(s.get(TraceStep.METHOD), s.get(WebSecurityEffect.MATCHER_KIND), s.get(WebSecurityEffect.PATTERNS));
```
```
with domain spring {
    from trace s
    where s.grammar == "httpSecurity" and s.kind == "Match"
    select s.method, s.matcherKind, s.patterns
}
```

Enum-valued attributes are typed in Java (`MatcherKind.REQUEST`) and compared with strings in text (`s.matcherKind == "REQUEST"`).
A list attribute's elements are read with a spread:

```java
Var<String> p = Dsl.spread(s.get(WebSecurityEffect.PATTERNS)).as("p");
Query<Row2<MatcherKind, String>> patterns = from(s, p).where(Dsl.startsWith(p, "/legacy-api"))
        .select(s.get(WebSecurityEffect.MATCHER_KIND), p);
```
```
with domain spring {
    from trace s, s.patterns* p
    where s.grammar == "httpSecurity" and startsWith(p, "/legacy-api")
    select s.matcherKind, p
}
```

**Unions.** `Term.get` accepts an attribute declared on a supertype (`Attr<? super V, W>`), so an attribute of a parent effect type reads on any of its grammars.
A query over several grammars is a union: text writes the `or` of grammar ids, and Java a static `union` on the parent, which types the variable by the parent so only its attributes read:

```java
Var<TraceStep<? extends WebSecurityEffect>> w = GrammarFacts.TRACE.of(
        WebSecurityEffect.union(HttpSecurityGrammar.GRAMMAR, ServerHttpSecurityGrammar.GRAMMAR)).as("w");
Query<Row2<String, String>> rules = from(w).where(w.get(TraceStep.KIND).eq("Access"))
        .select(w.get(TraceStep.GRAMMAR), w.get(WebSecurityEffect.RULE));
```
```
with domain spring {
    from trace w
    where (w.grammar == "httpSecurity" or w.grammar == "serverHttpSecurity") and w.kind == "Access"
    select w.grammar, w.rule
}
```

Text reads an attribute only one member of a union declares after narrowing further, or with a grammar qualifier (`s.*serverHttpSecurity.x`), which has no value on the other grammar's rows.
The Java DSL has no form that leaves the narrowing to the checker.
The grammar attributes are listed in the [query language](query-language.md) reference.

## Printing and the round trip

- `query.toText()` prints the query with the definitions it calls and the `with` block its domains and settings need; `query.document()` is the same as a tree, equal to `Queries.parse(query.toText())`.
- `query.toText(true)` is the verbose print: each area is listed (`with domain [spring.annotations, spring.beans, spring.environment]`) and every relation, function and definition a domain registers is qualified (`beans.enabled(c)`).
  Both prints parse back and run alike.
- A handle writes its name qualified only where two installed domains register it.

## Equivalents

| Text | Java |
|---|---|
| `from bean b` | `Var<Bean> b = BEAN.as("b"); from(b)` |
| `where x and y`, `or`, `not x` | `.where(x.and(y))`, `x.or(y)`, `x.not()` |
| `select a, b` | `.select(a, b)` (`Row2`; five or more: `Row`) |
| `exists ...` | `Dsl.exists(from(...).where(...))` |
| `b.name == "x"`, `!=` | `b.get(Bean.NAME).eq("x")`, `.ne(...)` |
| `t == Repository`, `t === Repository`, `t !== Repository` | `t.subtypeOf(SYM)`, `t.eq(SYM)`, `t.ne(SYM)` |
| `m == A#x(..)`, `m === A#x(String)` | `m.subtypeOf(A.method("x"))`, `m.exactly(A.method("x", "String"))` |
| `b.class has @Transactional` | `b.get(Bean.CLASS).has(SYM)` |
| `m.annotation a` | `m.get(AnnotationFacts.METHOD_ANNOTATIONS).as("a")` |
| `a.@PreAuthorize.value` | `a.get(PreAuthorize.VALUE)` |
| `where a == @PreFilter or a == @PostFilter` ... `a.value` | `u = AttrSym.union(PreFilter.VALUE, PostFilter.VALUE)`; `m.get(...).of(u).as("a")` ... `a.get(u)` |
| `f(x)`, `!f(x)` | `F.call(x)`, `F.callOrUnknown(x)` |
| `def d(p: T) = ...` | `Def0`..`Def3`, `Def.exists` |
| `x < y`, `x > y` | `Dsl.lt(x, y)`, `Dsl.gt(x, y)` |
| `v in list` | `Dsl.in(v, list)` |
| `list[0]`, `list[1:3]`, `list*` | `Dsl.at(list, 0)`, `Dsl.slice(list, 1, 3)`, `Dsl.spread(list)` |
| `list[1:]`, `list[:2]` | `Dsl.sliceFrom(list, 1)`, `Dsl.sliceTo(list, 2)` |
| `startsWith(s, "x")`, `endsWith`, `contains`, `matches` | `Dsl.startsWith(s, "x")`, `Dsl.endsWith`, `Dsl.contains`, `Dsl.matches` |
| `count()`, `groupedBy`, `orderedBy` | `Dsl.count()`, `.groupedBy(...)`, `.orderedBy(...)` |
| `type(x)`, `str(x)`, `exists(x)`, `size(l)` | `Dsl.type`, `Dsl.str`, `Dsl.exists(term)`, `Dsl.size` |
| `from (from bean b select b.name) n` | `Dsl.subquery(query, "n")` |
| `assuming profiles("prod"), config closed` | `.assuming(profiles("prod"), configClosed())` |
| `with flowDepth 32 { ... }` | `Settings.inheritAndOverride().with(CodeSchema.FLOW_DEPTH, 32L).call(() -> ...)` |
| `with timeout 600 { ... }` | `Settings.inheritAndOverride().timeout(Duration.ofMinutes(10)).call(() -> ...)` |
| `with verbosity full { ... }` | `Settings.inheritAndOverride().verbosity(Rendering.Verbosity.FULL).call(() -> ...)` |
| `with ignoreDeadCode { ... }`, `with scope All { ... }`, `with domain spring { ... }` | `Settings.inheritAndOverride().ignoreDeadCode()`, `.with(CodeScope.SETTING, CodeScope.ALL)`, `.domain("spring")`, then `.call(() -> ...)` |
| `assumptions staging = ...`, `with assumptions staging { ... }` | `Assumptions.named("staging", ...)`, `Settings.inheritAndOverride().assumptions(STAGING).call(() -> ...)` |
| `reaches(m, A#x(..))`, `reaches(m, n)` | `CodeFunctions.REACHES.call(m, A.method("x"))`, `CodeFunctions.REACHES.call(m, n)` |
| `flow B#foo source A#x(..) sink C#y(..)` | `Flow.of(B.field("foo")).source(A.method("x")).sink(C.method("y"))` |
| `flow java.lang.String sink C#y(..) param 0` | `Flow.of(TypeRef.named("java.lang.String")).sink(C.method("y"), 0)` |
| `flow B#foo source A#x(..) through D#z(..) sink C#y(..)` | `Flow.of(B.field("foo")).source(A.method("x")).through(D.method("z")).sink(C.method("y"))` |
| `flow o source reads() through cachedCalls() sink bodies() return` | `Flow.of(o).source(reads.call()).throughCalls(cachedCalls.call()).sinkReturn(bodies.call())` |
| `through cachedCalls() as cache` | `.through(Waypoint.calls(cachedCalls.call()).as("cache"))`, then `cache.call()` |
| `through a and through b`, `through a or through b` | `.through(a.and(b))`, `.through(a.or(b))` (`a`, `b` `Waypoint`s) |
| `f.route`, `f.legs`, `f.waypoints` | `f.get(FlowRow.ROUTE)`, `f.get(FlowRow.LEGS)`, `f.get(FlowRow.WAYPOINTS)` |
| `f.legs[0]` | `Dsl.at(f.get(FlowRow.LEGS), 0)` |
| `where s.grammar == "httpSecurity"` | `TRACE.of(HttpSecurityGrammar.GRAMMAR)` |
