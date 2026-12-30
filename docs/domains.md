# Domains

A query names two kinds of thing: **built-ins**, which the engine provides to every query, and **domain names**, which a query brings in with `with domain …`.
A domain is an extension of the engine, in a module of its own.
Everything that carries knowledge of a framework or library (Spring's beans, its security chains, its version facts) is a domain name.
This page says what is built in, how a query brings a domain in, what a domain can export, what each shipped domain provides, and how domains extend `ignoreDeadCode`.

The grammar of the language is in [query-language.md](query-language.md); how to add a domain is in [extending.md](extending.md).

## Built-ins

These are in scope in every query, with no `with domain`:

- **The language:** `from`, `where`, `select`, `def`, `exists`, `flow`, `with`, `assuming`, the operators, `groupedBy`, `orderedBy` and `count()`.
- **The language's own built-ins:** the value types `Annotation`, `TypeRef`, `MethodRef`, `FieldRef` and `Location`, the functions `type(x)`, `str(x)`, `startsWith`, `endsWith`, `contains`, `matches`, `exists(x)` and `size(list)`, the settings `timeout` and `verbosity`, and the assumption `version(..)`.
- **The code built-in** (`code-query`, `CodeSchema`): the relations `type`, `method` and `field`, their attributes and navigations (`m.parameters`, `m.calls`, `m.callers`, `f.reads`, …), what `==` and `===` mean against type, method and field references, the function `reaches(a, b)`, and the settings `scope`, `flowDepth` and `ignoreDeadCode`.
  It reads class files only and knows no library.

Anything else is a domain's.
Without the domain in scope it is an error that says which domain to add:

```console
$ echo 'from bean b select b.name' | bprobe --sources boot-4.2.classpath
<stdin>:1:6: error UNKNOWN_RELATION: There is no relation named bean here: bean is in domain spring (spring.beans): add 'with domain spring'
  from bean b select b.name
       ^^^^
```

## Bringing a domain in: `with domain`

A domain is a path of names: `spring.beans`, `spring.web`, `jackson`.
The first part is the **namespace** that bundles every area under it, so `with domain spring` brings in `spring.beans`, `spring.web` and the rest, and `with domain spring.web` brings in only that area.
Most queries use the namespace.

`domain` is a setting, written like `scope` or `flowDepth` and combinable with them:

```
with domain spring, scope (App or Beans) {
    from bean b, b.beanMethod m
    select b.name, order(b)
}
```

- **Several domains** are a list: `with domain [spring.beans, jackson] { … }`.
- **Nesting adds.** A nested `with domain` adds to the domains around it (unlike `scope`, which replaces):

  ```
  with domain spring.beans {
      with domain spring.web {
          from bean b, handler h
          where h.method.owner == b.class and b.name == "greetingController"
          select b.name, h.request
      }
  }
  ```
  ```
  -- 2 rows, complete: b.name | h.request
  "greetingController" | GET,HEAD /greetings/{name} (PATH_PATTERN)
  "greetingController" | POST /greetings (PATH_PATTERN)
  ```
- **A block's domains apply to its other settings:** `with domain spring, scope Beans` and `with scope Beans, domain spring` both read `Beans` as the spring domain's word.
- **From the command line**, `bprobe --with 'domain spring'` wraps every statement of the query file, so a file can be written without the block.
  A `with domain` in the file adds to it.
- **In Java**, the domain is part of `Settings` (`Settings.inheritAndOverride().domain("spring")`).
  A Java query's domains are derived from the handles it uses, and its printed text starts with the `with domain` block they need.
  See [java-dsl.md](java-dsl.md).
- **An unknown domain** is `SETTING_VALUE`, with the list of known domains.
- **Checking, not running.** The domain setting is read when names are resolved.
  A `def`'s body resolves its names in the domains where the `def` is declared, wherever it is called.
  A result doesn't list the domains among its settings.

### When two domains use one name

Relations, functions and definitions share one namespace per domain, and two domains may register the same name.
A name that two domains in scope register is `AMBIGUOUS_NAME`, and the message offers each qualified spelling.
A qualifier is the area's path or any trailing part of it that is unique: `web.covers(p, q)`, `spring.web.covers(p, q)`, `from web.handler h`.
There is no overloading by type.
A built-in can't be qualified, and no domain may register a built-in's name.
`has`, navigations, `flow`, assumptions and setting words can't be qualified in text.

The shipped domains register no name twice, so qualifying is optional:

```
with domain spring.web {
    from handler h where h.method.owner.simpleName == "GreetingController"
    select h.request, web.covers(h.request, h.request)
}
```
```
-- 2 rows, complete: h.request | web.covers(h.request, h.request)
GET,HEAD /greetings/{name} (PATH_PATTERN) | TRUE
POST /greetings (PATH_PATTERN) | TRUE
```

## Imports

There are two `import` forms, separate from domains:

- **Vocabulary imports** settle which annotation or type a simple name means: `import web.bind.annotation.*`, `import stereotype.{Component, Service}`.
  A simple name that only one vocabulary symbol has needs no import; one that several have is `AMBIGUOUS_NAME` until an import or the full id settles it.
  See [query-language.md](query-language.md).
- **Definition imports** make another query file's `def`s this file's, by name: `import def chainRoots, chainOf from "security-rules.query"`.
  Each definition is checked in its own file, with the domains around it there; the imported file's queries don't run.
  A text definition has one body on every scan and no Java handle; it never becomes part of a domain.
  `bprobe` resolves the path against the importing file's directory, then each `--path`.

`lib.query`:

```
with domain spring {
    def controllers() = from bean b where b.class has @RestController select b
}
```

`main.query`:

```
import web.bind.annotation.*
import def controllers from "lib.query"

with domain spring {
    from controllers() b, method m, m.annotation a
    where m.owner == b.class and a == @GetMapping
    select b.name, m.name
}
```

```console
$ bprobe --sources boot-4.2.classpath --query-file main.query
…
-- 38 rows, complete, under scope App: b.name | m.name
"anyMethodController" | "root"
"bindingController" | "read"
"bindingController" | "zones"
"bindingController" | "attributes"
…
"greetingController" | "greet"
…
```

## What a domain exports

A domain is registered in Java by a `SchemaProvider` (see [extending.md](extending.md)).
Under a domain it can register:

- **relations**, whose rows come from `FactStrategy`s (`bean`, `trace`, `property`);
- **functions**, Java `Fn1`/`Fn2` handles (`enabled(b)`, `covers(p, q)`, `role("ADMIN")`);
- **definitions**, Java DSL `Def`s, called by name rather than copied into the query (none of the shipped domains exports one);
- **assumptions** (`profiles(..)`, `config closed`, `autoconfigured(..)`), **settings**, and what **`flow`** means;
- **type names** a definition's parameter may write (`b: Bean`);
- **navigations** it adds to a type it doesn't own (`t.annotation` on the code built-in's `Type`);
- **variants and families** of an entity type (the grammars of `trace`'s rows, with their typed attributes);
- **words** for another's setting (`Beans` for `scope`);
- **inclusions**: the other domains it brings in for `ignoreDeadCode` (see [below](#live-code-and-ignoredeadcode)).

Each is visible only where its domain is in scope.
A setting's, assumption's or type's name is unique across domains; a relation's, function's or definition's may be shared.
Vocabulary symbols, and what `==` means between two types, belong to no domain.
The symbols a query can name are those the spring domain registers; the library domains' own vocabularies (`JacksonVocabulary`, `ServletVocabulary`, …) aren't registered, so their ids can't be named in a query ([type names and symbols](query-language.md#type-names-and-symbols)).

### Versions bind late

Checking a query doesn't depend on the scan: the domain fixes each name and its signature.
When the query runs, each scan picks the body that applies to its versions, through each strategy's `Applicability` (see [spring-versions.md](spring-versions.md)).
A name keeps one signature across every version it covers; behaviour that differs by version lives in the body.

A strategy or function may declare which versions of a library it is the body for (`FactStrategy.covers`, `Fn1.covering`).
Then:

- **the library is present at a version no body covers:** a relation has no rows and is **incomplete**, with a warning `NO_BODY` naming the name, the library and the version (`spring.beans.defaultOrder has no body for spring-framework 5.2.0`); a function call is undetermined, with that reason as evidence;
- **the library is absent** from a classpath given whole: a relation has no rows and is **complete** (an application without Spring Security has no security chains, a definite answer); a function call has no value, and the result carries a warning `LIBRARY_ABSENT`, once per function per statement;
- **the scan can't tell** whether the library is there (not every library given, no version shown): incomplete, and the `NO_BODY` warning says "may have no body".

## The spring domain

`SpringSchema` (`spring/src/main/java/dev/crain/bjteprobe/spring/SpringSchema.java`) registers every name below, each under its area, and nothing as a built-in.
The table lists the relations and functions; it is the full set the installed schema holds.

| Area | Relations | Functions | Also |
|---|---|---|---|
| `spring.platform` | `component`, `webApplicationType` | | |
| `spring.annotations` | `annotation`, `annotationSemantics` | `has` (behind `t has @X`) | the `annotation` navigation of `Type`, `Method`, `Field` and `Parameter`: merged annotations, meta-annotations and `@AliasFor` |
| `spring.environment` | `property`, `configDocument`, `activationKey`, `placeholderSyntax`, `profileExpressionSyntax` | `propertyValue`, `resolve`, `effective` | assumptions `profiles(..)`, `config closed`, `autoconfigured(..)`, `notAutoconfigured(..)`; type `PropertyName`; navigation `i.placeholders` |
| `spring.spel` | `spelSyntax` | `evaluate` | |
| `spring.autoconfig` | `registration` | | |
| `spring.beans` | `bean`, `injection`, `condition`, `componentScan`, `libraryImport`, `defaultOrder`, `builtObject`, `autowireRule`, `beanNameCheck` | `enabled`, `holds`, `getOrder`, `priorityOrdered`, `order`, `objectClass`, `registered`, `candidates` | the `Beans` word for `scope` |
| `spring.grammar` | `trace`, `matcherWriter`, `chainlessCallback` | | the grammars of `trace`'s rows (`httpSecurity`, `serverHttpSecurity`, `authority`, `webMvcFn`, `webFluxFn`, `httpClient`) and the families `WebSecurityEffect` and `RouterEffect` |
| `spring.security` | `requestMatcherDefault`, `authorizationDispatcherTypes`, `methodSecurityDefault`, `methodSecurityTemplates`, `reactiveMethodSecurityDefault`, `rolePrefix`, `bootDefaultChain`, `jwtAuthorityDefault`, `resourceServerProperty`, `adapterChainConflict`, `chainValidation`, `mvcMatcherFallback`, `unmatchedRequest` | `role`, `authority` | navigations `s.edge` (role hierarchy steps) and `m.customizerBean` |
| `spring.web` | `handler`, `handlerDetection`, `pathPrefix`, `mvcPathMatching`, `antPathMatching`, `webfluxPathMatching`, `routerFunctionsMatchable`, `parameterAnnotationInheritance`, `parameterNameDiscovery`, `simpleValueType`, `responseWrapper` | `covers`, `overlaps`, `moreSpecific`, `isHandler`, `resolvePlaceholders`, `binding`, `writesBody`, `responseType` | types `RequestPattern`, `PathDialect`, `Handler` |
| `spring.dataflow` | `proxyingDefault`, `adviceDefault`, `methodSecurityAdvice` | `targets`, `proxied`, `advice` | type `Advice`; what `flow` means; under this area the engine's call graph (`reaches`, `m.callers`) follows `targets(c)` |

Many relations in `spring.security`, `spring.web` and `spring.dataflow` are **version facts**: what Spring decides by default at the scan's versions, with the Spring class and member that decide it as evidence.
The query files under `spring/src/test/resources/queries/` use every area; [writing-queries.md](writing-queries.md) walks through them.

A few queries, one per area, run on the Boot 4.2 fixture (`bprobe --sources boot-4.2.classpath --query-file ex.query`, output trimmed):

```
with domain spring {
    from component c select c.name, c.version
    from type t where t.package == "fixture.web" and t has @RestController select t
    from injection i where i.bean.name == "limitsSettings" select i.member, evaluate(i.value)
    from requestMatcherDefault d select d
    from method m, m.calls c where m.owner.simpleName == "OrderController" and m.name == "place"
        select c.target, targets(c), proxied(c)
}
```

```
-- 6 rows, complete: c.name | c.version
"jackson3" | "3.1.8"
"reactor-core" | "3.9.0"
"servlet-api" | "6.1"
"spring-boot" | "4.2.0"
"spring-framework" | "7.1.0"
"spring-security" | "7.2.0"

-- 3 rows, complete, under scope App: t
fixture.web.GreetingApiController
fixture.web.GreetingController
fixture.web.NamedController

-- 2 rows, complete: i.member | evaluate(i.value)
"maxRequests" | "10"
"region" | UNKNOWN  [UNKNOWN]
    because #{systemProperties['fixture.region'] ?: '${fixture.region:eu}'} uses the default for fixture.region, which the config files don't set @ f.c.LimitsSettings#region
    because systemProperties is a bean or a property of the evaluation context, which the running application has @ f.c.LimitsSettings#region

-- 1 row, complete: d
PATH_PATTERN (VERSION)
    because Security 7 builds a PathPatternRequestMatcher for every pattern @ o.s.s.c.a.w.AbstractRequestMatcherRegistry#getRequestMatcherBuilder

-- 5 rows, complete, under scope App: c.target | targets(c) | proxied(c)
fixture.proxies.OrderController#check(fixture.proxies.Order) | [fixture.proxies.OrderController#check(fixture.proxies.Order)] | FALSE
    because a self-call: the receiver is this, the target object itself, not its proxy @ …
fixture.proxies.OrderService#place(fixture.proxies.Order) | [fixture.proxies.OrderService#place(fixture.proxies.Order)] | TRUE
    because bean orderService (OrderService) is proxied (@Transactional REQUIRED on its methods), a CGLIB proxy @ …
…
```

## What the spring domain's names mean

This section says, briefly, what the main spring names answer and where their answers stop.
Known wrong or missing answers are collected in [limitations.md](limitations.md).

### `trace` and its grammars

`trace` (`spring.grammar`) has one row per step of every application method's trace under each **grammar**, a model of one builder DSL: `httpSecurity` (servlet `HttpSecurity`), `serverHttpSecurity` (WebFlux `ServerHttpSecurity`), `authority` (JWT authority converters and role hierarchies), `webMvcFn` and `webFluxFn` (router functions) and `httpClient` (`RestTemplate`, `RestClient`, `WebClient` builders and calls).
Every step has `grammar` (which grammar it is), `method` (the method traced), `root` (where its chain entered the grammar; one chain per root), `index`, `receiver` (the index of the step whose result the call was made on, `-1` for a root), `depth`, `outcome`, `state`, `call`, `args`, `effect`, `kind`, `skipped`, `location` and `id`.

Each grammar declares further attributes as readings of its typed effect.
A query narrows to a grammar with `where s.grammar == "httpSecurity"`, or reads one attribute at the point of use with `s.*httpSecurity.matcherKind`; an attribute some grammars lack is `NEEDS_NARROWING` until it does.
A reading has no value on a step whose effect it doesn't read (`matcherKind` on an `Access` step), so narrow by `kind` too:

- **The web-security family** (`WebSecurityEffect`, shared by `httpSecurity` and `serverHttpSecurity`, so it reads on the union of the two): `matcherKind` (`ANT`, `MVC`, `REGEX`, `PATH_PATTERN`, `DISPATCHER_TYPE`, `REQUEST` for patterns given as strings, `CUSTOM`, `UNDETERMINED`, `ANY_REQUEST`), `httpMethod`, `patterns`, `matcherType`, `rule` and `ruleArgs` (on `Access`), `negatedRule` and `negatedArgs` (on `Not`), `configurer`, `mechanism` (on `Authentication`: `FORM_LOGIN`, `HTTP_BASIC`, `OAUTH2_RESOURCE_SERVER`, …), `filterPosition` and `filterType` (on `AddFilter`), `tokenFormat`, `setting` and `settingArgs`, `manager` and `managerOps` (an `access(AuthorizationManager)` argument read as a tree), `argObject` and `argType`, `matcher` (on `Access` and `Not`: the `index` of the matcher step the rule pairs with, so `m.root == r.root and m.index == r.matcher` joins a rule to its matcher) and `request` (below).
- **`httpSecurity`** adds `api` (`EXPRESSIONS` or `MANAGER`), `anchorType`, `dslType` and `servletPath` (5.x's `servletPath(..)` modifier, whose argument prefixes the matcher's patterns).
  **`serverHttpSecurity`** adds `anchorOrder` (the `SecurityWebFiltersOrder` constant).
- **`authority`**: `object` (where the configured object is made, so one converter's setters share it), `value`, `implied`, `valueType` and `valueObject`.
  The `spring.security` navigation `s.edge` gives a role-hierarchy step's edges (`higher`, `lower`), as Spring parses the hierarchy text.
- **The router family** (`RouterEffect`, shared by `webMvcFn` and `webFluxFn`): kinds `Route`, `Nest`, `Add`, `Filter`, `Resources` and `Build`, with `predicate` (as the code chains it), `patterns`, `httpMethods` and `handler`.
- **`httpClient`**: `url`, `httpMethod`, `exchange` and `body`.

**Helpers and hand-off.** A method of the scanned code that a traced builder is passed to is followed, its steps one level deeper in the caller's chain, so "the rules of the chain the `api` bean builds" is one join on the bean method.
Past 6 nested helpers and customizers the trace stops (`TRACE_CUT`).
A traced value given to code the tracer doesn't follow (a library method, an interface method such as `customizer.customize(http)`, a lambda or object that captured it, a field or object the method didn't allocate, a `throw`) is a `HANDED` step, and its chain is partial in every kind (`TRACE_HANDED`).
A customizer the grammar follows, given as a field's value, a parameter or another object rather than a lambda or method reference written in the call (`authorizeHttpRequests(RULES)` with `RULES` a static field), is such code: its `TRACE_HANDED` names the customizer, not the call.
A chain read back from such a holder later starts a root of its own.

**Chains the application's code doesn't build.** On Security 5, a `WebSecurityConfigurerAdapter` whose classes don't override `configure(HttpSecurity)` gets the adapter's own, which builds an any-request chain: every request authenticated, form login and HTTP basic.
Its steps are `trace` rows of that method as the adapter's class inherits it (`c.method` is `<adapter>#configure(HttpSecurity)`), so the chain statements see it as they see an overriding `configure`.
A `SecurityFilterChain` `@Bean` method that returns `new DefaultSecurityFilterChain(matcher, filters…)` is a chain of the `httpSecurity` grammar whose one step is a `SecurityMatcher`, its matcher read as `securityMatcher(..)`'s `RequestMatcher` argument is: with no filters no rule decides its requests, and with filters, what they do isn't read and the chain is partial (`CHAIN_FILTERS_UNREAD`).
Any other chain bean whose method gets no `HttpSecurity` is a root of its own, partial (`CHAIN_UNREAD`), so which requests later chains get is UNKNOWN rather than theirs.
On Security 7, each `Customizer<HttpSecurity>` (or `Customizer<ServerHttpSecurity>`) bean's steps are also the first steps of every chain whose builder is a `@Bean` method's parameter, as Spring applies the beans, in bean order, to that prototype before the method's code: their `index` counts down from the chain's root, so their rules come before the chain's own.
Where such a bean can't be read, its conditions aren't decided, or the beans' order isn't known, those chains are partial instead (`CUSTOMIZER_UNREAD`); Security 7's top-level DSL customizer beans (`Customizer<X>` for a DSL method's parameter type) aren't read.

**Unfixed and escaping values.** An argument the code fixes (a literal, a constant, an array of constants that every use only reads, a helper parameter whose caller passes such a value) is read as its value.
One it doesn't fix (a parameter of the method the trace starts at, a computed value, a non-final static field, an array or object some code may write into: captured by a writing lambda, passed to `Arrays.asList`, `list.toArray(arr)`, a library call that may store into it, or thrown) has no value.
Where such a value feeds an attribute the grammar exposes, the step says why (`(p0(path) not fixed: it is a parameter of Probe#secured, which its caller passes)`) and its chain is partial (`TRACE_UNFIXED`); where it feeds nothing a query reads (a URI variable), nothing is reported.

**Completeness per chain.** `trace` keeps completeness per `root`: a chain is partial on its own where a value was dropped (`TRACE_DROPPED`), nested too deeply (`TRACE_CUT`), handed (`TRACE_HANDED`), not fixed (`TRACE_UNFIXED`), read past an unrecognised call (`TRACE_READ_PAST`, info), or where a kept call may set a security chain's request matcher (`TRACE_UNREAD_MATCHER`; the `matcherWriter` relation lists those calls by version).
A statement shows a chain's problems only where it reads that chain's grammar.
The bodies cover Security 5.7 and Framework 5.3 on; older, `NO_BODY`.

### Roles and security version facts

`role(name)` and `authority(name)` (`spring.security`, Security 5.7 on) give a `Role`.
`authority(name)` takes the name as written.
`role(name)` adds the role prefix as `hasRole` does: a `GrantedAuthorityDefaults` bean's prefix (`rolePrefix` with basis `DECLARED`), else `ROLE_` (`DEFAULT`); a name that already starts with the prefix is kept, as SpEL's `hasRole` keeps it.
The DSL's `hasRole` and `hasAnyRole` refuse such a name at startup instead (`STARTUP_REFUSED`).
It is undetermined where that bean's prefix isn't a constant, or two such beans set different prefixes.
Beans whose conditions are off (`enabled(b)` FALSE as the config files decide them) count for none of these defaults, and one whose conditions the files don't decide leaves the prefix undetermined.
`<`, `>` and `orderedBy` order `Role`s by the application's role hierarchies: with several, an order holds only where all of them agree.
It is UNKNOWN where no hierarchy is declared, one can't be read (`HIERARCHY_UNREAD`), no path joins the two roles, or they form a cycle (which Spring refuses).

The security version facts, each with the Spring class that decides it as evidence:

| Relation | Attributes | A row is |
|---|---|---|
| `chainValidation` | `check`, `stack`, `compares`, `exception`, `failure`, `source` | A check Security runs on the servlet chains at startup. `ANY_REQUEST_LAST` (6.4 on): no chain after one that matches any request (`compares` `LATER`: any later chain); `DUPLICATE_MATCHERS` (6.5 on): no chain whose matcher equals the one right before it (`NEXT`). Before 6.4 there are no rows. |
| `adapterChainConflict` | `configurer`, `chain`, `failure`, `source` | Security 5.x's refusal of a `WebSecurityConfigurerAdapter` beside a `SecurityFilterChain` bean; no rows from 6.0. |
| `requestMatcherDefault` | `kind`, `basis`, `reason`, `servletPathKey`, `servletPath` | What `requestMatchers(String)` builds. 5.8.0 to 5.8.4, 6.0.0 to 6.0.4, 6.1.0 and 6.1.1: `MVC` where Spring MVC is present, else `ANT`. 5.8.5 to 5.8.8, 6.0.5 to 6.0.8, 6.1.2 to 6.1.5: `ANT`, `STARTUP_ERROR` (other servlets registered) or `MVC`. 5.8.9 to 5.8.16, 6.1.6 to 6.4.x: `ANT` without Spring MVC, `MVC_OR_ANT` beside other servlets, `UNDETERMINED` where `spring.mvc.servlet.path` puts the `DispatcherServlet` elsewhere than `/`, else `MVC` (`ASSUMED`); 6.5 adds `PATH_PATTERN` where a `PathPatternRequestMatcher.Builder` bean Spring builds is declared (each reading UNKNOWN where its conditions aren't decided). From 7.0 always `PATH_PATTERN`. No rows in 5.7. |
| `bootDefaultChain` | `configuration`, `index`, `kind`, `effect`, `applies` | One of the five steps of Boot's default chain (authorize, any request, authenticated, form login, HTTP basic); `applies` is TRUE where the application declares no `SecurityFilterChain` bean Spring may build (and, on Boot 2.7, no adapter), FALSE where one is surely built, UNKNOWN where only beans whose conditions the config files don't decide are. |
| `unmatchedRequest` | `api`, `granted`, `reason`, `source` | What a servlet chain's authorization does with a request none of its rules matches: `authorizeRequests` (`EXPRESSIONS`, until 7.0) lets it through; `authorizeHttpRequests` (`MANAGER`) lets it through in 5.7 and 5.8 and denies it from 6.0. A chain with no authorization lets every request through, and WebFlux's `authorizeExchange` denies one, in every version (no rows). |
| `jwtAuthorityDefault` | `type`, `setter`, `value`, `settable` | A default of `JwtGrantedAuthoritiesConverter` or `JwtAuthenticationConverter` (claim names `scope, scp`, prefix `SCOPE_`, delimiter, principal claim `sub`); `settable` is FALSE where this version has no setter for it. |
| `resourceServerProperty` | `key`, `target`, `setter`, `type`, `triggers`, `applies`, `source` | A `spring.security.oauth2.resourceserver.jwt.*` key Boot binds onto the `JwtDecoder` or `JwtAuthenticationConverter` it makes; `triggers` where setting it makes Boot create the converter; `applies` is FALSE where the application declares that bean itself. |

`basis` (on `requestMatcherDefault`, `rolePrefix`, `methodSecurityTemplates` and `reactiveMethodSecurityDefault`) says what a row rests on: `DEFAULT` (the version's default, nothing declared could change it), `ASSUMED` (the default, assumed because what decides it, the servlet registrations at startup, isn't modelled), `DECLARED` (the application's code or config), `CLASSPATH` (what is on the classpath) or `VERSION` (the only behaviour this version has).

### Request patterns

A `RequestPattern` (`spring.web`) is the set of requests a handler mapping or a matcher reaches: a union of alternatives, each HTTP methods, a path in a `PathDialect` (`ANT`, `PATH_PATTERN`, `REGEX`, or `UNKNOWN`; with `trailingSlash`, `suffixPatterns`, `caseSensitive`, `legacyDoubleWildcard`) and dispatcher types.
A part of the path nobody knows (an unfixed value, a placeholder) is a hole, printed `<?>`.
It has `paths`, `methods`, `dispatcherTypes`, `dialect`, `exact`, `holes`, `methodsExact` and `mapped`, and prints `GET,HEAD /greetings/{name} (PATH_PATTERN)`.
Methods a route reads only at most print with `?` (`GET,POST? /a`).
An MVC matcher's value carries the reading Spring falls back on for a request no handler maps (`… else unmapped /reports/** (ANT, legacy **)`).

`covers(a, b)` (every request `b` matches, `a` matches), `overlaps(a, b)` (some request both match) and `moreSpecific(a, b)` (Spring prefers `a`'s pattern, by `PathPattern.SPECIFICITY_COMPARATOR` or `AntPatternComparator`) are **sound**: TRUE only for every text the holes may hold and every reading, FALSE only for none, otherwise UNKNOWN with each hole as evidence.
A regex (`RegexRequestMatcher` matches `path?query`) covers a path matcher only when it is a literal start and `.*`, so a literal regex (`/admin`) covers no path matcher: it misses `/admin?x=1`.
`moreSpecific` is FALSE when no request matches both (Spring never compares them) and on a tie, and UNKNOWN where they may overlap, across two dialects, with a hole, a regex or an unknown matcher, or where either pattern's methods are marked `?`.
An argument with no value makes any of the three UNKNOWN, saying which.

A web-security matcher step's `request` is computed when read, from the step and the version facts: `ANT` in `antPathMatching`'s dialect, `MVC` in `mvcPathMatching`'s within the servlet path, `PATH_PATTERN` in the PathPattern dialect (with `basePath(..)`), `REQUEST` by `requestMatcherDefault`'s rows, `DISPATCHER_TYPE` every path on those dispatches, `CUSTOM`/`UNDETERMINED` unknown.
On a `SecurityMatcher` step it is what the whole chain matches; on an `Ignore` step, the union of every `ignoring()` in the grammar, read under the statement's assumptions through each step's customizer bean (`m.customizerBean`).

The version facts behind dialects are `mvcPathMatching`, `antPathMatching`, `webfluxPathMatching`, `mvcMatcherFallback` and `routerFunctionsMatchable` (whether WebMvc.fn's `RouterFunctionMapping` is a `MatchableHandlerMapping`, so Security's MVC matcher reads routes without falling back).
The application's own `configurePathMatch` and `@EnableWebMvc` aren't read.

### Handlers and router functions

`handler` (`spring.web`) has one row per method Spring's annotated handler mappings map, for every bean whose type passes `isHandler` (`handlerDetection`: `@Controller` or `@RequestMapping` on Framework 5.3, `@Controller` only from 6.0), plus a `FUNCTIONAL` row per route of each `RouterFunction` bean.
A row has `kind`, `bean`, `method`, `type`, `stack` (`SERVLET` or `REACTIVE`), `patterns` (class and method patterns combined by this version's rules, after any `addPathPrefix` prefix), `httpMethods`, `request`, `consumes`, `produces`, `params`, `headers`, `version`, `mappingMethod`, `source` and `definedIn`.
A GET mapping also answers HEAD; a functional `GET` doesn't.
A mapped method a controller inherits through a javac bridge is a row of the method the bridge calls, as `MethodIntrospector` maps the bridge and invokes its bridged method: a public method of a package-private superclass (a visibility bridge), or a superclass method implementing a generic interface's mapping (`class Ctl extends Base implements Api<String>`), whose parameters then take the interface method's binding annotations.
Where the stack, dialect, servlet path or a conditional prefix isn't known, there is a row per reading, each UNKNOWN.

Routes are read from the router grammars' traces of the value the `@Bean` method returns.
A nest's predicate prefixes its routes; `accept(..)` is `produces`, `contentType(..)` `consumes`, `or` a row's alternatives.
A call chained onto a built router (`route()…build().andRoute(..)`, `.and(..)`, `.andNest(..)`, `.andOther(..)`) adds its routes once, as the router it returns, not as the builder's.
What a predicate can't say exactly (a negated path, `pathExtension(..)`, an unread predicate) is read as what it may match at most, so `covers` answers UNKNOWN rather than a wrong FALSE.
A router value the trace can't read makes the relation partial (`ROUTER_UNREAD`); so does a configurer that hands its `PathMatchConfigurer` on (`PATH_PREFIX_UNREAD`).

A functional route's `request` is always in the PathPattern dialect, whatever MVC's path matching is; `addPathPrefix` doesn't apply to it (no `RouterFunctionMapping` reads path prefixes), and a placeholder in its path is text, as `RequestPredicates.path` parses it.
An annotated handler takes the first `pathPrefix` row, in the order added, whose predicate accepts its class; where several configurers add prefixes, the choice is UNKNOWN, since their bean order isn't read.
A request path excludes the context path and the query string, and `spring.webflux.base-path` counts as a context path for both kinds of handler.

- `resolvePlaceholders(r)` fills each placeholder hole the configuration decides under the statement's assumptions.
- `binding(p)` says what Spring binds a handler parameter from (`PATH_VARIABLE`, `REQUEST_PARAM`, `REQUEST_BODY`, `MODEL_ATTRIBUTE`, …), in the argument resolvers' order for this version, using the version facts `simpleValueType`, `parameterNameDiscovery` and `parameterAnnotationInheritance`.
  The request's own resolvers take `Locale`, `TimeZone` and `ZoneId` only as they are, as Spring compares them by identity: a `ZoneOffset` or `SimpleTimeZone` parameter falls to the catch-alls (a model attribute on Framework 5.3, a request parameter from 6.1, where they are simple value types).
  A functional handler's parameter is UNKNOWN.
- `writesBody(h)` and `responseType(h)` say whether the return value is the response body and its type, unwrapped (`responseWrapper` lists `HttpEntity`, async and reactive wrappers by version).
  On the servlet stack a `@ResponseStatus` with a `reason` (on the method, else on the class) writes none: MVC sends the status and reason as an error before any return value handler; WebFlux reads the status alone.
  A handler declared to return a type some wrapper extends (`Object`, or on MVC also a type such as `Serializable`) is UNKNOWN for both: Spring picks the return value handler from the returned value's class, so an `Object` that is a `ModelAndView` is a view and one that is a `ResponseEntity` a body, whatever the annotations.
  UNKNOWN for functional rows.

### Beans, injection and bean order

`bean`, `injection`, `condition`, `componentScan` and `libraryImport` are the application's bean model; `enabled(b)` decides a bean's conditions (profiles, properties, classes, web application type) under the statement's assumptions, and `holds(c)` one condition.
On a scan whose libraries are incomplete (a class directory, a plain jar), an annotation whose class isn't in the scan can't be read through, so what it is meta-annotated with is unknown: `@SpringBootApplication` may declare a component scan, `@Service` may make a component, and either may be a condition.
A class carrying one is a bean `[UNKNOWN]`; a component outside every package a readable component scan covers is `[UNKNOWN]` while such an annotation may declare another scan; `enabled(b)` is UNKNOWN where one may be a condition; and the five relations are partial, with an `UNREADABLE_ANNOTATIONS` warning naming the annotations.
Where the libraries are complete, an annotation class the scan lacks is one the running application can't load either, and Spring ignores it.

A `@Bean` method's bean names two methods: `b.beanMethod`, whose annotations define the bean, and `b.factoryCode`, whose code Spring runs to make its object.
They differ where the configuration class overrides the inherited `@Bean` method without repeating `@Bean`: Spring still defines the bean from the inherited method, its conditions and order included, and calls the override.
So the bean's code, and its trace, are the override's: join a trace to its bean with `b.factoryCode` (`from bean b, b.factoryCode m, trace s where s.method == m`), as `security-rules.query`'s `chainOf` does.
The spring domain's own answers (`rolePrefix`, the chains, `Customizer<HttpSecurity>` beans, `STARTUP_REFUSED`) read the override too.

**Injection.** `candidates(i)` is Spring's choice at an injection point, as `DefaultListableBeanFactory`, `QualifierAnnotationAutowireCandidateResolver` and `CommonAnnotationBeanPostProcessor` make it at the scan's Framework version: the beans of the point's type (generic type arguments in Spring's strict pass first, then its fallback pass), less `autowireCandidate = false` ones and those its qualifiers don't match; then, among several, the version's steps (`autowireRule`: `@Primary`, `@Fallback`, the parameter or field name, the qualifier value as a name, `@Priority`, including the version's `@Priority` tie rule).
`@Resource` looks the name up first.
Arrays, collections and maps are unwrapped as the version's `resolveMultipleBeans` does; `Optional` and providers by their type argument.
Each combination of conditional candidates is a configuration: one bean is TRUE; several is TRUE with an `AMBIGUOUS` note ("may"); UNKNOWN where Spring couldn't choose or what decides isn't read.
Past 10 conditional candidates the choice is UNKNOWN.
Only the application's beans are candidates: a library's bean is invisible.

Edge rules of `candidates(i)`:

- A point a superclass or interface declares is typed as the bean's class sees it: `@Autowired T dep` in `Base<T>` is a `Foo` point in `Child extends Base<Foo>`.
- A `@Bean` method declared as a type the point's isn't, whose object is of the point's type (`@Bean Step declared() { return new Impl(); }` for an `Impl` point), may be a candidate: Spring matches it by its object's class only once it has created it, so the choice is UNKNOWN, as it depends on the order Spring creates the beans in.
- A `FactoryBean` bean is a candidate as its product too, under its own name: a point of the type its `FactoryBean<T>` (the class's, or a `@Bean` method's declared one) makes takes it, as `getBeanNamesForType` does; where the product's type isn't in the generics (Spring reads `getObjectType()` at runtime), whether it is a candidate is UNKNOWN.
- `@Resource` is looked up by its name first; only a default name no bean has falls back to the type.
  Which spelling counts depends on the Framework version: `javax.annotation.Resource` before 6.0 and again from 6.0.11 until 7.0, `jakarta.annotation.Resource` from 6.0; `@Inject` is javax before 7.0, jakarta from 6.0.
  An annotation of a family the version doesn't process makes no injection point.
- A required collection, map or array with nothing to collect is `[]`, UNKNOWN (Spring fails to start unless a library's bean fits), except a parameter of the only constructor or of a `@Bean` method, where Spring injects an empty one.
- A `SortedSet` or `NavigableSet` of beans that aren't `Comparable` fails to start (Spring makes a `TreeSet`); a `Deque`, `Queue` or another interface Spring's `CollectionFactory` doesn't make is UNKNOWN.
- A `@Lazy` point no application bean fits is `[]`, UNKNOWN, saying Spring starts with a lazy-resolution proxy whose first use fails, not that Spring fails to start.
- A `@Value` point is `[]`, UNKNOWN: Spring injects the expression's value (read it with `resolve(i.value)` or `evaluate(i.value)`).
  A static field is UNKNOWN: Spring doesn't inject it (a static `@Resource` fails to start).
- A `@Bean` method's bean has the injection points of the object it returns, its fields and methods (not its constructor, which the method calls), where the code says its class: the class of the new object every `return` of its code returns, as written there, else its declared type when that is a concrete application class.
- Of several `@Autowired(required = false)` constructors, each one's parameters are points, not required, and only those of the constructor Spring uses get beans: the first it can satisfy, public ones first, then those with more parameters (`ConstructorResolver.autowireConstructor`); UNKNOWN where whether it can satisfy one isn't known, or two it may satisfy take as many parameters.
- An `@Autowired` default method of an interface the bean's class implements is an injection point, as Spring offers interface default methods with the class's own (`ReflectionUtils.doWithLocalMethods`).
- An `@Autowired` or `@Resource` method a subclass overrides is no injection point, with the annotation on the override or without: Spring injects a method only where it is the one the bean's class runs (`ClassUtils.getMostSpecificMethod`), and an override without the annotation isn't injected at all.
- An `@Autowired(required = false)` method is called only when every parameter gets a value, so where one gets no bean the others get nothing either (from Framework 6.1 a `@Nullable` parameter's `null` doesn't stop the call).

**Bean order.** `priorityOrdered(b)` is the order of a bean whose object is `PriorityOrdered`, `order(b)` that of any other, each with no value where the other applies; Spring's order for an injected collection is `orderedBy priorityOrdered(b) then order(b)`.
They read the `@Bean` method's `@Order`/`@Priority`, then the object's `getOrder()` (through dataflow; `getOrder(t)`), then its class's annotations, then `defaultOrder`.
The object's class is `objectClass(b)` (from the `@Bean` method's code, or `builtObject` for a library builder).
The code is the method Spring invokes on the configuration class's instance: where that class overrides an inherited `@Bean` method without repeating `@Bean`, the override's, which `order(b)`, a bean's fields and proxies read too.
`registered(b)` breaks ties in Spring's registration order; across classes that order isn't known, so such a tie is `[UNKNOWN]`.
`defaultOrder` (`Ordered.LOWEST_PRECEDENCE`) applies only where nothing declares an order; an order that can't be read (a `getOrder()` that isn't a constant, a class or annotation that can't be read, a `getOrder()` that disagrees with the class's annotation) is undetermined, never defaulted.

**Web application type.** `webApplicationType` (`spring.platform`) has `type` (`NONE`, `SERVLET` or `REACTIVE`), `reason`, `overrideKey` and `source`: Boot's deduction from the classpath, one UNKNOWN row per possible type where the classpath doesn't decide.
`@ConditionalOnWebApplication` reads `spring.main.web-application-type` where the config files set it, else the deduction; `type = ANY` matches `SERVLET` or `REACTIVE`.
`@ConditionalOnNotWebApplication` reads the same type and holds for `NONE`.
`@ConditionalOnProperty` written several times (Boot 3.5 made it repeatable) is a condition each time, and `@ConditionalOnBooleanProperty` (Boot 3.5) compares the property with its boolean `havingValue` (`true` unless written), ignoring case.

### Calls through Spring and `flow`

Under `with domain spring`, three functions of a call site say what a call runs:

- `targets(c)`: the methods the call may run.
  A call on a bean's injected field runs the method of each bean `candidates(i)` allows; several make it TRUE with an `AMBIGUOUS` note.
  The method a bean's class runs is the one the JVM selects (JVMS 5.4.6): a private method the call names runs itself, and a subclass's method that doesn't override it (beside a private method, or a package-private one of another package) never does, even where that subclass is the only bean.
  How the field is set is read from the constructor Spring calls and injection after it: `new X(..)` there is exactly `X`; a field written elsewhere gives the class hierarchy's list, UNKNOWN.
  Objects the application makes itself with `new O(..)` add paths (only those in live code under `ignoreDeadCode`); reflective creation (`createBean`, `Constructor.newInstance`, …) makes the field UNKNOWN.
  Where the class hierarchy has more than 4 application implementations, the answer is UNKNOWN.
  Where Spring injects nothing into the field (no bean qualifies, or an optional point has none), `targets(c)` is `[]`, UNKNOWN with the reason, since a bean the scan doesn't read (a library's) could still fit; `flow` then matches none of the application's methods at that call, and the method the call names is a row only as UNKNOWN.
- `proxied(c)`: whether a proxy stands between caller and target (FALSE for self-calls, statics, objects made with `new`, methods the proxy can't advise such as final methods under CGLIB).
- `advice(c)`: what the proxy runs around the call, outermost first (`@Transactional`, caching, `@Async`, method security), from the version facts `proxyingDefault`, `adviceDefault` and `methodSecurityAdvice`.
  `@Async` runs first; the rest by their advisors' order, and two families at the same order make the list UNKNOWN (Spring keeps their registration order, which isn't read).
  An annotation on the method comes first; else transactions, caching and method security read the class that declares the method Spring calls, so a method inherited from an unannotated superclass is unchecked whatever the subclass carries, and `@Async` reads the object's class (`adviceDefault`'s and `methodSecurityAdvice`'s `classLevel`; Security 6.3.0 and 6.3.1 read the object's class for `@EnableMethodSecurity`).
  Whether Spring proxies the bean reads the object's class where the advisor's pointcut matches a class annotation alone (`classPointcut`: `@Async` and `@EnableMethodSecurity`'s interceptors), so such a bean is proxied even where no method gets a check.
  `@EnableGlobalMethodSecurity`'s one interceptor asks its sources in turn, pre/post, then `@Secured`, then JSR-250 (`methodSecurityAdvice`'s `rank`), and applies only the first that finds an annotation, on the method or else its class: a class's `@PreAuthorize` hides the method's `@Secured`.
  `@EnableMethodSecurity`'s interceptors each require one annotation of their family where they look (`methodSecurityAdvice`'s `duplicates`): Security 5.6 to 6.2 count every one in the method's type hierarchy, 6.3 only those that differ, and 6.4 on the closest ones, the method's own, else those of the methods it overrides in each supertype.
  Where a call finds more, Security throws `AnnotationConfigurationException` on every call, and `advice(c)` lists each one found, UNKNOWN, with the element's `fails` TRUE; `@EnableGlobalMethodSecurity` takes the first.
- With several candidate beans, `proxied(c)` and `advice(c)` have an answer only where every candidate agrees, else UNKNOWN with the `AMBIGUOUS` note.
  The proxy is CGLIB where the object has no proxiable interface, else where class proxying is on: Boot turns it on unless `spring.aop.auto` or `spring.aop.proxy-target-class` is `false`, and an enabled `@EnableTransactionManagement`, `@EnableCaching`, `@EnableMethodSecurity`, `@EnableGlobalMethodSecurity` or `@EnableAspectJAutoProxy` with `proxyTargetClass = true` does too; `@Async`'s own proxy follows `@EnableAsync(proxyTargetClass)` (and from Framework 7.0.2 the global setting).
  Under CGLIB a final method isn't advised; under a JDK proxy, a method no proxied interface declares isn't.

Under the domain, `m.callers` follows `targets(c)` too, so one text means different things inside and outside the domain; `m.calls` is the same in both.
`m.callers` is the engine's call graph reversed, the graph `reaches` walks: the domain shapes it only through its dispatch (below), so the two agree by construction.
Where `targets(c)` gave up (more implementations than its bound), the class hierarchy lists every implementation, so each is a callee of the call, UNKNOWN, and the result stays complete.

The code built-in's `reaches(a, b)` follows `targets(c)` under the domain as well: the spring domain contributes its dispatch through the engine's `DispatchContributor` SPI (`SpringDispatch`, registered for `spring.dataflow`), and the walk is the engine's.
Outside the domain a call on an injected interface runs every implementation the class hierarchy lists, each UNKNOWN; under it, the beans Spring may inject (each TRUE with the `AMBIGUOUS` note where several may), a JDK proxy's `InvocationHandler`, the class hierarchy's list UNKNOWN where how the field is set isn't known, and nothing, UNKNOWN, where Spring injects nothing.
Where `targets(c)`'s class hierarchy gives up (more than 4 application implementations), or where `targets(c)` names an application method with no code (an interface's, for an object whose class isn't known), the spring domain answers nothing for that call and the engine's class hierarchy, which lists every implementation, answers: a domain only narrows what a call runs, so `reaches` is never less sure under it than outside it.
`flow` resolves calls from the same answers, narrowed per calling context, so every call it follows is a step of this graph.
A start's reach is kept per scan and per what `targets(c)` is kept under (the assumptions, the live code under `ignoreDeadCode`), and a result read through it names no setting beyond what those say.
On the Boot 4.2 fixture's reach application (its `reach` source set: make its `.classpath` file with the recipe in [writing-queries.md](writing-queries.md#running-the-examples) with `s=reach`):

```
with domain spring {
    from handler h
    where h.type == fixture.reach.ReachController and (h.method.name == "notify" or h.method.name == "tools")
    select h.method, reaches(h.method, fixture.reach.MailNotifier#send(..)), reaches(h.method, fixture.reach.LogNotifier#send(..))
}
```

```
-- 2 rows, complete: h.method | reaches(h.method, fixture.reach.MailNotifier#send(..)) | reaches(h.method, fixture.reach.LogNotifier#send(..))
fixture.reach.ReachController#notify(java.lang.String) | TRUE | FALSE  [AMBIGUOUS]
    because reaches fixture.reach.MailNotifier#send(..): fixture.reach.ReachController#notify(java.lang.String) -> fixture.reach.MailNotifier#send(java.lang.String) @ f.r.ReachController#notify:40
    because AMBIGUOUS: 2 beans could be injected into ReachController.notifier (mailNotifier, smsNotifier); which one serves the call depends on their conditions @ f.r.ReachController#notify:40
fixture.reach.ReachController#tools(java.lang.String) | FALSE | FALSE
```

`LogNotifier` implements `Notifier` but no one makes a bean of it: outside the domain `reaches` is UNKNOWN for it, under the domain FALSE.
`tools` calls `Tool#use`, which has 5 application implementations, more than `targets(c)` lists: the class hierarchy's list is walked, none of the five reaches either method, and both are FALSE.
`flow` follows a field, a class's fields or a value between sources and sinks, taking `targets(c)` as its dispatch: each target the sink (or source) holds is a row of its own, labelled `[AMBIGUOUS]` where it is one of several candidates; a sink naming an interface method gives that method's row and a row per implementation it reaches.
Not read: `@Aspect` pointcuts, `@Validated` and `@Repository` proxies, AspectJ mode.

### `m.customizerBean`

`m.customizerBean b` (`spring.security`) is the `WebSecurityCustomizer` or `WebSecurityConfigurer` bean Spring runs method `m` (or a lambda in it) through.
It is partial (`CUSTOMIZER_UNREAD`, info) where `m` matched no bean and some customizer bean's object can't be read, so an `exists` over it is UNKNOWN, never FALSE.
An `Ignore` step's `request` reads it under the statement's assumptions: a customizer that surely runs is in both readings, one that may run in the upper reading only.

### Active profiles

`@Profile` (`enabled(b)`, `holds(c)`) and the profile-specific documents that `propertyValue`, `resolve` and `effective` read follow the active profiles: those `profiles(..)` names, else those the config files activate, else, under `config closed`, the default profiles.
The files activate profiles as Boot binds them, from the documents that apply whatever the profiles (`spring.profiles.active`, `spring.profiles.include`).
A placeholder there is resolved against those documents: `spring.profiles.active=${app.profile:dev}` activates `dev`, and the evidence says the default was used.
Each name is trimmed and blank ones are dropped, so `spring.profiles.active=` activates none and the default profiles apply.
Boot puts the included profiles before the active ones, so with `spring.profiles.active=act` and `spring.profiles.include=inc` the profiles are `[inc, act]`, and `act`'s documents win over `inc`'s.
A profile group (`spring.profiles.group.prod=db`) adds its members right after the profile, depth first, as Boot expands it: `[prod, db]`, so `@Profile("db")` matches and `@Profile("!db")` doesn't.
While none is active, the default profiles apply, as Spring falls back to them: those `spring.profiles.default` names, else `default`.
One that only the runtime could fill (`${app.profile}` with no default and no file setting it) leaves the profiles UNKNOWN, even under `config closed`.
Spring doesn't resolve placeholders in `@Profile` itself, so `@Profile("${app.profile:dev}")` names that text as a profile.
A profile expression (`@Profile`, `spring.config.activate.on-profile`) is read as the scanned Framework's `ProfilesParser` reads it, from the `profileExpressionSyntax` fact.
Before 7.1 (`LENIENT`) Spring guesses at what 7.1 (`STRICT`) refuses: adjacent operands are or-ed (`(a)(b)` is `a | b`), a name may hold a space, a dangling operator is dropped, and `!!a & b` means `!b`, where 7.1 reads `a & b`.
An expression the scanned Framework refuses is UNKNOWN with `MALFORMED_PROFILE_EXPRESSION`; where the version is open and the readings differ, UNKNOWN with each reading.

### Config files

The spring domain reads the application's config files as Boot does: `application` and `application-<profile>` files in `classpath:/` and `classpath:/config/`.
A `.properties` file is read as ISO-8859-1, as Boot reads it, so UTF-8 bytes in one become other characters (`café` written in UTF-8 is `cafÃ©`); a `\u00e9` escape is the same character either way.
YAML files are read as UTF-8.
In each location the formats go, lowest precedence first, `.yaml`, `.yml`, XML properties (`.xml`, read as `Properties.loadFromXML` reads it), then `.properties`, as Boot's loaders order them: `application.yml` wins over `application.yaml`.
YAML scalars are what Boot loads, YAML 1.1 numbers included: `0x1F` is `31`, `0123` is `83`, `0b101` is `5`, `1:30` is `90`, `1_000` is `1000`, `3.10` is `3.1`, `1.5e+3` is `1500.0` and `.inf` is `Infinity`, so `@ConditionalOnProperty(havingValue = "3.10")` doesn't match `3.10` written in YAML; a date stays as written.
An empty YAML sequence (`key: []`) sets the key to an empty value, as Framework's `YamlProcessor` does on every supported version.
A `.properties` file splits into documents at a line `#---` or `!---` (nothing before it, only whitespace after), unless the line before is a comment with the same prefix; a comment right after the separator joins the two documents again, as Boot's loader does.
A document activated on a cloud platform (`spring.config.activate.on-cloud-platform`) applies only where the application runs there: what it sets is UNKNOWN, with the platform as the reason, unless the files name the platform (`spring.main.cloud-platform`) or, under `config closed`, none is active (Boot detects one from environment variables, which `config closed` rules out).
A file an application class names with `@PropertySource` (a `classpath:` location, read as Spring's default factory reads it: one document, ISO-8859-1 unless `encoding` says otherwise) comes below every config file.
What only such a file sets is UNKNOWN, with its value and the class as the reason: Spring adds the file once it processes that class, which the config files don't decide.
A location this doesn't read (a placeholder, `file:`, a factory of its own) is the warning `PROPERTY_SOURCE_UNREAD`.

### Property names

A `property`'s `name` (and a placeholder's, `k.name` from `i.placeholders`) is a `PropertyName`: the key as Boot's relaxed binding compares it, each element in lower case without dashes or underscores, indices as written.
So `maxAttempts`, `max-attempts` and `max_attempts` are one name, and `==` joins them; `p.key` keeps the text as written:

```
with domain spring {
    from injection i, i.placeholders k, property p
    where k.name == p.name
    select k.text, p.key, p.name
}
```

```
-- 5 rows, complete: k.text | p.key | p.name
"fixture.retry.max-attempts" | "fixture.retry.maxAttempts" | fixture.retry.maxattempts
"fixture.retry.max-attempts" | "fixture.retry.max-attempts" | fixture.retry.maxattempts
"fixture.users-endpoint" | "fixture.users-endpoint" | fixture.usersendpoint
…
```

The environment-variable form (`FIXTURE_RETRY_MAXATTEMPTS`) isn't a name here, since no file writes it.
A name the code looks up (`@Value`, `@ConditionalOnProperty`, `propertyValue`, `resolve`) is relaxed only in Boot's canonical form, lower case with dashes (`fixture.retry.max-attempts`); any other (`maxAttempts`, `max_attempts`, upper case) matches only a key written exactly so, as Spring looks it up.
A key that a library's configuration metadata marks deprecated is the info `PROPERTY_DEPRECATED`, or the warning `PROPERTY_REMOVED` where Boot no longer reads it, each naming the replacement.

### `autoconfigured` and the other assumptions

`profiles(..)`, `config closed`, `autoconfigured("X", ..)` and `notAutoconfigured("X", ..)` are `spring.environment`'s assumptions.
`autoconfigured` says Boot applies those auto-configurations when the application runs (in its deployment, conditions holding), whatever the scanned classpath has; `notAutoconfigured` says it doesn't.
They decide, for example, transactions with no `@EnableTransactionManagement` (`advice(c)`, `proxied(c)`), `enabled(b)` of the application's own auto-configuration beans, and `@ConditionalOnClass` naming them.
A name that no registration file on the classpath lists is the warning `UNKNOWN_AUTOCONFIGURATION`.
See [writing-queries.md](writing-queries.md) for writing assumptions.

### The `annotation` relation and typed attributes

`annotation` (`spring.annotations`) has one row per annotation type present on a class, method, field or parameter in the `scope`, written there or through meta-annotations, attributes merged after `@AliasFor`; where it is there both ways, the row is the one Spring's lookup picks.
It has `annotation`, `element`, `kind`, `class`, `direct`, `root`, `source` and `attributes` (every merged attribute as text).
An annotation whose class is missing makes it partial (`UNREADABLE_ANNOTATIONS`).
A repeatable annotation gives one row per use; the container javac writes (`@PropertySources`) keeps a row of its own too.

A row narrowed to one annotation (`where a == @PreAuthorize`) reads that annotation's **typed attributes**: the SpEL `value` of `@PreAuthorize`, `@PostAuthorize`, `@PreFilter`, `@PostFilter`, `@ConditionalOnExpression` and `@Value` (a `Spel`, with `text`, `reading`, `problems` and `malformed`, checked against this Framework's `spelSyntax`); `@Order`'s and `@Priority`'s `value` (`Int`); `@PreFilter`'s `filterTarget`; `@Secured`'s and `@RolesAllowed`'s `value` (`List<String>`); and `@EnableMethodSecurity`/`@EnableGlobalMethodSecurity`'s `prePostEnabled`, `securedEnabled` and `jsr250Enabled` (merged with their defaults).
SpEL Spring rejects is also a `MALFORMED_SPEL` warning.

### Diagnostic codes of the spring domain

Besides the language's own codes ([query-language.md](query-language.md)), statements under the spring domain can show:

| Code | Severity | Meaning |
|---|---|---|
| `TRACE_DROPPED`, `TRACE_CUT`, `TRACE_HANDED`, `TRACE_UNFIXED`, `TRACE_UNREAD_MATCHER` | warning | A trace chain is partial, for the reason above |
| `TRACE_READ_PAST` | info | A step was read past calls the grammar doesn't recognise |
| `HIERARCHY_UNREAD` | warning | A role hierarchy's text isn't a constant |
| `CUSTOMIZER_UNREAD` | info | `m.customizerBean` may be missing a bean whose object can't be read |
| `ROUTER_UNREAD`, `PATH_PREFIX_UNREAD` | warning | A router function or path-prefix configurer can't be read; `handler`/`pathPrefix` are partial |
| `UNREADABLE_ANNOTATIONS` | warning | An annotation's class is missing: the `annotation` relation is partial, and so is the bean model where the libraries are incomplete |
| `MALFORMED_SPEL`, `IGNORED_SPEL` | warning | SpEL Spring rejects, or a part of it Spring ignores |
| `REJECTED_ACTIVATION_KEY` | error, or warning where it depends on what is assumed | A configuration document uses an activation key that stops this Boot from starting |
| `PROPERTY_SOURCE_UNREAD` | warning | A `@PropertySource` location that isn't read (a placeholder, `file:`, an encoding or factory of its own), so what it sets isn't known |
| `STARTUP_REFUSED` | error, or warning where it depends on what the scan can't decide (a condition, a version) | The code or configuration has a shape that stops the application from starting; the answers still read it as written. See below |
| `PROPERTY_DEPRECATED`, `PROPERTY_REMOVED` | info, warning | A config file sets a key that configuration metadata marks deprecated, or one Boot no longer reads |
| `MALFORMED_PROFILE_EXPRESSION` | error, in a row's evidence | A `@Profile` expression Spring can't parse ("Missing )"); the condition is UNKNOWN with this as its reason |
| `UNCLOSED_PLACEHOLDER` | warning, not shown | A `${` with no `}`, kept as written; resolution records it, but no answer cites it ([limitations](limitations.md)) |
| `CIRCULAR_PLACEHOLDER` | error, not shown | A placeholder whose keys lead back to it, which Spring refuses; resolution stops and records it, and the value is UNKNOWN with evidence naming the cycle, but no answer cites the code |
| `PLACEHOLDER_TOO_DEEP` | error, or warning for nesting inside one text, not shown | Keys followed through each other's values more than 32 deep (resolution stops there, and the value depends on the key it stopped at), or placeholders nested more than 64 deep in one text (the deepest is read as a plain key); resolution records it, but no answer cites it ([limitations](limitations.md)) |
| `PLACEHOLDER_TOO_LONG` | error, not shown | A resolved value longer than 65,536 characters; resolution stops, the value depends on the key it stopped at, and resolution records the code, but no answer cites it ([limitations](limitations.md)) |
| `IGNORED_REGISTRATION` | warning | An auto-configuration registered in `spring.factories`, which Boot 3.0 and later don't read |
| `MISSING_AUTO_CONFIGURATION`, `BEAN_NAME_CONFLICT` | warning | A registered auto-configuration isn't on the classpath; two definitions share a bean name |
| `MIXED_VERSIONS`, `DUPLICATE_ARTIFACT`, `CONFLICTING_REFERENCES`, `COMPILED_AGAINST_OTHER_VERSION` | warning | Platform detection found an inconsistent classpath |
| `VERSION_INFERRED` | info | A component's version was inferred from what the code references |
| `NO_BODY`, `LIBRARY_ABSENT` | warning | See [Versions bind late](#versions-bind-late) |
| `FLOW_CUT`, `FLOW_UNMODELLED`, `FLOW_CYCLE` | info | `flow` stopped at `flowDepth` or a value bound, at a call nothing models, or at a value going round a recursive method a fourth time; the result is partial |
| `TIMEOUT` | warning | `flow` reached the statement's `timeout` while following values: the routes found before it, shortest first, are the result, partial; longer ones weren't followed |
| `SUMMARY_CYCLE` | info | A recursion cycle of methods didn't settle in 12 rounds of summaries, so the calls inside it are unanswered; a `flow` that reads what one returned is partial |
| `SUMMARY_DEPTH` | info | A recursion cycle longer than 256 methods: summaries nest 256 deep inside it, so its calls past that are unanswered; a `flow` that reads what one returned is partial |

`STARTUP_REFUSED` names the shape and what Spring throws.
The answers don't change because of it: a bean, handler or rule of an application that doesn't start is still read as the code writes it, complete, and the diagnostic is what says the application never runs.
It is an error where Spring reaches the shape for sure, a warning (saying what it depends on) where that depends on a condition or version the scan can't decide, and absent where Spring never reaches it.
The shapes:

- `@Profile({})` on a bean: Spring requires at least one profile expression; `enabled(b)` is FALSE, saying so.
- Method security (or any advice) on a `final` class Spring proxies with CGLIB: CGLIB can't subclass it ("Cannot subclass final class").
  `proxied(c)` and `advice(c)` are functions, which carry no diagnostics, so they say it as `STARTUP_REFUSED:` evidence and are partial; where whether Spring proxies classes isn't known, the evidence says so.
- Overloaded `@Bean` methods of one name declared by one `@Configuration` class whose `enforceUniqueMethods` is true (Framework 6.0 on, its default): Spring refuses them ("contains overloaded @Bean methods with name"), and they get no `BEAN_NAME_CONFLICT`.
  Framework 5.3's `@Configuration` has no such attribute, and its answer is unchanged.
- A security chain the `HttpSecurity` configurers refuse while its bean method builds it, on the chain's `trace` partition: a rule after `anyRequest()` ("Can't configure requestMatchers after anyRequest"), `authorizeRequests` and `authorizeHttpRequests` in one chain, and a role given to the DSL's `hasRole` or `hasAnyRole` that starts with `ROLE_` ("should not start with ROLE_").
  It is a warning where Spring may not build the chain, or (for the role) a `GrantedAuthorityDefaults` bean may set another prefix.
- A mapping PathPatternParser rejects: `**` or `{*rest}` before the end of a pattern, as Spring combines it (Framework 5.3 makes `/cls/**/m` of a class's `/cls/**` and a method's `/m`).
- A `spring.mvc.servlet.path` with a wildcard (`/sv/*`) or without a leading `/` (`sv`, whose error page location is then relative), on `handler`; and, on Boot 4 with Security 7, one ending in `/` (`/sv/`, refused as the base path of the `PathPatternRequestMatcher.Builder` Boot makes), on `requestMatcherDefault`.
  Each is a warning where it is set in a profile-specific document.
- On Boot 4.2, `spring.mvc.pathmatch.matching-strategy` set to anything but `path-pattern-parser`, which fails to bind (on `mvcPathMatching`).
- `@Bean("")` where the scan's Framework refuses an empty bean name ("Bean name must not be empty"): the `beanNameCheck` version fact, `EMPTY_NAME` on Framework 5.3 and 6.2; 7.0 on names the bean after its method.
- A component whose class name has `$$` (a member class `$Inner` of `Outer`) where Framework 5.3 cuts its default name there, to another bean's name (`beanNameCheck` `CGLIB_SEPARATOR_NAME`): the scanner refuses the two.
  `beanNameCheck` has no body for Framework 6.0 and 6.1, which weren't checked.

## The library domains

`jackson`, `servlet`, `validation`, `jpa` and `springData` are domains of their own, each in a Gradle module of its own that depends on `code-query` only, never on `spring`.
Each registers its domain (`schema.domain("jackson")`) and a `LiveCodeContributor`, and **registers no relation or function**: their only rules are what the library calls by reflection, for `ignoreDeadCode`.
The spring domain includes all five (`schema.domain("spring").includes("jackson", "servlet", "validation", "jpa", "springData")`), so `with domain spring, ignoreDeadCode` runs their rules too.

| Module | Domain | Contributor | What it makes live under `ignoreDeadCode` |
|---|---|---|---|
| `jackson/` | `jackson` | `JacksonLiveCode` | A type Jackson reads or writes, made whole with its application subtypes (constructors, setters, getters, record accessors, `@JsonCreator` and static `valueOf`/`fromString` factories, methods a Jackson annotation marks), and the same for its properties' types and type arguments. The types come from the library that hands them over (spring's message converters: a handler's `@RequestBody` and response types), a class literal given to a mapper (`mapper.readValue(json, Dto.class)`), or a `TypeReference`'s type argument. Also each class value of `@JsonSerialize`, `@JsonDeserialize`, `@JsonSubTypes`, `@JsonNaming`, … on a reached class, and the nested classes of a Boot `@JsonComponent` (`@JacksonComponent` on Boot 4) |
| `servlet/` | `servlet` | `ServletLiveCode` | Once a reached class has `@ServletComponentScan`, every `@WebServlet`, `@WebFilter` and `@WebListener` class, in any package (the scan's packages aren't read) |
| `validation/` | `validation` | `ValidationLiveCode` | Every validator an application constraint's `@Constraint(validatedBy = ..)` names, used or not; a reached class's constrained getters (`@AssertTrue boolean isConsistent()`) |
| `jpa/` | `jpa` | `JpaLiveCode` | Every `@Entity`, `@MappedSuperclass`, `@Embeddable` and `@Converter` class, whole (lifecycle callbacks included); each class value of a persistence annotation on a reached class (`@EntityListeners`, `@Convert(converter = ..)`, `@IdClass`) |
| `spring-data/` | `springData` | `SpringDataLiveCode` | Every repository interface (its default methods); each class named as a fragment's implementation (the fragment interface's simple name plus `Impl`, or a `repositoryImplementationPostfix` an application annotation sets), in any package |

A domain's path is names joined by dots, so Spring Data's domain is `springData`, not `spring-data`.

Every query feature that reads live code is the spring domain's, so in a text query a library domain takes effect through `with domain spring`.
On its own, `with domain jackson` checks and runs, but adds no name.
The examples here and in [An example](#an-example) run on the fixture's `ignores` source set: make its `.classpath` file with the recipe in [writing-queries.md](writing-queries.md) with `s=ignores`, writing `boot-4.2-ignores.classpath`.

```
with domain jackson { from type t where t.simpleName == "Codec" select t }
```
```
-- 1 row, complete, under scope App: t
fixture.ignores.domains.Codec
```

and a spring name inside it is out of scope:

```
$ echo 'with domain jackson { from method m, m.calls c where m == fixture.ignores.domains.Target#run() select targets(c) }' \
    | bprobe --sources boot-4.2-ignores.classpath
<stdin>:1:103: error UNKNOWN_FUNCTION: There is no function or definition named targets here: targets is in domain spring (spring.dataflow): add 'with domain spring'
  with domain jackson { from method m, m.calls c where m == fixture.ignores.domains.Target#run() select targets(c) }
                                                                                                        ^^^^^^^^^^
```

## Live code and `ignoreDeadCode`

`ignoreDeadCode` is a built-in `Bool` setting, off by default.
Off, code the analysis can't show runs still counts as code that may run: the safe reading.
On, code no entry point reaches contributes nothing.
Text switches it on bare, `with ignoreDeadCode { … }`, and off inside such a block with `with ignoreDeadCode false { … }`; Java uses `Settings.inheritAndOverride().ignoreDeadCode(true)`.
A result read with it on says `under ignoreDeadCode` in its header.

What it changes, all in the spring domain:

- **Objects made in dead code.** Every `new O(..)` in any application method is a possible value of `O`'s fields by default; on, only one in code an entry point reaches.
  This is what `targets`, `proxied`, `advice`, `flow` and the spring domain's `m.callers` resolve calls with.
- **Web-security customizers.** An `ignoring()` in code no customizer bean is known to run (a static helper nothing calls) is UNKNOWN by default, since it might run; on, and where no entry point reaches it either, it is FALSE.

### Entry points

The engine's part of it (`LiveCode`, in `code-query`) knows plain Java only.
It starts from every `static main(String[])`, every static initializer, and every class the application lists in `META-INF/services`.
From code reached:

- a static, special, lambda or method-reference call reaches its target;
- a virtual or interface call reaches its target and every override in the application's subtypes;
- `new X(..)` or `X::new` reaches every method of `X` and its application supertypes, since a library may call any of them back;
- a lambda or method reference of an application interface reaches that interface's default methods (and its application superinterfaces').

Where reached code can't be read, nothing is dead: every site counts, as with the setting off.

Everything a library starts is a domain's rule, added through a `LiveCodeContributor` ([extending.md](extending.md)).
The spring domain's, `SpringLiveCode`, adds every bean's class and `@Bean` method; every class Spring makes by name (a class literal or a constant string in reached code, a class in an annotation such as `@Import` or `@Conditional`, a class named in `spring.factories`, `spring.handlers`, `META-INF/spring/*.imports`, properties, YAML or XML files, every `WebApplicationInitializer`); what the data binder and Boot's binder make and fill (handler parameter and result types, `@ConfigurationProperties` classes, `@Value` types); and nested configuration classes.
Where a class is named by a value that isn't a constant (`Class.forName(s)`, `new RootBeanDefinition(s)` with `s` unknown), nothing is dead.
The library domains add theirs, as in the table above.

**Which contributors run:** only under `ignoreDeadCode`, and only those whose domain is in scope.
That is a domain the `with domain` names, one of its areas or the namespace above it (`with domain spring.dataflow` runs spring's), a domain a definition the statement calls names, and every domain those include, transitively.
So `with domain spring, ignoreDeadCode` runs all six.
A Java query's domains are those its handles name.

### An example

`fixture.ignores.domains` (the `ignores` source set of each fixture) passes a different `Port` to a hand-made `Target` from each mechanism, plus two from code nothing calls (`DeadPort`, and `DeadChainPort`, called only from a dead helper).
`Codec` is a `@JacksonComponent` whose nested serializer makes a `JsonComponentPort`; only jackson's rule makes that serializer live.
Both queries run on `boot-4.2-ignores.classpath` (see [The library domains](#the-library-domains)).

```
with domain spring { from method m, m.calls c where m == fixture.ignores.domains.Target#run() select targets(c) }
```
```
-- 1 row, complete, under scope App: targets(c)
[fixture.ignores.domains.BeanPort#go(), fixture.ignores.domains.ConfigImportPort#go(), fixture.ignores.domains.DeadChainPort#go(), fixture.ignores.domains.DeadPort#go(), fixture.ignores.domains.FormSetterPort#go(), fixture.ignores.domains.JsonComponentPort#go(), …]
    …
```

```
with domain spring, ignoreDeadCode { from method m, m.calls c where m == fixture.ignores.domains.Target#run() select targets(c) }
```
```
-- 1 row, complete, under ignoreDeadCode, scope App: targets(c)
[fixture.ignores.domains.BeanPort#go(), fixture.ignores.domains.ConfigImportPort#go(), fixture.ignores.domains.FormSetterPort#go(), fixture.ignores.domains.JsonComponentPort#go(), …]
    …
    because Target.port is assigned a new JsonComponentPort in fixture.ignores.domains.Makes#jsonComponent(), which makes a Target itself, with new: an object made with new, not a bean, so never proxied @ f.i.d.Target#run:15
    …
```

`DeadPort` and `DeadChainPort` drop; every port that Spring, Jackson or the binder reaches at run time stays.
