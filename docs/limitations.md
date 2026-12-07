# Limitations

BjteProbe reads compiled code and configuration files.
It never runs the application, so some answers depend on things it can't see.
When it can't decide, an answer is `UNKNOWN` and carries the reason, and a result whose rows may be missing says `partial` rather than `complete`.
This page lists where that happens, the bounds that keep the analysis finite, and the answers known to be wrong today.

For what a result carries (truth, evidence, completeness, diagnostics), see [architecture](architecture.md).
For features that are planned rather than built, see the [roadmap](../ROADMAP.md).

## Bounds

Every bound below keeps the analysis finite on any input.
Past a bound the engine doesn't guess: the value becomes opaque or cut, the row becomes `UNKNOWN`, or the result becomes `partial`, and a diagnostic says which bound was hit.

### Settings you can change

These are settings of the query language.
A `with` block changes them for the statements inside it, and `bprobe`'s `--with` flag changes them for every statement.
A result's header names the settings it was computed under.

| Setting | Default | What it bounds | Past it |
|---|---|---|---|
| `flowDepth` | 16 (at least 1) | How deeply `flow` reads objects made at one allocation site nested inside each other on a path (a tree a constructor builds). A cycle stops on its own: an object met again inside itself isn't read again | The walk stops there with `FLOW_CUT`, and the result is `partial` |
| `scope` | `App` | Which classes code relations look at: `App` (the application's classes), `All` (libraries too), a package such as `"com.acme.*"`, or a word a domain defines (`Beans`) | Classes outside the scope aren't read; an absence is stated "under scope App" |
| `ignoreDeadCode` | off | Off, code the analysis can't show runs still counts as code that may run. On, it contributes nothing | Not a bound; listed because it changes answers |
| `timeout` | 60 seconds (at least 0; 0 is no limit) | How long one statement may run, whatever it reads | The statement stops at its next cancellation check and keeps what it finished: a `select`'s rows so far, a grouped `select`'s groups so far with each `count()` UNKNOWN, an `exists` with no TRUE row UNKNOWN; the result is `partial`, with `TIMEOUT` |

`flowDepth` is defined in `CodeSchema`, `scope` in `CodeScope`, `ignoreDeadCode` and `timeout` in `Schema`.
A timed-out result is the rows found in the time given, not a sample: which rows they are depends on the order the statement reads them, and on how fast the machine is, so the same statement under a short timeout may return different rows on different runs.
Nothing a timeout stops is ever FALSE.

A chain twelve calls deep has no bound of its own: summaries and `flow`'s walk up through callers go as far as the code does, so the statement completes at the default.
`flowDepth` bounds only objects of one allocation site nested in each other, and the header names it:

```
with domain spring {
flow fixture.lineage.Leaf#salary source fixture.lineage.Chain#hop12(..)
with flowDepth 32 {
    flow fixture.lineage.Leaf#salary source fixture.lineage.Chain#hop12(..)
}
}
```

```
$ bprobe --sources boot-4.2.classpath --query-file depth.query
flow fixture.lineage.Leaf#salary
source fixture.lineage.Chain#hop12(..)
-- 1 row, complete, under flowDepth 16: flow
fixture.lineage.Chain#hop12(fixture.lineage.PayEntry) -> fixture.lineage.Chain#start(fixture.lineage.PayEntry) at return.salary DIRECT
    because Leaf.salary read from Chain#hop12()@Chain#hop11@L55 in Chain#start @ …

flow fixture.lineage.Leaf#salary
source fixture.lineage.Chain#hop12(..)
-- 1 row, complete, under flowDepth 32: flow
fixture.lineage.Chain#hop12(fixture.lineage.PayEntry) -> fixture.lineage.Chain#start(fixture.lineage.PayEntry) at return.salary DIRECT
    because Leaf.salary read from Chain#hop12()@Chain#hop11@L55 in Chain#start @ …
```

The same, for every statement, from the command line:

```
$ echo 'with domain spring { flow fixture.lineage.Leaf#salary source fixture.lineage.Chain#hop12(..) }' \
    | bprobe --sources boot-4.2.classpath --with 'flowDepth 32'
…
-- 1 row, complete, under flowDepth 32: flow
```

A value under the minimum is an error:

```
$ bprobe --sources app.jar --with 'flowDepth 0' < q.query
<--with>:1:11: error SETTING_VALUE: flowDepth is at least 1, not 0
```

Raising a bound costs time and memory: a deeper `flowDepth` reads more of every object it meets.

### Fixed bounds

These are constants in the code, most with their reason in the Javadoc beside them.

| Bound | Value | Past it | Where |
|---|---|---|---|
| Alternatives in one value (`OneOf`) | 8 | The value is `Opaque` (it keeps its sources) | `Dataflow.MAX_OPTIONS` |
| Changes to a phi or heap slot before widening | 3 | The value is widened to `Opaque` | `Dataflow.WIDEN_AFTER` |
| Value nesting / size | 16 levels / 256 parts | The deepest parts become `Cut`, keeping the top | `Dataflow.MAX_DEPTH`, `MAX_SIZE` |
| Fixpoint passes in one method | 100 | `NO_FIXPOINT` warning | `Dataflow.MAX_PASSES` |
| Field path in a value's source | 4 fields | The path is kept to 4 and marked `cut` | `Source.MAX_PATH` |
| Targets of one virtual call (class hierarchy) | 4 | The call is unknown | `Summaries.Options.DEFAULTS`, `ChaResolver` |
| Rounds to settle one recursion cycle of summaries | 4 widen, 12 give up | From round 4 a call inside the cycle answers with what the callee returns made opaque (keeping its sources); a cycle not settled after 12 rounds leaves its calls unanswered, with `SUMMARY_CYCLE` (info), and a `flow` that reads what one of them returned is `partial` | `Summaries.WIDEN_AFTER`, `Summaries.MAX_ROUNDS` |
| Summaries computed one inside another on the stack | 256, or fewer on a thread whose stack can't hold that many | The search starts again from the method it reached, so a chain of any length is read through; only a recursion cycle longer than the bound is cut, its calls past the bound unanswered, with `SUMMARY_DEPTH` (info). `bprobe`, the TUI and primes evaluate on threads with a 32 MiB stack (`EngineThreads`), which holds 256; on a caller's own thread with a smaller stack, where the stack runs out first the search starts again with half the depth it reached as the bound, for that thread from then on | `Summaries.MAX_NESTING`, `EngineThreads.STACK_BYTES` |
| Times `flow` follows a value round one recursive method | 3 | The fourth time round isn't followed, with `FLOW_CYCLE` (info), and the result is `partial` | `FlowSearch` |
| Helpers and lambdas a grammar trace follows into | 6 deep | A `CUT` step on the trace | `Tracer.MAX_NESTING` |
| Placeholder keys followed through each other's values | 32 | `PLACEHOLDER_TOO_DEEP`, unresolved | `Environment.MAX_HOPS` |
| Resolved placeholder value | 65,536 characters | `PLACEHOLDER_TOO_LONG`, unresolved | `Environment.MAX_LENGTH` |
| Placeholder nesting in one text | 64 | `PLACEHOLDER_TOO_DEEP`; the deepest is read as a plain key | `Placeholders.MAX_NESTING` |
| SpEL nesting | 256 | `MALFORMED_SPEL` | `SpelParser.MAX_NESTING` |
| SpEL expression length | 10,000 characters (Spring's own default) | Spring rejects it, and so does the parser | `SpelSyntax.MAX_LENGTH` |
| Conditional candidates at one injection point | 10 | Spring's choice is `UNKNOWN` | `Autowiring.MAX_CONDITIONAL` |
| Readings of one request pattern | 8 | The pattern is unknown | `RequestPattern.MAX_READINGS`, `MatcherRequests.MAX_READINGS` |
| Lambdas within lambdas in a router function | 16 | `h.definedIn` has no value | `FunctionalHandlers.MAX_LAMBDA_DEPTH` |

The value nesting bound is 16 levels because fewer cut builder chains (`HttpSecurity`, Micrometer) whole; the size cap is there because, without it, values with wide fan-out exhaust memory.

A circular placeholder is refused as Spring refuses it (`CIRCULAR_PLACEHOLDER`), not by the depth bound.

## What answers UNKNOWN, and why

An `UNKNOWN` row says why in its `because` lines.
The common causes:

### Incomplete inputs

- **Libraries missing.** A scan given only application classes (a class directory, a plain jar, or a `.classpath` with no `lib=` lines) can't tell whether a library class is absent, so answers that depend on one are `UNKNOWN`.
  Versions are then inferred from what the application code references, as a range (see [Spring versions](spring-versions.md)).
  Some answers don't honour this yet; see [inputs](#inputs-and-bprobe) below.
- **Wars for a servlet container.** A war without `WEB-INF/classpath.idx` is read as deployed to a container: its libraries are incomplete, since the container brings its own jars (the servlet API among them), so what they would decide is `UNKNOWN`.
  Its `WEB-INF/lib-provided/` isn't read (`PROVIDED_LIBRARIES_SKIPPED`).
- **Classes the scan can't read.** A class file that can't be parsed is reported as `UNREADABLE_CLASS` and treated as missing.

### Configuration only the running application decides

- `@ConditionalOnClass` (unless an `autoconfigured(..)` assumption names the class), `@ConditionalOnMissingBean`, `@ConditionalOnBean`, a custom `@Conditional`, and any other condition that isn't a profile, property, expression or web-application-type condition: "decided by the running application".
- A property the config files don't set, unless `config closed` is assumed or a default written in the code decides it.
  What the runtime adds (environment variables, command-line arguments, a config server) isn't seen, so it may set or override any property; `config closed` assumes it doesn't.
- Active profiles, unless the files or an assumption (`profiles(..)`) set them.
- A composed condition, even when a property condition sits underneath it.
- Assumptions decide most of these; see [writing queries](writing-queries.md).

```
$ echo 'with domain spring { from condition c select c.bean.name, c.text, holds(c) assuming config closed }' \
    | bprobe --sources boot-4.2.classpath
…
"cloudOnlyService" | "@Conditional(value={fixture.config.OnCloud.class})" | UNKNOWN
    because @Conditional is decided by the running application @ f.c.CloudOnlyService
…
"fixtureClock" | "@ConditionalOnMissingBean(…)" | UNKNOWN
    because @ConditionalOnMissingBean is decided by the running application @ f.a.FixtureAutoConfiguration#fixtureClock
```

### Versions the scan can't pin down

When the scan knows a component's version only as a range, a version-dependent fact whose range overlaps it runs anyway, and its rows are `UNKNOWN` and say which version they assume.
Under an unknown Boot version, a config document a newer Boot rejects is "maybe rejected", so every property it sets is `UNKNOWN`, even where an unconditional document sets the same value.
See [Spring versions](spring-versions.md).

### Code the analysis can't follow

- **Objects made by reflection or by the bean factory.** An object made with `Constructor.newInstance`, `BeanUtils.instantiateClass`, `BeanFactory.getBean` with explicit arguments, `ObjectProvider.getObject` with arguments, or `AutowireCapableBeanFactory.createBean`: its constructor arguments aren't read, so a call on what it holds lists every candidate, `UNKNOWN`:

  ```
  fixture.reflective.ReflectWorker#work(java.lang.String) | [fixture.reflective.Hammer#use(java.lang.String), fixture.reflective.Wrench#use(java.lang.String)]  [UNKNOWN]
      because fixture.reflective.Workshop#reflect() makes a ReflectWorker with Constructor.newInstance, whose constructor arguments aren't read, so how it sets ReflectWorker.tool isn't known @ …
  ```

- **Unresolved calls.** A virtual call with more than four application implementations, a call with a target that has no summary, recursion, and a library call no model covers are unknown calls.
  Only application code is summarised; JDK, Reactor and Spring calls are known only through method models.
  Such calls fail closed, for `trace` and `flow` alike: where a library class may be the receiver and no model answers, code nothing answers may run there.
  A model answers only for the library classes the receiver may be; where an application override may be the receiver, its own summary is read too.
- **Contradictory version assumptions.** Facts that assume disjoint `version(..)` ranges of one component can meet in one row (each was UNKNOWN, since the scan can't pin the version).
  The row is kept, listing both assumptions, rather than dropped, although no single version satisfies both.
- **Values past a bound** (see [Bounds](#bounds)).
- **Writes the heap can't fix.** A slot of an object or array that escapes into a lambda, or into a call that may write it, is not fixed: reading it gives an opaque value that says why.
- **Grammar traces past unrecognised calls.** A security DSL call the grammar doesn't know is a `KEPT`, `OPAQUE` or `DROPPED` step.
  A rule resolved past unrecognised calls lists them (`(resolved past withObjectPostProcessor)`), and a request pattern after them gets a hole, so `covers` and `overlaps` answer `UNKNOWN` on it.
- **A router function value the trace can't read** (a parameter, a field, a call the grammar doesn't know): the `handler` relation is `partial`, with a `ROUTER_UNREAD` warning.

- **`reaches` past what it can't follow.** `reaches(a, b)` is UNKNOWN rather than FALSE, and partial, where the walk from `a` meets code it can't read (a native method, an unreadable class or method body).
  It is UNKNOWN, with the path and its unknown step, where `b` is reached only through a step that may not run: a call with several implementations outside the spring domain, a field whose value isn't known under it, a lambda or method reference made (its body runs where the function object is called, which isn't read), a static initializer, or a library method calling back what an application object or lambda given to it implements.
  A library method `a` is UNKNOWN: library code isn't read.

### Questions the query language can't settle

- `covers` and `overlaps` decide by proofs and by sample paths (witnesses).
  A pair of patterns that only a witness the engine doesn't generate would settle, such as `/x*` against `*y` in one segment, is `UNKNOWN`.
- `has` searches only the element itself, not its supertypes.
- Typed annotation attributes exist only for annotations in a vocabulary.
  An annotation named literally (`@com.acme.X`) has untyped attributes only.

### Spring behaviour that isn't modelled

Where these could change an answer, the answer is `UNKNOWN` or says what it didn't read.

- **Handlers:** custom argument resolvers (Security's `@AuthenticationPrincipal`, say) and return-value handlers; `PushBuilder`; Kotlin's `Continuation` and names; the reactive wrappers of WebFlux's type-based arguments other than `Mono`; the request's `Accept` header, and `headers` conditions naming `Accept` or `Content-Type`; the mapping-lookup change in Framework 6.1.4 that takes the first annotated method rather than the nearest annotation.
- **Proxies:** `@Validated`; `@Repository` exception translation; `@EnableReactiveMethodSecurity`; AspectJ mode and `@Aspect` pointcuts; EJB's `@Asynchronous` and `TransactionAttribute`; scoped proxies, `@Lazy` injection points and user `Advisor` beans; the exclusion of `Aware` methods from transactions and caching in Framework 6.2.13 and later; generic type-variable receivers.
  `AopUtils.isReasonableProxyInterface` is mirrored loosely.
- **Bean model:** an application `ImportSelector` or registrar becomes a bean itself; `@ComponentScan` counts on any application class, whether or not Spring processes it; scan exclude and include filters are ignored; `@Bean` methods declared on interfaces aren't followed; a `@Named` class isn't scanned as a component.
- **Injection:** the candidates at an injection point are the application's beans only; library beans aren't read, so a point only a library bean could fill is `UNKNOWN` rather than an error.
- **Web configuration in application code:** `WebMvcConfigurer#configurePathMatch`, `WebFluxConfigurer#configurePathMatching` and `@EnableWebMvc` (which turns Boot's configuration off) aren't read; path-matching rows give the default unless such code says otherwise.
- **Bean order:** a class that is `Ordered` and annotated with a different order is undetermined; Framework 6.2's programmatic `ORDER_ATTRIBUTE` isn't read.
  Beans of equal order from different classes are `UNKNOWN` relative to each other, since Spring's registration order decides between them.
- **Conditions and profiles:** a repeated `@ConditionalOnProperty` (Boot 3.5 and later), `@ConditionalOnBooleanProperty` and `@ConditionalOnNotWebApplication` are `UNKNOWN`, "decided by the running application", although the config files decide them; the second of two repeated `@ConditionalOnProperty` isn't read at all.
  Framework 5.3's and 6.2's lenient reading of profile expressions isn't modelled: an expression they accept and Framework 7 rejects (`a b`, `(a)(b)`, `a &`, `a !b`) is `UNKNOWN` with `MALFORMED_PROFILE_EXPRESSION`, and so is `a & & b`, which Framework 7 reads as `a & b`.
- **Placeholders:** up to Framework 6.1, Spring resolves the whole `key:default` text before it splits it, so it resolves a default even when the key is set, and a `:` that a nested key resolves to can become the separator; the model doesn't.
  Framework 6.2.7's `spring.placeholder.escapeCharacter.default` system property isn't read.
  An unclosed `${` is a warning that no answer cites.
- **SpEL** (`SpelEvaluator`): bean references, the evaluation root (`environment`, `systemProperties`), variables and functions, method calls other than a few pure string methods, `T(..)`, constructors, indexing, selection, projection, `instanceof`, `matches`, and assignment are `UNKNOWN`.
  A `@Value` or `@ConditionalOnExpression` text holding a placeholder is checked only by `evaluate`, under a statement's assumptions.
- **Security DSL:** a sub-configuration whose methods return only its own type or `Object`, and whose `and()` the grammar doesn't know, stays opaque until a call the grammar recognises.
  A traced value passed to an interface method of application code isn't followed.
  An IP rule (`hasIpAddress`, `IpAddressAuthorizationManager`) is recorded as written; no address is compared with a request.
- **`requestMatcherDefault`** in Security 5.8.9 to 5.8.16 and 6.1.6 to 6.4.x is `UNDETERMINED` where `spring.mvc.servlet.path` maps the `DispatcherServlet` elsewhere than `/`: Security decides from the servlet registrations at startup, which aren't modelled.
- **Adapter order:** `order(b)` is a bean's order in an injected collection.
  Security 5.7 sorts `WebSecurityConfigurerAdapter`s with its own comparator (`WebSecurityConfiguration$AnnotationAwareOrderComparator`), which reads `getOrder()` or the `@Order` on the object's class only, not a `@Bean` method's `@Order` or `@Priority`, so an adapter's place among the chains can differ from its `order(b)`.
- **Validation:** Framework takes any annotation whose simple name starts with `Valid` as a validation hint; only `@Valid` is modelled.
- **Code model:** a method's generic return type arguments have no query attribute (`m.returnType` is the erased type); type annotations (`RuntimeVisibleTypeAnnotations`) aren't read, so a type-use constraint such as `List<@C String>` isn't visible.
- **Class files:** an enum `switch` reads `$SwitchMap$` as an opaque array element; multi-release jar overlays are ignored; there is no Kotlin fixture, so Kotlin lambdas, `Intrinsics` and `$default` handling haven't been checked against real `kotlinc` output; Groovy is recognised but not modelled.

## Known wrong or missing answers

These give a confident answer that is wrong, or drop one.
Each is a bug.

### Inputs and `bprobe`

- **A classes-only scan answers `FALSE`, complete, for beans that exist.** On a class directory, a plain jar or a `.classpath` with no `lib=` lines, `exists bean b where b.name == "greetingController"` is `FALSE, complete`, and `from bean b` gives no rows; it should be `UNKNOWN` and partial.
  The same scan finds no `handler` rows either: the result has 0 rows and only an `UNVERIFIED_VERSION` info line, not `UNKNOWN` rows.
- **Type lookups ignore missing libraries.** `exists type t where t.name == "jakarta.servlet.Filter"` under `scope All` is `FALSE, complete` on a scan whose libraries are incomplete.
- **`bprobe` doesn't print a scan's own input diagnostics** (text, jsonl or the TUI).
  So these pass silently and the scan stays "complete":
  - a `classes=` path in a `.classpath` that doesn't exist (a typo; a directory name containing `:`, since `classes=` is split on `:`; a symlinked `.classpath` with relative entries, resolved against the link's directory);
  - a corrupt library jar inside a Boot jar, which is dropped (`UNREADABLE_ARCHIVE`);
  - a plain jar named `.war`, which is read as a war, so its root classes are skipped (`NO_APPLICATION_CLASSES`);
  - a war whose nested jar names are too long to extract.
- **A Boot war with `classpath.idx` reads `WEB-INF/lib-provided` as libraries and claims them complete.** That is right for `java -jar`, wrong for the war deployed to a container.
- **`--output-file` can truncate a file the run reads later**: an imported query file, or a file inside a scanned `resources=` or `classes=` directory.
  It is only compared with `--query-file` and the sources themselves.
- **Answers are per scan.** Each source is its own scan, and a statement reads one scan; there are no joins across scans.
  Comparing services means comparing the outputs.
- **A very deeply nested expression** (about 20,000 parentheses) overflows the parser's stack and ends in an internal error (exit 3) rather than a query error.
- **A statement that runs out of Java stack** while it is evaluated keeps the rows it found before, partial, with the warning `STACK_OVERFLOW`; an `exists` is `UNKNOWN`, and the other statements and scans keep their results.
  Summaries nested deep never get there (they start again under a lower bound); what does is recursion elsewhere that a very deep structure drives.
- **Out of memory exits with status 1** ("the query has errors") and a JVM stack trace.
  Nothing is written until every statement finishes, and text output is built as one string, so a very large result needs memory for all of it.

### Beans and injection

- A required injection point no application bean fits keeps the class hierarchy's candidates, `TRUE`; it should be an empty `UNKNOWN`.
- A call through a value whose choice is `UNKNOWN` reads `TRUE`.
- A call through an injection point known to be empty, in shapes not read (nested containers, `orElse(null)` copied to a local, an optional `TreeSet`'s `first()`): `targets(c)` and `flow` answer `TRUE`.
- `Comparable` is read without its type argument in a `SortedSet`.
- The other family's `@Resource` (javax beside jakarta) on a static field, and the other family's JSR-330 `@Named` or `@Qualifier` read as a qualifier.
- `Optional<ObjectProvider<T>>` through `getObject()` isn't read.
- `@Inject` on one of several constructors gives no `injection` row.
- An optional setter's union names a method that never runs.
- JSpecify type-use `@Nullable` and Kotlin nullability aren't read (the code model has no type annotations), so on Framework 7 an injection point they make optional reads as required.
- A `@Bean` method declared as a concrete class that returns a subclass narrows to the declared class's method, so an override in the subclass is missed.
- A `@Bean` method returning a lambda.
- Third-party jars named `spring-boot-*` (such as spring-boot-admin) give false `MIXED_VERSIONS` warnings.
- **Member classes Spring registers through their enclosing class are missing.**
  A nested class of an imported or auto-configured class (a `@Component`, a `@Configuration`, or a class with only `@Bean` methods), a nested class with only `@Bean` methods inside a scanned configuration class, and a non-static inner `@Component` aren't beans, and neither are their `@Bean` methods, so `exists bean` is `FALSE, complete`.
  An injection point only they fill is `[]`, `UNKNOWN`, with a reason saying Spring fails to start, or `[]` with no `UNKNOWN` when it is optional.
- **A `@SpringBootApplication` class outside its own scan base packages isn't a bean.**
  When `scanBasePackages` or `scanBasePackageClasses` don't cover the class's own package, the class and its `@Bean` methods are missing, so `exists bean` is `FALSE, complete`, and an injection point they fill is `UNKNOWN`, with a reason saying Spring fails to start.
- **`@ComponentScan` base packages are read as written.**
  A value listing several packages separated by commas, semicolons or whitespace, an Ant pattern such as `com.acme.*`, or a `${..}` placeholder matches no package, so the components Spring finds there are missing, `FALSE, complete`.
- **Of two `@ComponentScan` annotations on one class, only the first is read.**
  The components only the second one reaches are missing, and `bean` says complete.
- **A class reached only through `@Import` ignores its importer's conditions.**
  When the importing configuration is skipped by a property or profile condition, or is an auto-configuration whose condition fails or that `notAutoconfigured(..)` excludes, the imported class and its `@Bean` methods still read `enabled(b)` `TRUE`, complete.
- **Auto-configuration exclusions are ignored.**
  An application auto-configuration excluded by `@SpringBootApplication(exclude = …)`, `excludeName` or `spring.autoconfigure.exclude`, or registered in an application without `@EnableAutoConfiguration`, is a bean, and so are its `@Bean` methods, with `enabled(b)` `TRUE`, complete.
- **Beans that `@EnableConfigurationProperties` and `@ConfigurationPropertiesScan` register are missing.**
  The properties classes they name or find aren't beans, complete, and an injection point they fill is `UNKNOWN`, with a reason saying Spring fails to start.
- **A custom stereotype's own `value` doesn't name the bean.**
  A class annotated `@ConvName("convBean")`, where `@ConvName` is meta-annotated with `@Component` and declares `String value()` without `@AliasFor`, gets its default name, complete, where Spring names it `convBean`.
- **On Framework 5.3, an `@AliasFor` to a stereotype's `value` names the bean, though 5.3 ignores it.**
  `@AliasName(name = "aliasBean")`, whose `name` is `@AliasFor(annotation = Service.class, attribute = "value")`, gives a bean named `aliasBean`, where Spring 5.3 uses the default name.
- **An `@Import`ed class with an explicit stereotype name is named by its class.**
  `@Import(Named.class)` with `@Component("custom") class Named` gives a bean named by the fully qualified class name, complete, where Spring names it `custom`; `@Configuration("cfgName")` does the same.
- **An abstract `@Component` with a `@Lookup` method isn't a bean.**
  Spring registers it (as a subclass it generates), but `bean` has no row for it, complete, and an injection point it fills is `UNKNOWN`, with a reason saying Spring fails to start.
- **A `@ManagedBean` class isn't scanned as a component.**
  On Framework 5.3 and 6.2, a `javax` or `jakarta` `@ManagedBean` class in a scanned package isn't a bean, so an optional injection point it fills is `[]`, `TRUE`, complete.
- **`spring.main.allow-bean-definition-overriding=true` is ignored.**
  Two definitions with one name both stay beans, with a `BEAN_NAME_CONFLICT` warning that Boot refuses to start, and an injection point still gets the overridden definition as a candidate, complete.
- **On Framework 5.3, overloaded `@Bean` methods of one name give two beans.**
  `@Bean Svc svc()` and `@Bean Svc svc(Dep d)` in one configuration give two `svc` rows and a `BEAN_NAME_CONFLICT` warning, where Spring 5.3 starts with one bean `svc`.
- **Beans from `@ImportResource` XML or an application `BeanDefinitionRegistryPostProcessor` are missing, and `bean` says complete.**
  An injection point they fill is `UNKNOWN`, with a reason saying Spring fails to start.
- **A scoped proxy's target definition is missing.**
  A component with `@Scope(proxyMode = ScopedProxyMode.TARGET_CLASS)` has its `proto` row but no `scopedTarget.proto` row, and `bean` says complete.
- **On Framework 7, `@Bean("")` names the bean `""`.**
  Spring names it after the method.
- **A nested component class whose binary name contains `$$` gets a mangled name.**
  `@Component public static class $Dollar` inside `Outer` is named `outer..Dollar`, where Framework 6.2 and 7 name it by its fully qualified binary name, `Outer$$Dollar` with its package.
- **A `FactoryBean`'s product isn't an injection candidate.**
  A `@Component` implementing `FactoryBean<Foo>`, or a `@Bean` method returning one, isn't counted as a `Foo`, so a `List<Foo>` or `Map<String, Foo>` point leaves out the product, `TRUE`, complete.
  A single `Foo` point only the product fills is `UNKNOWN`, with a reason saying Spring fails to start.
- **A `@Bean` method declared as an interface type counts only as that type.**
  With `@Bean Step declared() { return new Impl(); }` beside `@Bean Impl concrete()`, an `Impl` injection point gets `[concrete]`, `TRUE`, complete, although whether Spring finds one candidate or two (and fails to start) depends on the order it creates the beans.
- **A superclass's `@Autowired` setter overridden without `@Autowired` still reads as an injection point.**
  The subclass bean gets an `injection` row for it, with candidates, `TRUE`, complete, although Spring never calls the overriding setter.
- **With several `@Autowired(required = false)` constructors, the first one declared is read.**
  Spring uses the greediest one it can satisfy, but the `injection` rows are the first constructor's, with `i.required` `TRUE`, and a parameter no bean fills is `UNKNOWN`, with a reason saying Spring fails to start.
- **An inherited `@Bean` method overridden without `@Bean` is read from the superclass.**
  When a `@Configuration` subclass overrides a superclass's `@Bean` method and doesn't repeat `@Bean`, `objectClass(b)` gives the class the superclass body returns, complete.
- **`@Autowired` members of the object a `@Bean` method returns aren't injection points.**
  `@Bean Foo foo() { return new Foo(); }` with `class Foo { @Autowired Dep dep; }` gives no `injection` row for `dep`, complete, though Spring injects it.
- **An `@Autowired` interface default method isn't an injection point.**
  A component implementing `interface NeedsDep { @Autowired default void setDep(Dep d) {…} }` has no `injection` row for it, complete, though Spring calls it.

### Calls and `flow`

- The JDK calling back into application objects is missed: `hashCode`/`equals` in `HashMap.put`, `toString` in `String.valueOf`, a comparator, `String.join` over an application `Iterable`, copy constructors, `addAll`, `List.copyOf`.
  Where the override writes, the answer is `TRUE` and should not be sure.
- A `flow`'s route, with a sink alone (no source), starts where the value is first seen in the analysed code, so the calls a repository read was returned across before that aren't in it: `route` is `[]` for a handler that reads the repository itself.
- A `flow`'s route lists the calls a value moved between methods through (returned across, passed down through), not the calls it goes into and comes back out of, such as a helper returning it.
- A method as a `through` waypoint matches a call that runs that method, not a value merely being in it.
- `flow` misses an application override of a JDK method that reads its receiver (a `HashMap` subclass whose `values()` reads `get("k")`).
- A non-bean object's field holding a lambda of an application interface.
- The grammar tracer follows an application helper by the method named, not its overrides.
- Summaries outside `flow` dispatch through beans by the bean-aware resolver rather than `targets(c)`'s choice.
- A value through a call that gave up isn't summarised: `flow` reports it `DERIVED`, `TRUE`.
- A JDK proxy handler's argument isn't a `flow` source.
- `flow` doesn't follow a value one method stores in the heap (a field, a library's collection) and another reads back, and an object holding the subject counts by its static type only (a parameter declared `Object` doesn't).
- Summaries are context-insensitive.
  Summaries have no depth bound; those of a recursive cycle are solved together, so a summary is the same whichever method was asked first, but a cycle that doesn't settle (`SUMMARY_CYCLE`) leaves the calls inside it unanswered.
  With a `flow`'s source tracked, a cycle of 7 or more methods usually doesn't settle, so a route round it is missed; the result is partial, with `SUMMARY_CYCLE`, where a value the flow reads was returned by one of those calls.
  What such a call stores in an object it was given is lost too, and that alone doesn't make the result partial.
  A recursion cycle longer than 256 methods is cut where summaries nest 256 deep (`SUMMARY_DEPTH`), and what it answers then depends on which of its methods was asked first.
  On a caller's thread whose stack holds fewer than 256 nested summaries (the Java API on a thread with a small stack), a cycle longer than what the stack holds is cut there too, and the diagnostic says so; what was read with it cut is kept for that statement only, so a thread with a larger stack reads the cycle whole.
  `flow` stops following a value round a recursive method after three times (`FLOW_CYCLE`), so a flow only a fourth time round would show is missed, and the result says partial.
  A route that goes round a recursion cycle whose summaries take more than 4 rounds to settle (one of three methods or more) is `DERIVED`, not `DIRECT`: from round 4 the calls inside the cycle answer with values made opaque, which keep their sources and routes but not that the value is the subject itself.
- The heap is flow-insensitive and keyed by allocation site: a field stored twice (two values in one constructor, say) reads as either value, not the last one written.
- Objects returned by one factory method share its allocation site, so two of them share heap fields.
- Writes made inside lambdas a model applies (`Optional.map`, stream functions, `forEach`) are dropped, and a constructor's writes to objects other than the one it builds are never seen.
- `Collectors.joining(..)` and other collectors not known to make a mutable collection are read as a container of the stream's elements, not as the joined string.
- A `char` reaching a string concatenation as an `int` constant after interprocedural substitution prints as a number.
- Exceptions: a block that may throw from a call or `athrow` inside a `try` gets an edge to the handler; implicit exceptions (a null dereference, an array index) get none.
- A conditional security matcher, `if (c) securityMatcher("/a") else securityMatcher("/b")`, counts both steps as if both ran.
  This holds for every grammar: a trace doesn't follow branches.

- A functional (router) handler's request data isn't a `flow` source through `binding(p)`: its parameter is `UNKNOWN`.
- **Under `with domain spring`, a call on `this`, a parameter, a static field or an enum constant runs every method the class hierarchy lists, `TRUE`.**
  A template method's `this.hook()` lists the hook of a subclass no one makes, and `reaches` to it is `TRUE`, where outside the domain it is `UNKNOWN`.
  `m.callers` lists such calls, complete, also under `ignoreDeadCode`, and `flow` gives a complete row through the subclass no one makes.
- **A value handed directly to a JDK method no model covers is lost, and `flow` says complete.**
  `append` on a `StringBuilder` held in a variable, `StringJoiner.add`, `ArrayDeque.push`, `StringWriter.write`, `Map.merge`, a `computeIfAbsent` function and a library exception's constructor, each read back in the same method and written to a sink, give no row and no `FLOW_UNMODELLED`.
- **A value carried by a thrown exception is lost, and `flow` says complete.**
  `throw new CarrierEx(secret)`, in the same method or in a callee, then `catch (CarrierEx e) { audit.write(e.payload); }` gives no row and no diagnostic.
- **A value stored in a static field or a field of `this` and read back in the same method is lost, and `flow` says complete.**
  `STATIC = secret; audit.write(STATIC);` or `this.last = secret; audit.write(this.last);` in one handler gives no row, while the same store into a local `new Holder()` gives one.
- **A value through a call that gave up gets the path where it sat in that call's argument.**
  `audit.write(String.format("%s!", secret))` and `audit.write(String.join(",", List.of(secret)))` give `at` `arg0[]`, as if the subject were an element of the `String` argument, rather than `arg0`.
  Any call no model covers that is given an array or container holding the subject does the same.

### Security traces

- An application object (not a lambda) given to a call the grammar keeps, such as `http.requiresChannel(new MyCustomizer())` whose `customize` calls `c.and().securityMatcher("/b/**")`: the chain is reported complete, and the matcher the object sets starts a root of its own.
  Only function arguments are searched.
- A chain read back from an escaped holder (`holder.getHttp().securityMatcher(..)`), or from a caught exception that holds it, starts a root of its own.
  The method's chain is partial, but the new root has only the matchers set on it, so "every root has matcher X" can read `FALSE` for it although it is the same `HttpSecurity`.
- A read of `trace` narrowed to a kind of step that isn't known to be complete stays partial, even when no step of that kind exists.
- Kotlin `$default` methods aren't excluded from traces (unchecked: there is no Kotlin fixture).
- Two security chains of equal order declared in different classes have an `UNKNOWN` place in the chain order.
- **A Security 5.7 `WebSecurityConfigurerAdapter` that doesn't override `configure(HttpSecurity)` has no chain.**
  The chain its inherited `configure(HttpSecurity)` builds (any request authenticated, form login, basic) isn't read, so its requests are reported as decided by a later chain, or by none, and `bootDefaultChain`'s `applies` is `FALSE`, complete.
- **A `SecurityFilterChain` bean built without `HttpSecurity` (`new DefaultSecurityFilterChain(matcher)`) has no trace and no chain root, and nothing says it is missing.**
  Requests it matches are reported as decided by a later chain, complete, although Spring sends them through this chain first.
- **`bootDefaultChain`, `role(..)` and `requestMatcherDefault` count beans whose conditions are off.**
  A `SecurityFilterChain` bean whose condition is `FALSE` still makes `bootDefaultChain`'s `applies` `FALSE`, a `GrantedAuthorityDefaults("MY_")` bean whose condition is `FALSE` still makes `role("ADMIN")` `MY_ADMIN`, and on Security 6.5 a disabled `PathPatternRequestMatcher.Builder` bean still makes `requestMatcherDefault` `PATH_PATTERN`, complete.
- **On Security 7, a `Customizer<HttpSecurity>` or `Customizer<ServerHttpSecurity>` bean isn't applied to the chains.**
  Spring applies it to every chain before the chain's own code, but its steps are a root no chain owns, so a rule it adds (`requestMatchers("/a/**").denyAll()`) is missing, and a later `anyRequest().permitAll()` is reported as deciding `/a/x`, complete.
- **What Security does with a request no `authorizeHttpRequests` rule matches isn't modelled, though it differs by version.**
  With `requestMatchers(HttpMethod.GET, "/a").permitAll()` and no `anyRequest()`, Security 5.7 lets every other request through and Security 6 and later deny it.
  The shipped `security-endpoints.query`'s "Endpoints only permitAll reaches" gives the same rows on every version: on 5.7 it leaves out `/b`, which is open, and on 6 and later it lists `/a`, although `POST /a` is denied there.

### Proxies and advice

- **Under `@EnableGlobalMethodSecurity`, `advice(c)` lists every method-security annotation it finds, though Spring applies only the first source that has one (pre/post, then `@Secured`, then JSR-250).**
  A method with `@PreAuthorize` and `@Secured`, or with `@Secured` and `@RolesAllowed`, lists both, complete.
  A class-level `@PreAuthorize` with a method-level `@Secured` lists only `@Secured`, although only the `@PreAuthorize` applies.
- **Two different `@PreAuthorize` reaching one method under `@EnableMethodSecurity` give one entry, where Security 6 and 7 throw on every call.**
  Two meta-annotations on the method carrying different `@PreAuthorize`, or one on an interface method and another on the abstract superclass method the class inherits, make `advice(c)` list one `@PreAuthorize`, complete, although each call fails with `AnnotationConfigurationException`.
- **A class-level `@PreAuthorize` or `@Secured` on a subclass is listed by `advice(c)` for a method the subclass inherits from an unannotated superclass, complete.**
  Spring runs that inherited method unchecked.

### Web

- **A handler method inherited from a package-private superclass is missing.**
  A public controller extending a package-private class whose public methods carry the mappings has no `handler` rows for them, servlet or WebFlux, and the result says complete; `binding(p)` has no rows for their parameters either.
- **A generic interface mapping implemented by an inherited method is missing.**
  `@RestController class Ctl2 extends Base2 implements Api2<String>`, where `Api2<T>` declares `@PostMapping("/ib2") String s(@RequestBody T t)` and `Base2` declares `s(String)`, has no `handler` row, complete, though Spring maps `POST /ib2`.
- **`binding(p)` reads a `ZoneOffset` or `SimpleTimeZone` parameter as `REQUEST`.**
  It is `REQUEST`, complete, on servlet and WebFlux, where Spring binds it as a model attribute on Framework 5.3 and as a request parameter on 6.1 and later.
- **`writesBody(h)` is `TRUE` for a servlet handler with `@ResponseStatus(reason = …)`.**
  Spring sends the status and reason as an error and writes no body, but a `@RestController` method with it reads `TRUE`, complete.
- **`writesBody(h)` is decided from a declared `Object` return type.**
  A `@RestController` method declared `Object` that returns a `ModelAndView` reads `TRUE`, and a `@Controller` method declared `Object` that returns a `ResponseEntity` reads `FALSE`, complete, though Spring decides from the returned value (here a redirect with no body, and a body).
- **A route chained onto a built router is listed twice.**
  In `route()...build().andRoute(..)`, `.and(..)` or `.andOther(..)`, every route added after `build()` has two identical `handler` rows, and the result says complete.
  An `.andNest(..)` after `build()` has its row once, but adds a `ROUTER_UNREAD` warning, and the result is partial.

### Library domains and dead code

- The library domains (`jackson`, `servlet`, `validation`, `jpa`, `springData`) register no relations or functions yet: `with domain jackson` alone changes nothing a text query can see.
  Their only rules feed `ignoreDeadCode`.
- Their vocabularies aren't registered with the schema, so a query can't name their symbols, and the vocabulary goldens don't range-check them.
- Plain `m.callers` outside `with domain spring` ignores `ignoreDeadCode`; under `spring` it still lists callers that are themselves dead.

### Environment

- `spring.config.import` isn't followed when resolving properties.
- `binding(p)` over a partial `handler` stays complete and hides `ROUTER_UNREAD`; the same holds for the readers behind `ignoreDeadCode`.
- **`@PropertySource` files aren't read.**
  A property only a `@PropertySource("classpath:extra.properties")` file sets reads as unset: under `config closed`, a `@ConditionalOnProperty` on it reads `FALSE`, and a `@Value("${ext.k:none}")` resolves to `"none"`, `TRUE`, even without `config closed`.
- **A placeholder in `spring.profiles.active` is taken as the literal profile name.**
  With `spring.profiles.active=${app.profile:dev}`, `@Profile("dev")` beans read `FALSE`, complete, against active profiles `[${app.profile:dev}]`, and `application-dev.properties` isn't applied.
- **`spring.profiles.active` isn't trimmed or emptied as Boot binds it.**
  A blank `spring.profiles.active=` counts as one empty profile, so `@Profile("default")` beans read `FALSE`, and a trailing space (`a, b `) stays in the last name, so `@Profile("b")` beans read `FALSE`, complete.
- **`spring.profiles.default` in the config files is ignored.**
  With `spring.profiles.default=dev` and no active profile, under `config closed`, `@Profile("default")` beans read `TRUE` and `@Profile("dev")` beans `FALSE`, and `application-dev.properties` isn't applied.
- **Profiles from `spring.profiles.include` are applied after the active ones.**
  With `spring.profiles.active=act` and `spring.profiles.include=inc`, a key both profile files set takes `application-inc.properties`'s value, complete, where Boot applies `inc` first, so `application-act.properties` wins.
- **Profile groups aren't read, and the answer still says complete.**
  With `spring.profiles.active=prod` and `spring.profiles.group.prod=db`, `@Profile("db")` beans read `FALSE` and `@Profile("!db")` beans `TRUE`, complete, against active profiles `[prod]`, and `application-db.properties` isn't applied.
- **`@Profile` expressions with `!!` follow Framework 7 on every version.**
  On Framework 5.3 and 6.2, `@Profile("!!a & b")` means `!b`, but it is read as `a & b`, so with profile `a` active the bean reads `FALSE`, complete.
- **YAML scalars are kept as written, not as Boot loads them.**
  `0x1F`, `0123`, `0b101`, `+12`, `3.10`, `1:30`, `1_000`, `1.5e+3` and `.inf` are read as that text, complete, so `propertyValue` and `@ConditionalOnProperty(havingValue = ..)` compare against the text rather than `31`, `83`, `5`, `12`, `3.1`, `90`, `1000`, `1500.0` and `Infinity`.
- **An empty YAML sequence reads as unset.**
  Boot sets `ye.list: []` to an empty value, but it reads as not set, so `@ConditionalOnProperty("ye.list")` reads `FALSE`, complete.
- **A `#---` separator next to a comment line still splits a `.properties` file.**
  Boot doesn't split there, so an activation property after the separator applies to the whole file, but the file is read as two documents, so a key before the separator reads as set without that activation, complete.
- **`.properties` config files are read as UTF-8, where Boot reads ISO-8859-1.**
  `u.word=café` written in UTF-8 is `café`, and `@ConditionalOnProperty(havingValue = "café")` reads `TRUE`, complete; Boot sees `cafÃ©`.
- **`application.yml` and `application.yaml` are applied in the wrong order, and `application.xml` isn't read.**
  Where both YAML files set a key, `application.yaml`'s value wins, where Boot's `application.yml` value does.
  A property only an XML properties file `application.xml` sets reads as unset, complete.
- **A config document activated by `spring.config.activate.on-cloud-platform` applies unconditionally.**
  Its properties read as set, `TRUE`, complete, with no assumption, although the platform the application runs on decides them.
- **A property name in code that isn't in canonical form is matched relaxed, where Spring matches it only exactly.**
  `@Value("${r.dashKey:MISSING}")`, `${r.dash_key}`, `${R.DASH-KEY}`, `@ConditionalOnProperty(prefix = "r", name = "dashKey")` and `name = "a.t "` find a file's `r.dash-key` or `a.t`, complete.

### Under `ignoreDeadCode` only

These library shapes make classes count as dead when they aren't: a Jackson builder's parameter types, `@JsonMixin`, type-variable bounds, `req.body(X.class)`, a mapper given `X.class`, `constructCollectionType`, a `Class` constant, a class named by JSON input, `Binder.bind`, a `@Bean @ConfigurationProperties` method declared `Object`, and `@ImportResource` of a `.conf` file.

### Reasons that name the wrong cause

The answer is right; the `because` line is not.

- `TRACE_HANDED` names the chain as the receiver when a chain is handed on as an argument.
- Some `UNKNOWN` rows have no reason, and an anonymous class can be rendered as `2#add`.
- A query file that imports itself is reported as `IMPORTED_ERRORS` around `IMPORT_CYCLE`, one level late.
- **A customizer lambda held in a `static final` field and passed to `authorizeHttpRequests(..)` is blamed on the call.**
  The chain is partial, with `TRACE_HANDED` saying the tracer doesn't follow `authorizeHttpRequests`; what it can't read is the field.
- **An `@Lazy` injection point no application bean fills says Spring fails to start unless a library's bean fits.**
  It is `UNKNOWN`, as a `@Lazy` point is, but Spring injects a lazy-resolution proxy and starts.

### Applications that don't start

Spring refuses to start these applications, but the answers read them as if they ran, with no diagnostic.

- **A mapping or path setting that stops the application is read as a working handler.**
  `**` or `{*rest}` before the end of a pattern (`/a/**/b`, `/r/{*rest}/x`) gives `handler` rows, complete.
  So do a class-level `/cls/**` with a method-level path on Framework 5.3, `spring.mvc.pathmatch.matching-strategy=ant_path_matcher` on Boot 4, and `spring.mvc.servlet.path` set to `sv`, `/sv/*` or (Boot 4) `/sv/`; with `sv`, the request reads `GET,HEAD sv/x`.
- **`@Profile({})` reads `FALSE`.**
  Spring requires at least one profile expression.
- **On Framework 6.2 and 7, overloaded `@Bean` methods of one name give two beans, and the warning names another cause.**
  `bean` has two rows of the name with `BEAN_NAME_CONFLICT`, which says Boot refuses to override bean definitions; Spring refuses the overloaded methods themselves.
- **On Framework 5.3 and 6.2, `@Bean("")` is a bean named `""`.**
  Spring refuses an empty bean name.
- **On Framework 5.3, a nested component class named `$Dollar` inside a component `Outer` is a bean named `outer..Dollar`.**
  Spring 5.3 names it `outer`, the same as its outer class, and refuses the clash.
- **Method security on a `final` class reads as a CGLIB proxy.**
  `advice(c)` on a `@PreAuthorize` method of a `final` component lists the advice and says the bean is proxied by CGLIB, complete, also when the class implements an interface it is injected as.
- **A security chain the configurer refuses gets rule rows.**
  Rules after `anyRequest()` (`anyRequest().authenticated().requestMatchers("/a/**").permitAll()`), `authorizeRequests` and `authorizeHttpRequests` in one chain, and `hasRole("ROLE_ADMIN")` in the DSL give `trace` rows and rule answers as usual, complete.

### Output of `bprobe`

- An assumption configuration prints string values unescaped: `--assume 'profiles("a\"b")'` is echoed as `profiles("a"b")`.
- `--assume 'config closed' --with 'domain spring, assumptions cli'` fails with `DUPLICATE_SETTING`: the other `assumptions` is the one `bprobe` adds for `--assume`.
- `--flag=value` isn't accepted, and there is no `--` end of options, so a source whose name starts with `--` must be written as `./--name`.
- An auto-configuration name with inner spaces (`autoconfigured("A B")`) is accepted, with only an `UNKNOWN_AUTOCONFIGURATION` warning.
- Error carets are misaligned on lines with tabs, and columns count UTF-16 units.
- Text output writes control characters in inputs (a property value, a file name) to the terminal raw; jsonl escapes them.
- Imports of a query file reached through a symlink resolve beside the link; imports of an imported file resolve beside its target.

## What the tests establish

- **Lifting:** every method on the fixture classpaths lifts; its SSA is well formed (every use defined once, phi inputs match predecessors), its stack heights agree with every reachable `StackMapTable` frame, and the output is the same across runs (`LifterCorpusTest`).
  The well-formedness check tests that each use is defined, not that the definition dominates the use.
- **Dataflow:** every method reaches a fixpoint (`DataflowCorpusTest`).
  That shows termination, not precision.
  Precision is covered by the goldens and targeted tests (`SummariesTest`, `DataflowTest`, `GrammarTest`).
- **Vocabulary ranges:** `SpringVocabularyTest.noCandidateIsPresentOutsideItsExpectedRange` catches a name present outside its range on the three fixture generations.
  It can't catch a name absent inside its range, nor a change between the generations checked.
- **Archives:** the Boot 2.3/2.4 `classpath.idx` form (bare file names) is untested, and the synthetic archives in the tests are written by the same understanding of the layout that reads them.
- **Field lineage:** the lineage cases in `fixtures/boot-4.2/.../fixture/lineage` are in-process only; a MapStruct mapper is a hand-written stand-in for generated code, not real MapStruct output.

## Performance limits

Details and figures are in [performance](performance.md).

- Only the last binding of a join is bucketed (by a hash of an equality, or a keyed function's coarse key).
  Earlier bindings run as a nested loop in the order the query writes them: there is no join reordering, and `where` conjuncts aren't pushed down.
  Put the most selective binding first.
- `==` between an entity and a type matches subtypes, so it is never hashed: such joins stay nested loops.
- Statements check for cancellation at fixed sites.
  The longest stretch between two checks is about 120 ms on a large classpath under `scope All`, and it grows with the classpath.
  A cancel discards the memo being computed, so a cancelled cold statement redoes it next time.
- A cold `bprobe` run of a first `handler` or `targets(c)` query on a real service takes about 0.8 to 1.3 s after JVM start-up, more than a first `bean` query.

## Other known gaps

### Query language

- A domain's `includes(..)` only selects which `ignoreDeadCode` contributors run.
  It brings none of the included domains' names into scope.
- Recursive definitions aren't supported: a definition can't call itself or a definition declared after it.
  Walking a call graph is the code built-in's `reaches(a, b)`.
- `reaches` is a built-in name, so a definition named `reaches` (allowed before) is now `NAME_TAKEN`.
- Building a schema keeps only type symbols; other kinds of symbol are ignored.
- The code built-in's modifiers are what the class file records, so a modifier javac doesn't write has no attribute: `non-sealed`, and `strictfp` (implicit since Java 17).
  Another compiler's are as it wrote them: a Kotlin class is final unless `open`, and its `internal` is `public` in the class file.
- A statement that reads only a partitioned relation's declared partitions (only `handler`, say) still builds the whole relation, because the partitions aren't extracted separately.
  A fresh JVM's first such query on a multi-service corpus takes a second or so.

### Ignore dead code

- A class name the code builds as text (a registrar's built bean name, say) makes nothing dead, so a truly dead customizer's ignore reads `UNKNOWN` rather than `FALSE`.
- `@ServletComponentScan`'s packages aren't read, so every `@WebServlet`, `@WebFilter` and `@WebListener` class in any package counts as live.
- Every `@Entity`, `@MappedSuperclass`, `@Embeddable` and `@Converter` class counts as live, whether or not the persistence provider is configured to manage it.
- Repository base packages aren't read, so a fragment implementation class of the matching name in any package counts as live.
- `spring.config.import` locations outside the classpath (`file:`, `configtree:`) aren't read.
- An ignore run through a bean whose value comes from an unread field answers `UNKNOWN`, since that bean may be any customizer.
- Without `ignoreDeadCode`, an ignore in a helper that no known customizer bean calls answers `UNKNOWN` rather than `FALSE`.
  Code that no customizer bean is known to run counts as may-run, in the upper reading only.

### Calls and dispatch

- A virtual call considers every application class the called type admits, not the receiver's narrower static type (a parameter's or field's declared type), so such calls may fail closed more often than needed.
- A resolver can't declare its targets exhaustive, so a bean resolver's narrowed set is still compared with the class hierarchy's, and such calls may fail closed.
- A call on a field set by a constructor that stores twice, or by two `@Autowired` constructors that disagree, answers `targets(c)` `UNKNOWN`, since which constructor Spring calls isn't read.
- An object made through a constructor reference (`Ref::new`) leaves `targets(c)` on its fields `UNKNOWN`: the reference's arguments aren't read.
- An object of a bean class made from a method parameter that isn't followed leaves `targets(c)` on its field `UNKNOWN`.
- `flow` doesn't model Spring writing a handler's return value to the response, so a returned value has no caller beyond the handler.
- `reaches` doesn't follow library code: what a library method runs of the application is read only from what it is given (an application object of a library type it takes, a lambda of one) and from the overrides a receiver's class has of the library type's other methods.
  A library calling back through a parameter declared `Object`, through reflection (Spring calling a handler, an event listener, a `@Scheduled` method), or through an object it holds from earlier (a listener registered elsewhere) isn't read, so `reaches` can answer FALSE where such a callback reaches `b`.
- `reaches` reads no method model, so a function object a JDK or Reactor call is known to call (`list.forEach(x -> ..)`) is UNKNOWN through the lambda, not TRUE, and every lambda of a functional interface a library method takes is a possible callback, whether or not it is the one given.
- `reaches` treats every call in reached code as made: a call behind a branch that can't be taken still counts.

### Autowiring and generics

- A `@Resource` looked up in JNDI (`lookup`, `mappedName`), naming a type, or holding a placeholder answers `UNKNOWN`.
- An `ObjectProvider` or JSR-330 `Provider` injection point answers `UNKNOWN`, since which of its methods the code calls isn't read.
  `candidates(i)` is `UNKNOWN` for it.
- A `@Qualifier` on the class of a `@Bean` method's object (not its declared type) isn't read, so the injected bean is `UNKNOWN`.
- Conditions that move together (two beans under one profile) are read as independent, which may add an impossible configuration: a further "may" or an `UNKNOWN`.
- A `@Bean` method's generic return type that reaches the injection point's type through its own supertypes isn't followed, so the generic match is `UNKNOWN`.
- Bounds of a `@Bean` method's own type variables aren't read, so its strict generic match is `UNKNOWN`.
- A bounded wildcard's own type arguments aren't compared: a match within the bound is `UNKNOWN` where the bound has arguments.
- A field whose type is a superclass's type variable (`@Autowired T dep` in `Base<T>`) is `UNKNOWN` with no candidates, even where the bean's class fixes it (`Child extends Base<Foo>`).

### Bean fields

- A bean field stored with two different values in one constructor is unknown, since the heap is flow-insensitive.
- A bean field written outside a constructor's own body and injection, or by code the scan can't read, is unknown.
  That includes a write in a private helper only the constructor calls (`this.port = p` in `init(p)`), so `targets(c)` on the field is the class hierarchy's list, `UNKNOWN`.
- A field injected with `@Value`, an injection setter the application also calls, a `@Bean` method writing the field, and a full configuration's call of another `@Bean` method all leave the field unknown.
- The object a `@Bean` method returns for a bean declared as another type is unknown, since Spring's injection into it as that type isn't read.
- An object made through a constructor reference (`Dispatch::new`) is unknown, since what it is given isn't read.
- A reflective or bean-factory creation call whose class isn't followed to a literal makes every bean field it could set unknown.
- Deserialization and bean definitions with explicit constructor arguments aren't read as ways a bean-class object is made.
- Spring's choice of a Kotlin class's primary constructor (with the default one, the greediest it can satisfy) isn't read.

### Proxies and advice

- `advice(c)` is `UNKNOWN` when entries of different families share an order, since Spring's advisor registration order isn't read.

### Security matchers and traces

- Several `securityMatchers` that only together cover a request don't count as covering it: the query language has no union of denotations.
- A `CUSTOM` or `UNDETERMINED` matcher is read as unknown: a hole, and every request as an upper bound.
- An HTTP method the code doesn't fix makes a matcher's whole request denotation unknown.
- Matcher objects of other classes (Boot's `PathRequest`, application-defined `RequestMatcher`s) aren't read and give an unknown request.
- A kept or opaque `matcherWriter` call on a value the grammar holds in another state (an opaque value, a searched function's parameter) makes the security chain partial in every kind, with `TRACE_UNREAD_MATCHER`.
- A chain held by a thrown value is handed on at every throw, even when the exception is caught in the same method, so a builder chain configured through a caught exception is reported partial rather than followed into the handler.
- A role hierarchy handed to code the tracer doesn't follow can't be read, so `role("ADMIN") > role("USER")` answers `UNKNOWN` (reason `TRACE_HANDED`).
- The `trace` relation has rows but is incomplete (a `NO_BODY` warning) for Spring Security below 5.7 or Spring Framework below 5.3.

### Security customizers and roles

- Where a customizer bean's object can't be read (a `@Bean` method returning a field or an untraced call result), `m.customizerBean` is partial and `exists` over it is `UNKNOWN`.
- A `WebSecurity` customizer run through a functional variable (`Consumer<WebSecurity> c = Helpers::ignore; c.accept(web)`) or a lambda held in a field has no `m.customizerBean` row though it runs.
- Customizer code that no bean is known to run is `UNKNOWN` by default (`FALSE` only under `ignoreDeadCode`, when no entry point reaches it).
- With several role hierarchies, which one Spring uses isn't modelled, so an order between two roles holds only where every hierarchy says it.
  A hierarchy that can't be read (a non-constant text, a chain with calls read past) decides nothing, so comparisons are `UNKNOWN`.
- Which consumers honour a declared `GrantedAuthorityDefaults` role prefix, by Security version, isn't modelled: `rolePrefix` doesn't distinguish `authorizeRequests` from `authorizeHttpRequests`.
- A default marked `ASSUMED` is assumed because the servlet registrations at startup aren't modelled.

### Web

- A router builder handed to code the tracer doesn't follow leaves the `webMvcFn` chain and `handler` partial (`TRACE_HANDED`).
- A router function built in a method whose signature names neither `RouterFunction` nor its builder (a static initialiser, say) isn't traced, and a bean returning it is unread.
- Also not modelled for annotated handlers: server-side `@HttpExchange`, a custom `RequestCondition` and Kotlin's `$suspendImpl`.

### Grammar, Kotlin and platform

- The Kotlin router DSL isn't read by the `webMvcFn` and `webFluxFn` grammars.
- The web application type set in code (`setWebApplicationType`, `SpringApplicationBuilder.web`), by an application-registered `WebApplicationType$Deducer`, or (Boot 4) a context type no `ApplicationContextFactory` creates, isn't modelled.
- Where `spring.main.web-application-type` declares a type whose classes aren't on the classpath, `@ConditionalOnWebApplication`'s own class checks aren't read: the outcome follows the type alone.
- Boot 4's `spring-boot-jackson2` compatibility module has a third set of names that isn't listed.
- Framework 6.2.0-M1 to M6 predate the return of the javax `@Named` qualifier but are read as 6.2.0, so they count as honouring it.
- Two auto-configurations with the same simple name in different packages are one intent for `autoconfigured(..)` and `notAutoconfigured(..)`.
