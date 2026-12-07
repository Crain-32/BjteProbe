# Writing queries

This guide builds up BjteProbe queries from a one-line `exists` to the question most users come for: which security rule governs each endpoint.
Every example was run with `bprobe` on the fixture applications in `fixtures/`, and the output shown is real, trimmed with `…` where it is long.

For the full grammar, every operator and every problem code, see the [query language reference](query-language.md).
For what you can query (relations, functions, attributes per domain), see [domains](domains.md).
The Java DSL that builds the same queries is in [java-dsl.md](java-dsl.md).

## Running the examples

`bprobe` scans one or more sources and runs a query file on each (see [cli.md](cli.md) for every option).
Build it with `./gradlew :cli:bprobe`, then put `cli/build` on your `PATH` (or write `cli/build/bprobe` wherever this page says `bprobe`):

```sh
export PATH="$PWD/cli/build:$PATH"
```

The examples below scan the fixture applications through `.classpath` files, which list a source set's classes, its resources and its libraries.
Some examples compare the Boot 2.7, 3.5 and 4.2 fixtures, so make one for each (the files go under `build/`, which git ignores):

```sh
mkdir -p build
for v in 2.7 3.5 4.2; do
  ./gradlew -q :fixtures:boot-$v:fixtureManifest
  m=fixtures/boot-$v/build/fixture/manifest.txt; s=main  # sourceSets= in it lists the others
  { grep -E "^sourceSet\.$s\.(classes|resources)=" $m | sed "s/^sourceSet\.$s\.//"
    grep "^sourceSet\.$s\.library\." $m | cut -f2 | sed 's/^/lib=/'; } > build/boot-$v.classpath
done
```

Unless an example names another file, it runs on `build/boot-4.2.classpath`.
For your own service, pass its Spring Boot jar or war instead: `bprobe --sources employee-service.jar`.

The query comes from `--query-file` or standard input.
A one-line query can be piped in with `echo`.
Most relations belong to the `spring` domain, so a query either sits in a `with domain spring { … }` block or runs with `--with 'domain spring'`:

```sh
echo 'from bean b where b.class has @Controller select b.name, b.source' \
  | bprobe --sources build/boot-4.2.classpath --with 'domain spring'
```

To run a multi-line snippet from this page, save it to a file and pass that with `--query-file`:

- if the snippet has no `with domain spring { … }` block, add `--with 'domain spring'`;
- if it starts with `import def … from "….query"`, add `--path spring/src/test/resources/queries`, where imports are looked up after the query file's own directory.

```sh
bprobe --sources build/boot-4.2.classpath --with 'domain spring' --query-file my.query
bprobe --sources build/boot-4.2.classpath --path spring/src/test/resources/queries --query-file chains.query
```

The shipped example queries in `spring/src/test/resources/queries/*.query` are a good library to start from.
They define reusable pieces (`chainRoots`, `chainOf`, `handlesSome`, …) that your own queries can import with `import def … from "security-rules.query"`.

## First queries

Is there a bean named `greetingController`?

```
exists bean b where b.name == "greetingController"
```
```
-- TRUE, complete
diagnostic INFO STOPPED_AT_MATCH: exists stopped at its first TRUE row: the rows after it weren't read, so their completeness and diagnostics aren't in this result @ -
```

Every bean whose class carries `@Controller`, written or through a meta-annotation such as `@RestController`:

```
from bean b
where b.class has @Controller
select b.name, b.source
```
```
-- 23 rows, complete: b.name | b.source
"anyMethodController" | fixture.handlers.AnyMethodController
"bindingController" | fixture.handlers.BindingController
"catalogController" | fixture.handlers.CatalogController
…
"warehouseController" | fixture.handlers.WarehouseController
```

A query binds variables to relations in `from`, filters them in `where` and picks columns in `select`; `orderedBy` and `groupedBy` (with `count()`) follow it.
Each result starts with a `--` header: how many rows (or, for `exists`, the answer), whether the result is complete, the settings and assumptions in force, and the column names.

With several `--sources`, each scan's results come under its own `== name ==` heading, which makes version differences easy to see.
The matcher Spring Security's `requestMatchers(String...)` builds, per fixture generation:

```sh
echo 'from requestMatcherDefault d select d.kind, d.reason' \
  | bprobe --sources build/boot-2.7.classpath build/boot-3.5.classpath build/boot-4.2.classpath --with 'domain spring'
```
```
== boot-2.7 ==
-- 0 rows, complete: d.kind | d.reason

== boot-3.5 ==
-- 1 row, complete: d.kind | d.reason
MVC | "assumed: Boot's single DispatcherServlet at / (no servlet path, servlet registration or PathPatternRequestMatcher.Builder bean is declared)"
    because assumed: Boot's single DispatcherServlet at / (no servlet path, servlet registration or PathPatternRequestMatcher.Builder bean is declared) @ o.s.s.c.a.w.AbstractRequestMatcherRegistry#requestMatchers

== boot-4.2 ==
-- 1 row, complete: d.kind | d.reason
PATH_PATTERN | "Security 7 builds a PathPatternRequestMatcher for every pattern"
    because Security 7 builds a PathPatternRequestMatcher for every pattern @ o.s.s.c.a.w.AbstractRequestMatcherRegistry#getRequestMatcherBuilder
```

Security 5.7 (Boot 2.7) has no `requestMatchers(String...)`, so there is no row.

## Reading results

### TRUE, FALSE and UNKNOWN

Every row and every value carries a truth: TRUE, FALSE or UNKNOWN.
A `select` drops FALSE rows and keeps UNKNOWN ones, labelled `[UNKNOWN]`.
A Boolean column prints its own truth.
Where the scan can't decide something, the answer is UNKNOWN with the reason, never a guessed FALSE.

```
from bean b
where b.declaredBy.package == "fixture.config" and b.name == "stagingBanner"
select b.name, enabled(b)
```
```
-- 1 row, complete: b.name | enabled(b)
"stagingBanner" | UNKNOWN
    because @Profile("staging & !legacy"): the config files activate no profiles, so the runtime decides which are active @ f.c.StagingOnlyConfig#stagingBanner
```

A value BjteProbe can't give (an attribute the step doesn't have, a property the files don't set) also prints `UNKNOWN`, unquoted, so it stays distinct from the string `"UNKNOWN"`.

`exists` is TRUE if any row is TRUE, FALSE only if there are no rows and everything it read is complete, and UNKNOWN otherwise.

### Evidence: `because`

The indented `because … @ location` lines under a row are its evidence: what settled it, and where, in the application or in the Spring class whose behaviour BjteProbe mirrors.
Read them before trusting or acting on an answer:

```
fixture.proxies.PaymentService#charge(fixture.proxies.Order) | TRUE | [@Transactional REQUIRED]
    because bean paymentService (PaymentService) is proxied (@Transactional REQUIRED on its methods), a CGLIB proxy @ f.p.OrderService#place:32
    because AopAutoConfiguration's ClassProxyingConfiguration (or CglibAutoProxyConfiguration with AspectJ) matches when spring.aop.proxy-target-class is true or missing, and forces the auto-proxy creator to proxy classes (Boot 2.7.18, 3.5.16, 4.2.0) @ o.s.b.a.a.AopAutoConfiguration$ClassProxyingConfiguration#new
    because @EnableTransactionManagement on ProxyConfig: BeanFactoryTransactionAttributeSourceAdvisor, ordered by @EnableTransactionManagement's order; … @ o.s.t.a.ProxyTransactionManagementConfiguration#transactionAdvisor
```

Other row labels: `[AMBIGUOUS]` (several beans could be injected, and the answer is read for each, as a branch), `[partial]`, and `assuming …` (the premises the row rests on; see [Assumptions](#assumptions)).

### Completeness

The header says `complete` or `partial`.
Complete means a missing row is a real absence.
Partial means something behind the answer was read only in part (a value cut at a nesting bound, a security chain the grammar couldn't fully follow), so a row may be hidden.
A partial result with no rows is "nothing found so far", not "nothing there".

A flow through twelve nested calls has no call-depth bound; `flowDepth` bounds only objects of one allocation site nested in each other, and the header names it whatever its value:

```
flow fixture.lineage.Leaf#salary source fixture.lineage.Chain#hop12(..)
with flowDepth 32 {
    flow fixture.lineage.Leaf#salary source fixture.lineage.Chain#hop12(..)
}
```
```
-- 1 row, complete, under flowDepth 16: flow
fixture.lineage.Chain#hop12(fixture.lineage.PayEntry) -> fixture.lineage.Chain#start(fixture.lineage.PayEntry) at return.salary DIRECT
    because Leaf.salary read from Chain#hop12()@Chain#hop11@L55 in Chain#start @ f.l.Chain#start

-- 1 row, complete, under flowDepth 32: flow
fixture.lineage.Chain#hop12(fixture.lineage.PayEntry) -> fixture.lineage.Chain#start(fixture.lineage.PayEntry) at return.salary DIRECT
    because Leaf.salary read from Chain#hop12()@Chain#hop11@L55 in Chain#start @ f.l.Chain#start
```

`with` scopes settings such as `flowDepth` to a block; `--with` sets them for every statement.
The bounds and what they cost are in [limitations.md](limitations.md).

### Diagnostics

Problems in the query itself are reported before anything runs, with the position, and `bprobe` exits with status 1.
`trace` holds the steps of several builder grammars, and `patterns` is an attribute of only some of them, so this query, saved as `narrow.query`, doesn't check:

```
from trace s
where s.kind == "Match"
select s.method, s.patterns
```
```
narrow.query:3:18: error NEEDS_NARROWING: s.patterns needs to know which grammar s is: narrow s first, with 's.grammar == "webMvcFn" and ...' in the where clause, or read it on webMvcFn's rows only, with no value on the others: s.*webMvcFn.patterns (patterns is an attribute of webMvcFn, webFluxFn, httpSecurity, serverHttpSecurity; for several, write 's.grammar == "webMvcFn" or s.grammar == "webFluxFn"')
  select s.method, s.patterns
                   ^^^^^^^^^^
```

With `where s.grammar == "httpSecurity" and s.kind == "Match"` it runs.

Warnings (such as `LITERAL_CLASS_ABSENT` for a class the scan doesn't have) don't stop the run.
Results can carry `diagnostic` lines too: `INFO` notes (`STOPPED_AT_MATCH`: an `exists` stopped at its first TRUE row; `TRACE_READ_PAST`: a call the security grammar doesn't recognise, and whether it could matter), and `WARNING`s such as `HYPOTHETICAL_VERSION`.
The codes are listed in the [reference](query-language.md).

## Definitions and imports

`def` names a query or a condition so it can be reused, like a view.
A definition whose body is a query is used in `from`; one whose body is an `exists` is a Boolean condition:

```
def configBeans() = from bean b where b.declaredBy.package == "fixture.config" select b
def boot() = from component c where c.name == "spring-boot" select c
```

`import def a, b from "file.query"` brings in another file's definitions.
The examples below import the shipped `security-rules.query` and `security-endpoints.query`.

## Endpoints

The `handler` relation has one row per endpoint: each annotated handler method, and each route of a router function.

```
from handler h
where h.type == fixture.web.GreetingController
select h.method, h.httpMethods, h.patterns, h.request, writesBody(h), !responseType(h)
```
```
-- 2 rows, complete: h.method | h.httpMethods | h.patterns | h.request | writesBody(h) | !responseType(h)
fixture.web.GreetingController#greet(java.lang.String) | ["GET"] | ["/greetings/{name}"] | GET,HEAD /greetings/{name} (PATH_PATTERN) | TRUE | fixture.web.Greeting
    because GreetingController has @ResponseBody (through @RestController): the return value is the body @ …
fixture.web.GreetingController#create(fixture.web.Greeting) | ["POST"] | ["/greetings"] | POST /greetings (PATH_PATTERN) | TRUE | fixture.web.Greeting
    because GreetingController has @ResponseBody (through @RestController): the return value is the body @ …
```

`h.patterns` is the paths as Spring combines the class's and the method's mappings.
`h.request` is the set of requests the endpoint answers, as Spring Security sees them: here a GET mapping also answers HEAD.
`!f(x)` keeps a row where `f` has no value (a handler that writes no body has no `responseType`).

What each parameter is bound from:

```
from handler h, h.method.parameters p
where h.type == fixture.web.GreetingController
select h.method, p.name, p.type, binding(p)
```
```
-- 2 rows, complete: h.method | p.name | p.type | binding(p)
fixture.web.GreetingController#greet(java.lang.String) | "name" | java.lang.String | PATH_VARIABLE
    because fixture.web.GreetingController#greet(java.lang.String) param 0 has @PathVariable: PATH_VARIABLE @ …
fixture.web.GreetingController#create(fixture.web.Greeting) | "greeting" | fixture.web.Greeting | REQUEST_BODY
    because fixture.web.GreetingController#create(fixture.web.Greeting) param 0 has @RequestBody: REQUEST_BODY @ …
```

`endpoints.query` and `handlers.query` have more: a handler's calls into the application and whether a proxy stands in between (`proxied(c)`, `advice(c)`), overlapping mappings, router functions and path prefixes.

## Security rules

Security configuration is read as a **trace**: the steps each `SecurityFilterChain` bean method (or a Security 5.x `WebSecurityConfigurerAdapter`'s `configure`) applies to its `HttpSecurity`, in order.
The steps of one chain, in `fixture.security.chain.FilterChainSecurityConfig`:

```java
http.securityMatcher("/public/**").authorizeHttpRequests(authz -> authz
                .requestMatchers("/public/**").permitAll()
                .requestMatchers(HttpMethod.POST, "/admin/**").hasRole("ADMIN")
                .anyRequest().authenticated())
        .httpBasic(Customizer.withDefaults())
        .csrf(csrf -> csrf.disable());
```
```
from trace s
where s.grammar == "httpSecurity" and s.method.owner == fixture.security.chain.FilterChainSecurityConfig
select s.index, s.kind, s.effect
orderedBy s.root, s.index
```
```
-- 13 rows, partial: s.index | s.kind | s.effect
0 | "" | ""
1 | "SecurityMatcher" | "SecurityMatcher(REQUEST, [\"/public/**\"])"
2 | "Authorize" | "Authorize(MANAGER)"
3 | "Match" | "Match(REQUEST, [\"/public/**\"])"
4 | "Access" | "Access(permitAll)"
5 | "Match" | "Match(REQUEST, HttpMethod.POST, [\"/admin/**\"])"
6 | "Access" | "Access(hasRole, [\"ADMIN\"])"
7 | "AnyRequest" | "AnyRequest"
8 | "Access" | "Access(authenticated)"
9 | "Authentication" | "Authentication(HTTP_BASIC)"
10 | "Configure" | "Configure(csrf)"
11 | "Disable" | "Disable"
12 | "" | ""
diagnostic INFO TRACE_READ_PAST: httpSecurity: URLS.dispatcherTypeMatchers reads past withObjectPostProcessor, which the grammar doesn't recognise; …
```

The result is partial because `trace` as a whole is: another chain in the scan reads past a call the grammar doesn't know.
A read narrowed to one chain's steps (`s.root == c.root`) is as complete as that chain, but `s` is read once for every row of `c`, including the rows the where clause drops, and each of those reads counts.
So narrow `c` to the rows you want in its own source (a definition such as `chainRoots()` below, or a subquery), or narrow `s` by grammar too, as above; see [Partitions and completeness](query-language.md#partitions-and-completeness).

### Chains

`security-rules.query` defines `chainRoots()` (where each chain starts) and `chainOf(m)` (the chain bean a traced method builds).
The chains, in the order Spring tries them:

```
import def chainRoots, chainOf, hasSecurityMatcher from "security-rules.query"
with domain spring {
from chainRoots() c, chainOf(c.method) b
select b.name, enabled(b), order(b), hasSecurityMatcher(c.root)
orderedBy not enabled(b), priorityOrdered(b), order(b), registered(b)
}
```
```sh
bprobe --sources build/boot-4.2.classpath --path spring/src/test/resources/queries --query-file chains.query
```
```
-- 16 rows, complete: b.name | enabled(b) | order(b) | hasSecurityMatcher(c.root)
"api" | TRUE | 0 | TRUE
    because @Order(0) on fixture.security.chain.FilterChainSecurityConfig#api(…) @ …
"adminChain" | TRUE | 1 | TRUE
…
"dispatch" | TRUE | 2147483647 | TRUE  [UNKNOWN]
    because no @Order, @Priority or Ordered: Spring's default, Ordered.LOWEST_PRECEDENCE @ …
    …
    because fixture.security.dispatch.DispatcherSecurityConfig#dispatch and fixture.security.negated.NegatedSecurityConfig#accounts are registered by different classes, so Spring's registration order, which the scan doesn't know, decides between their equal orders @ -
…
"apiChain" | FALSE | 1 | TRUE
    because Boot deduces SERVLET from the classpath (Servlet present, …) @ o.s.b.WebApplicationType#deduce
    because @ConditionalOnWebApplication(type=REACTIVE): spring.main.web-application-type is not set in the config files, so Boot's deduction decides: SERVLET @ …
…
```

`orderedBy` sorts by its keys in turn.
The shipped files often separate keys with `then` instead of a comma (`priorityOrdered(b) then order(b)`); the two mean the same.
`enabled(b)` reads the bean's conditions (`@Profile`, `@ConditionalOn…`) against the scanned config files.
Two chains of equal order from different classes have an UNKNOWN place: Spring's order there depends on the order it finds the classes in.
The reactive chains are listed but FALSE: Boot runs this application as a servlet one.

The same definitions work on Security 5.x adapters.
On the Boot 2.7 fixture, and on 4.2, which has no adapters:

```
import def chainRoots, chainOf from "security-rules.query"
from chainRoots() c, chainOf(c.method) b
where b.class == WebSecurityConfigurerAdapter
select b.name, enabled(b), c.method
```
```
== boot-2.7 ==
-- 2 rows, complete: b.name | enabled(b) | c.method
"adapterSecurityConfig" | FALSE | fixture.security.adapter.AdapterSecurityConfig#configure(org.springframework.security.config.annotation.web.builders.HttpSecurity)
    because fixture.security.adapters is not set in the config files, and matchIfMissing is false @ f.s.a.AdapterSecurityConfig
"adminAdapterConfig" | FALSE | …

== boot-4.2 ==
-- 0 rows, complete: b.name | enabled(b) | c.method
diagnostic INFO STOPPED_AT_MATCH: beanMethodIs's exists stopped at its first TRUE row: …
diagnostic INFO TRACE_READ_PAST: httpSecurity: URLS.dispatcherTypeMatchers reads past withObjectPostProcessor, which the grammar doesn't recognise; …
```

### Rules

A rule's step points at its matcher step through `r.matcher`.
One chain's rules, with their matchers:

```
import def chainRoots, chainOf from "security-rules.query"
with domain spring {
from chainRoots() c, chainOf(c.method) b, trace r, trace m
where b.name == "api" and r.root == c.root and r.grammar == "httpSecurity" and r.kind == "Access"
    and m.root == r.root and m.index == r.matcher and m.grammar == "httpSecurity"
select m.kind, m.httpMethod, m.patterns, r.rule, r.ruleArgs
orderedBy m.index
}
```
```
-- 3 rows, partial: m.kind | m.httpMethod | m.patterns | r.rule | r.ruleArgs
"Match" | UNKNOWN | ["/public/**"] | "permitAll" | []
"Match" | "POST" | ["/admin/**"] | "hasRole" | ["ADMIN"]
"AnyRequest" | UNKNOWN | UNKNOWN | "authenticated" | []
diagnostic INFO STOPPED_AT_MATCH: beanMethodIs's exists stopped at its first TRUE row: …
diagnostic INFO TRACE_READ_PAST: httpSecurity: URLS.dispatcherTypeMatchers reads past withObjectPostProcessor, which the grammar doesn't recognise; …
```

A matcher with no HTTP method has no `httpMethod`, which prints `UNKNOWN`.
Attributes such as `matcherKind` or `rule` belong to some steps only, so the checker asks you to narrow a step to its grammar first (`r.grammar == "httpSecurity"`); without that you get `NEEDS_NARROWING`, as in [Diagnostics](#diagnostics).

### Findings

`security-findings.query` turns the steps into findings, one statement each.
Its examples need the fixture's `findings` source set (`fixtures/boot-4.2/src/findings`), so make a `.classpath` file for it with the recipe from [Running the examples](#running-the-examples), `s=findings` this time, and run the whole file on it:

```sh
m=fixtures/boot-4.2/build/fixture/manifest.txt; s=findings
{ grep -E "^sourceSet\.$s\.(classes|resources)=" $m | sed "s/^sourceSet\.$s\.//"
  grep "^sourceSet\.$s\.library\." $m | cut -f2 | sed 's/^/lib=/'; } > build/boot-4.2-findings.classpath
bprobe --sources build/boot-4.2-findings.classpath --path spring/src/test/resources/queries \
  --query-file spring/src/test/resources/queries/security-findings.query
```

Three of its statements and their results follow.
They are written for both servlet and WebFlux chains, hence the `or` of two grammars.
Chains whose first rule is `anyRequest().permitAll()` or `denyAll()`:

```
def matchesBefore(root: Location, index: Int) = exists trace x
    where x.root == root and (x.grammar == "httpSecurity" or x.grammar == "serverHttpSecurity") and x.kind == "Match"
        and x.index < index

from chainRoots() c, chainOf(c.method) b, trace m, trace r
where m.root == c.root and (m.grammar == "httpSecurity" or m.grammar == "serverHttpSecurity") and m.kind == "AnyRequest"
    and r.root == m.root and (r.grammar == "httpSecurity" or r.grammar == "serverHttpSecurity") and r.kind == "Access"
    and r.matcher == m.index and (r.rule == "permitAll" or r.rule == "denyAll") and not matchesBefore(m.root, m.index)
select c.grammar, b.name, enabled(b), r.rule, hasSecurityMatcher(c.root)
orderedBy c.grammar, not enabled(b), priorityOrdered(b) then order(b), registered(b)
```
```
-- 3 rows, complete: c.grammar | b.name | enabled(b) | r.rule | hasSecurityMatcher(c.root)
"httpSecurity" | "openChain" | TRUE | "permitAll" | TRUE
"httpSecurity" | "closedChain" | TRUE | "denyAll" | TRUE
"httpSecurity" | "reportsAgainChain" | TRUE | "permitAll" | TRUE
diagnostic ERROR STARTUP_REFUSED: requestMatchers after anyRequest() in fixture.findings.DuplicateMatchersConfig#openChain(org.springframework.security.config.annotation.web.builders.HttpSecurity) stops the application from starting: …
diagnostic INFO STOPPED_AT_MATCH: beanMethodIs's exists stopped at its first TRUE row: …
…
```

Rules after `anyRequest()`, which Security refuses at startup in every version ("Can't configure requestMatchers after anyRequest"), so the chain's `trace` has a `STARTUP_REFUSED` error too:

```
from chainRoots() c, chainOf(c.method) b, trace a, trace m
where a.root == c.root and (a.grammar == "httpSecurity" or a.grammar == "serverHttpSecurity") and a.kind == "AnyRequest"
    and (m.grammar == "httpSecurity" or m.grammar == "serverHttpSecurity") and m.root == a.root and m.kind == "Match"
    and a.index < m.index
select c.grammar, b.name, enabled(b), m.matcherKind, m.httpMethod, m.patterns, m.request
orderedBy c.grammar, not enabled(b), priorityOrdered(b), order(b), registered(b), m.index
```
```
-- 1 row, complete: c.grammar | b.name | enabled(b) | m.matcherKind | m.httpMethod | m.patterns | m.request
"httpSecurity" | "openChain" | TRUE | REQUEST | UNKNOWN | ["/open/admin/**"] | /open/admin/** (PATH_PATTERN)
diagnostic ERROR STARTUP_REFUSED: requestMatchers after anyRequest() in fixture.findings.DuplicateMatchersConfig#openChain(org.springframework.security.config.annotation.web.builders.HttpSecurity) stops the application from starting: …
diagnostic INFO STOPPED_AT_MATCH: beanMethodIs's exists stopped at its first TRUE row: …
```

And what Security refuses at startup, a version fact (the `chainValidation` relation): Security 6.4 and later throw for a chain after one with no `securityMatcher`, 6.5 and later for two neighbouring chains with equal matchers.
The second check, on Boot 4.2 (`chainBefore` and `chainBetween` are definitions in the shipped files):

```
from chainValidation v, chainRoots() c, chainOf(c.method) b, trace s, chainRoots() d, chainOf(d.method) e, trace t
where v.check == "DUPLICATE_MATCHERS" and v.stack == "SERVLET" and v.compares == "NEXT"
    and c.grammar == "httpSecurity" and s.root == c.root and s.grammar == "httpSecurity" and s.kind == "SecurityMatcher"
    and d.grammar == c.grammar and d.root != c.root and t.root == d.root and t.grammar == "httpSecurity" and t.kind == "SecurityMatcher"
    and s.matcherKind == t.matcherKind and s.patterns == t.patterns and enabled(b) and enabled(e) and chainBefore(b, e)
    and covers(s.request, t.request) and covers(t.request, s.request) and not chainBetween(c.grammar, b, e)
select "refused at startup", c.grammar, b.name, e.name, s.request, v.exception, v.source
orderedBy c.grammar, priorityOrdered(b), order(b), registered(b), priorityOrdered(e), order(e), registered(e)
```
```
-- 1 row, complete: "refused at startup" | c.grammar | b.name | e.name | s.request | v.exception | v.source
"refused at startup" | "httpSecurity" | "openChain" | "closedChain" | /open/** (PATH_PATTERN) | org.springframework.security.web.UnreachableFilterChainException | org.springframework.security.config.annotation.web.builders.WebSecurityFilterChainValidator#checkForDuplicateMatchers
    because WebSecurityFilterChainValidator throws UnreachableFilterChainException for a chain whose request matcher equals (equals()) the one of the chain right before it: the application doesn't start @ …
…
```

The same file finds `WebSecurity.ignoring()` matchers, `permitAll` fallbacks and chains whose matchers overlap.

### Method security

Method annotations are rows too, with typed attributes (`a.value` on `@Secured` is a list of roles).
`security-findings.query` finds annotations no enabling annotation switches on, so Spring ignores them.
The statement for annotations on the method itself, on the main Boot 4.2 fixture:

```
import def switchedOn from "security-rules.query"
from method m, m.annotation a, methodSecurityDefault d
where d.governs == a.annotation and d.enabler == EnableMethodSecurity and not switchedOn(a.annotation)
select m, a.annotation, a.root, d.attribute
```
```
-- 5 rows, complete, under scope App: m | a.annotation | a.root | d.attribute
fixture.methodsecurity.families.FamiliesService#rotateKeys() | org.springframework.security.access.annotation.Secured | org.springframework.security.access.annotation.Secured | "securedEnabled"
    because securedEnabled() defaults to false @ o.s.s.c.a.m.c.EnableMethodSecurity#securedEnabled
fixture.methodsecurity.families.FamiliesService#auditLog() | jakarta.annotation.security.RolesAllowed | jakarta.annotation.security.RolesAllowed | "jsr250Enabled"
    because jsr250Enabled() defaults to false @ …
…
```

`method-security.query` lists the annotations at each level Spring's lookup reads (method, class, overridden methods, supertypes), and `security-defaults.query` the defaults Security and Boot apply at the scanned versions: the role prefix, the dispatcher types `authorizeHttpRequests` checks, Boot's default chain.

## Which rule governs an endpoint

Joining endpoints to rules is the core question: for each endpoint, which chain handles its requests, and which rule in that chain decides them.
There is no special construct for it.
`security-endpoints.query` writes Spring Security's order as definitions:

- `ignoring()` is tried first; `ignoredAll(r)` / `ignoredSome(r)`: it takes every request of `r`, or some.
- Chains are tried in order; `handlesSome(c, b, r)`: the chain is built, its `securityMatcher` meets `r`, and neither `ignoring()` nor an earlier chain takes all of `r`.
  `handlesAll` is the same with "every request".
- In that chain, the first rule whose matcher matches decides; `earlierRuleCovers(m, r)` rules out matchers an earlier one shadows.

Matching is on request sets: `covers(a, b)` (every request of `b` is in `a`) and `overlaps(a, b)` (some request is in both), both three-valued.

```
import def chainRoots, chainOf from "security-rules.query"
import def chainMeets, handlesSome, matchersOf, rulesOf, earlierRuleCovers, earlierRuleMeets from "security-endpoints.query"
with domain spring {
from handler h, chainRoots() c, chainOf(c.method) b, matchersOf(c) m, rulesOf(m) r
where h.type == fixture.handlers.SecuredPathsController and c.grammar == "httpSecurity" and h.stack == "SERVLET"
    and m.grammar == "httpSecurity" and r.grammar == "httpSecurity"
    and enabled(b) and chainMeets(c, h.request) and overlaps(m.request, h.request) and not earlierRuleCovers(m, h.request)
    and handlesSome(c, b, h.request)
select h.request, b.name, m.request, r.effect, covers(m.request, h.request) and not earlierRuleMeets(m, h.request)
orderedBy h.method, m.index
}
```
```
-- 2 rows, partial: h.request | b.name | m.request | r.effect | covers(m.request, h.request) and not earlierRuleMeets(m, h.request)
GET,HEAD /public/info (PATH_PATTERN) | "api" | /public/** (PATH_PATTERN) | "Access(permitAll)" | TRUE
POST /admin/reset (PATH_PATTERN) | "adminChain" | /** (PATH_PATTERN) | "Access(hasRole, [\"ADMIN\"])" | TRUE
diagnostic INFO STOPPED_AT_MATCH: beanMethodIs's exists stopped at its first TRUE row: …
…
```

The last column is TRUE when that rule decides every request of the endpoint; an endpoint split between two rules has a row for each, neither TRUE.
The controller's third endpoint, `GET /status`, has no row: `ignoring()` takes it.
Conditions go first in the `where` clause where they are cheap and drop most rows; `and` stops at its first FALSE.

The file has the other endpoint questions as ready-made statements: endpoints `ignoring()` reaches, endpoints no chain handles, endpoints open to anonymous requests (every deciding rule `permitAll`, and requests no rule matches let through, which `unmatchedRequest` decides by version), and rules no endpoint reaches.
Where a request can't be settled, the answer says why.
An endpoint whose path has a placeholder the files don't fix:

```
import def ignoredSome, ignoredAll from "security-endpoints.query"
from handler h
where h.stack == "SERVLET" and ignoredSome(h.request)
select h.method, h.request, ignoredAll(h.request)
orderedBy h.method
```
```
-- 6 rows, complete: h.method | h.request | ignoredAll(h.request)
fixture.annotations.ConventionController#status() | GET,HEAD /status (PATH_PATTERN) | FALSE
…
fixture.handlers.PlaceholderController#items() | GET,HEAD <?>/items (PATH_PATTERN) | UNKNOWN  [UNKNOWN]
    because ${fixture.handlers.base:/ph} isn't known, so whether some request matches both GET /ignored-union/status (PATH_PATTERN); …; GET /status (PATH_PATTERN) and GET,HEAD <?>/items (PATH_PATTERN) isn't known @ f.h.PlaceholderController#items
    …
…
fixture.handlers.SecuredPathsController#status() | GET,HEAD /status (PATH_PATTERN) | FALSE
fixture.security.ignoredunion.IgnoredUnionController#status() | GET,HEAD /ignored-union/status (PATH_PATTERN) | TRUE
diagnostic INFO STOPPED_AT_MATCH: ignoredAll's exists stopped at its first TRUE row: …
…
```

`ignoring()` matches `GET /status` only, so the `HEAD /status` the mapping also answers still goes to the chains: `ignoredAll` is FALSE.
`<?>` in a request is a hole, a part the code doesn't fix.

## Flows

`flow` follows a value through the code: a field (`Employee#salary`), every field of a class, or a type (`String`), from a **source** (a method's return, or parameters) to a **sink** (a method's parameters, or its return).

What reaches `SalaryMessage`'s constructor from `Employee.salary`:

```
flow fixture.lineage.Employee#salary sink fixture.lineage.SalaryMessage#new(..)
```
```
-- 1 row, complete, under flowDepth 16: flow
fixture.lineage.Salaries#raise(fixture.lineage.Employee) -> fixture.lineage.SalaryMessage#new(java.lang.String, java.math.BigDecimal) param 1 at arg1 DIRECT
    because Employee.salary read from p0(employee) in Salaries#raise @ f.l.Salaries#publish:15
```

Sources and sinks can be queries.
Request parameters that reach a SQL string:

```
flow String
  source (from handler h, h.method.parameters p where binding(p) == "REQUEST_PARAM" select p)
  sink JdbcTemplate#queryForList(..) param 0
```
```
-- 1 row, complete, under flowDepth 16: flow
fixture.proxies.OrderController#search(java.lang.String) -> org.springframework.jdbc.core.JdbcTemplate#queryForList(java.lang.String) param 0 at arg0 DERIVED
    because the value read from p0(name) in OrderController#search @ f.p.OrderRepository#search:23
    because fixture.proxies.OrderController#search(java.lang.String) param 0 has @RequestParam: REQUEST_PARAM @ …
```

`DIRECT` is the value itself, `DERIVED` something computed from it (here, a concatenation into the SQL).
A flow is a relation, so it can be bound and filtered like one:

```
from (flow String source (from handler h, h.method.parameters p where binding(p) == "REQUEST_PARAM" select p)) f
where f.end.owner.origin == "APPLICATION"
select f.start, f.end, f.kind
```
```
-- 4 rows, complete, under flowDepth 16: f.start | f.end | f.kind
fixture.proxies.OrderController#search(java.lang.String) | fixture.proxies.OrderController#search(java.lang.String) | "DERIVED"
    …
…
fixture.routedcalls.RoutedOrderHandler#create(org.springframework.web.servlet.function.ServerRequest) | fixture.proxies.AuditPort#record(java.lang.String) | "DERIVED"  [UNKNOWN]
    …
    because a functional handler isn't invoked through argument resolvers: … handles a route, and Spring passes it the request as it is @ …
```

Flow follows calls the way Spring dispatches them: through proxies, to the bean Spring injects, and to each candidate of an ambiguous injection.
`flow.query` has worked cases of each.
What flow doesn't model is in [limitations.md](limitations.md).

## Assumptions

Some answers depend on the deployment, not the code: which profiles are active, properties set outside the files, which auto-configurations Boot applies.
BjteProbe doesn't guess these.
With nothing stated they stay UNKNOWN, with a `because` saying so.
An **assumption** states the premise, and the answer follows from it; every row that rests on it says so.

The `stagingBanner` bean from [TRUE, FALSE and UNKNOWN](#true-false-and-unknown), under each premise, with `--assume` on the command line:

```sh
bprobe --sources build/boot-4.2.classpath --with 'domain spring' --assume 'profiles("staging")' --query-file staging.query
```
```
-- 1 row, complete, assumptions <cli> = profiles("staging"): b.name | enabled(b)
"stagingBanner" | TRUE  assuming profiles("staging")
    because @Profile("staging & !legacy") matches active profiles [staging] @ f.c.StagingOnlyConfig#stagingBanner
```
```sh
bprobe --sources build/boot-4.2.classpath --with 'domain spring' --assume 'config closed' --query-file staging.query
```
```
-- 1 row, complete, assumptions <cli> = config closed: b.name | enabled(b)
"stagingBanner" | FALSE  assuming config closed
    because @Profile("staging & !legacy") doesn't match active profiles [default] @ f.c.StagingOnlyConfig#stagingBanner
```

- `profiles("a", "b")`: exactly these profiles are active.
- `config closed`: the scanned config files are the whole configuration.
  A property they don't set is missing, and if they activate no profile, the default profiles apply (`spring.profiles.default`, else `default`).
- `autoconfigured("X")` / `notAutoconfigured("X")`: Boot applies, or doesn't apply, the auto-configuration `X`.
- `version("spring-boot", "3.0.0")`: read the scan as if that version ran.
  Strategies change; the classes stay the scanned ones, and the result warns `HYPOTHETICAL_VERSION`.

In a query, `assuming` goes at the end of a top-level statement:

```
from configBeans() b where enabled(b) select b.name assuming profiles("staging")
```
```
-- 10 rows, complete: b.name
"auditConfig"
"cloudOnlyService"  [UNKNOWN]
    because @Conditional is decided by the running application @ f.c.CloudOnlyService
…
"stagingBanner"  assuming profiles("staging")
    because @Profile("staging & !legacy") matches active profiles [staging] @ f.c.StagingOnlyConfig#stagingBanner
…
```

A row lists only the assumptions its truth relied on, so `auditConfig` lists none.
`cloudOnlyService` stays UNKNOWN: a custom `@Conditional` is not something any assumption decides.
Under `config closed` the same query has 8 rows, since the select drops the FALSE ones (`stagingBanner` and its configuration).

A property, three ways:

```
def boot() = from component c where c.name == "spring-boot" select c
from boot() c select propertyValue("fixture.users-endpoint"), propertyValue("fixture.feature"), propertyValue("fixture.audit.enabled")
from boot() c select propertyValue("fixture.users-endpoint"), propertyValue("fixture.feature") assuming profiles("staging")
from boot() c select propertyValue("fixture.audit.enabled") assuming config closed
```
```
== boot-3.5 ==
-- 1 row, complete: propertyValue("fixture.users-endpoint") | propertyValue("fixture.feature") | propertyValue("fixture.audit.enabled")
"http://users-service/users" | "off" | UNKNOWN  [UNKNOWN]
    because fixture.users-endpoint reads fixture.users-url, which is set by a profile-specific document, and the runtime decides which profiles are active @ build/resources/main!/application.yml:12
    because fixture.audit.enabled is not set in the config files, so the runtime decides it @ -

-- 1 row, complete: propertyValue("fixture.users-endpoint") | propertyValue("fixture.feature")
"http://users-service.staging/users" | "off"  assuming profiles("staging")

-- 0 rows, complete: propertyValue("fixture.audit.enabled")
```

Under `config closed` the property is missing, and a column with no value drops its row.

### Named configurations

To run a block of statements under one premise, declare a configuration and switch it on with `with`.
The header then names it:

```
assumptions staging = profiles("staging")
with domain spring, assumptions staging {
    from bean b where b.name == "stagingBanner" or b.name == "auditTrail" or b.name == "cloudOnlyService"
    select b.name, enabled(b)
}
```
```
-- 3 rows, complete, assumptions staging = profiles("staging"): b.name | enabled(b)
"auditTrail" | FALSE
    because fixture.audit.enabled is not set in the config files, and matchIfMissing is false @ f.c.AuditConfig#auditTrail
"cloudOnlyService" | UNKNOWN
    because @Conditional is decided by the running application @ f.c.CloudOnlyService
"stagingBanner" | TRUE  assuming profiles("staging")
    because @Profile("staging & !legacy") matches active profiles [staging] @ f.c.StagingOnlyConfig#stagingBanner
```

The nearest premise wins: a nested block's configuration, or a statement's own `assuming`, replaces one about the same thing (the active profiles, one auto-configuration) and adds to the rest.

### When not to assume

An assumption fits only an UNKNOWN that comes from the deployment.
Read the `because` first: "the runtime decides which are active" or "is not set in the config files" call for one; "@Conditional is decided by the running application" is a gap in what BjteProbe models, and no assumption changes it.
Never add one just to make an answer look settled.

### The writing-assumptions skill for Claude Code

The repository ships a [Claude Code](https://claude.com/claude-code) skill in `.claude/skills/writing-assumptions/`.
It covers writing and reviewing assumptions in the text and Java DSLs: which kind decides which `because`, the rules for configurations and nesting, every checker error and warning about assumptions, how to read `assuming` labels and headers, and worked examples (`references/examples.md`) on the fixtures.
Claude Code picks it up automatically when it works in this repository; ask it, for example, to "add an assumption so this UNKNOWN is settled" or "why does this row say `assuming profiles("mail")`", and it loads the skill.

## Where next

- [query-language.md](query-language.md): the grammar, types, meaning and every problem code.
- [domains.md](domains.md): the relations, functions and attributes each domain exports.
- [java-dsl.md](java-dsl.md): the same queries built in Java.
- [cli.md](cli.md): sources, output formats (text and JSON lines), exit codes and the TUI.
- [limitations.md](limitations.md): bounds, and what comes back UNKNOWN or wrong.
