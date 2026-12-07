---
name: writing-assumptions
description: How to write, review and read assumptions in BjteProbe's query language, in the text DSL and the Java DSL side by side. Use when writing or reviewing an `assuming …` clause, an `assumptions <name> = …` configuration, a `with …, assumptions <name>` (or `assumptions [a, b]`) block, `autoconfigured(..)`/`notAutoconfigured(..)`, `profiles(..)`, `config closed` or `version(..)`; the Java `Assumptions.named(..)`, `ConfigAssumptions.*`, `Assumed.*`, `Query.assuming(..)` or `Settings.assumptions(..)` forms; a checker error such as DUPLICATE_ASSUMPTION, UNKNOWN_ASSUMPTION(S) or ASSUMPTION_ARGUMENTS, or a warning UNKNOWN_AUTOCONFIGURATION or UNUSED_ASSUMPTIONS; a result header naming `assumptions noTx = …` or a row labelled `assuming …`; or when deciding whether an UNKNOWN answer should get an assumption at all.
---

# Writing assumptions

An assumption is the query writer's stated premise about the deployment: something the scanned files can't show, such as which profiles are active, whether the runtime overrides the config files, which auto-configurations Boot applies, or which library version runs.
A fact that rests on one lists it, so the reader sees the premise next to the answer.

Assumptions never guess.
With none stated, an answer the deployment decides stays as the scan reads it, usually UNKNOWN with a `because` saying why.
An assumption decides it TRUE or FALSE only because you said so.

The source of truth is [docs/query-language.md](../../../docs/query-language.md) (`assuming`, assumption configurations and `autoconfigured`) and the code: `ConfigAssumptions` and `AssumptionDef` for the kinds, `Checker` for the diagnostics.
If this skill and the code disagree, the code wins: check it, then fix this file.
Every text example here and in [references/examples.md](references/examples.md) runs with `bprobe` on the fixture named.

## Before you add one

Read the row's `because` lines first.
An assumption fits only when the UNKNOWN comes from the deployment:

| `because` says… | Assumption that decides it |
|---|---|
| "the config files activate no profiles, so the runtime decides which are active" | `profiles("staging")` |
| "…is not set in the config files, so the runtime decides it" | `config closed` |
| "Which value of X wins depends on the active profiles" | `profiles(..)` |
| "AMBIGUOUS: 2 beans could be injected … depends on their conditions" (an `[AMBIGUOUS]` row: TRUE as a "may" branch, or UNKNOWN where the candidates differ) | `profiles(..)` / `config closed`, if the conditions read them |
| "no @EnableTransactionManagement, but Boot's TransactionAutoConfiguration enables it when there is a TransactionManager bean, which isn't read" | `autoconfigured("TransactionAutoConfiguration")` or `notAutoconfigured(..)` |
| `feature.new applies only if version("test-lib", "[2.0,)")` (with UNVERIFIED_VERSION) | `version("test-lib", "[2.0,3.0)")` |

Don't add one when:

- **It's a modelling gap.**
  "@Conditional is decided by the running application", "@ConditionalOnMissingBean is decided by the running application", "Spring keeps their advisors' registration order, which isn't read", "mode ASPECTJ: woven, not proxied, which isn't read": no assumption decides these.
  Report the gap or model it; an assumption here changes nothing and hides the question.
- **The application already decides it.**
  `@EnableTransactionManagement` on a configuration enables transactions whatever `notAutoconfigured("TransactionAutoConfiguration")` says, and the row carries no label for it.
- **You want a different classpath.**
  `version(..)` picks strategies for that version, but the classes stay the scanned ones (HYPOTHETICAL_VERSION warns).
  It doesn't stand in for scanning the other version.

## The kinds, text and Java side by side

Spring's assumptions live in domain `spring` (area `spring.environment`), so a statement using them, or a block switching on a configuration that holds them, sits inside `with domain spring`.
`version` is built in.

Each kind declares its **intent key** (`AssumptionDef.Intents`), one key per intent.
Two intents with one key are the same premise stated twice: nested, the nearest wins; together, it is DUPLICATE_ASSUMPTION.

| Text | Java | Means | Intent key |
|---|---|---|---|
| `profiles("prod", "eu")` | `ConfigAssumptions.profiles("prod", "eu")` | Exactly these profiles are active, whatever the files or the runtime say. At least one name. | `profiles` |
| `config closed` | `ConfigAssumptions.configClosed()` | The scanned config files are the whole configuration: a property they don't set is missing, and if they activate no profile, `default` is active. | `config closed` |
| `autoconfigured("X", ...)` | `ConfigAssumptions.autoconfigured("X", ...)` | Boot applies X in the deployment and its conditions hold, its nested configurations' included, so what it configures is in effect. | one per class: `autoconfiguration of X`, by X's simple name, whether written simple or binary |
| `notAutoconfigured("X", ...)` | `ConfigAssumptions.notAutoconfigured("X", ...)` | Boot doesn't apply X: absent from the deployment, excluded, or a condition fails. | the same keys as `autoconfigured` |
| `version("spring-boot", "3.2.0")`, `version("spring-boot", "[3.0,4.0)")` | `Assumed.version(SpringComponents.SPRING_BOOT, "3.2.0")` | The component runs at that version or range: strategies are chosen for it. | `version <component>` |

- Arguments are literals (strings), known before anything runs.
- `X` is the auto-configuration's simple name (`TransactionAutoConfiguration`) or binary name (`org.springframework.boot.autoconfigure.transaction.TransactionAutoConfiguration`).
  Not blank, no leading or trailing spaces, each class named once, by one of its names.
  `autoconfigured("A", "B")` is two intents, `autoconfigured("A")` and `autoconfigured("B")`; a row that rests on one is labelled with that one only.
- A name that no registration file on the scan's classpath lists (by that binary name, or a class of that simple name) is the warning UNKNOWN_AUTOCONFIGURATION, with "did you mean" when one is close.
  It still holds, as a premise about the deployment: on boot-4.2's fixture, which has no `spring-boot-transaction`, `TransactionAutoConfiguration` warns and still decides the probe.
- Components for `version`: `jackson2`, `jackson3`, `reactor-core`, `servlet-api`, `spring-boot`, `spring-framework`, `spring-security`.
  Java constants are in `SpringComponents`.
- In Java, use the typed shortcuts.
  `Assumed.call("autoconfigured", "X")` also builds the node, but javac can't check the name: that is the escape hatch for test schemas, not for spring code.
- A row may also carry assumptions its query never stated: a strategy's requirement the scan couldn't confirm, such as `version("test-lib", "[2.0,)")`, or `present("…")`/`absent("…")`, which no query can write (see Reading results).

### What reads which

Assumptions act through the functions (and `flow`) that read the statement's assumptions, and one attribute, an `Ignore` step's `request`; a relation's rows change only under `version(..)`.

- `profiles` / `config closed`: `enabled(b)`, `holds(c)`, `effective(p)`, `propertyValue(..)`, `resolve(..)`, `evaluate(..)`, `resolvePlaceholders(..)`, and what rests on enabled beans: `targets(c)`, `proxied(c)`, `advice(c)`, `m.callers`, and an `Ignore` step's `i.request` (below).
  Anything else that reads `enabled(b)` under the hood (`autoconfigured` / `notAutoconfigured` too) reaches `i.request` the same way.

**A conditional `Ignore` step reads the assumptions.**
`i.request` on an `Ignore` step is what `WebSecurity.ignoring()` takes as a whole, every customizer's ignores together, and each customizer is read as `enabled(b)` reads its bean, under the statement's `assuming` and every `with` configuration in force.
A customizer that surely runs (no condition, or `enabled` TRUE) is sure; one that surely doesn't (`enabled` FALSE) contributes nothing; one that may run (`enabled` UNKNOWN) is in the upper reading only.
So a raw read of the steps, with no `enabled(b)`, gives the right answer.
The fixture's `findings` source set (`fixtures/boot-4.2/src/findings`) has `@Bean @Profile("dev") WebSecurityCustomizer loneIgnore() { return web -> web.ignoring().requestMatchers("/lone-ignored/**"); }` and other conditional customizers.
The Java DSL has no `import def`, so the Java defines `webRoots()` itself, as `security-endpoints.query` does, and the text is what it prints:

```
with domain spring {
    def webRoots() =
        from trace w
        where w.grammar == "httpSecurity" and w.outcome == "ROOT" and w.state == "WEB"
        select w

    def rawAll(r: RequestPattern) =
        exists webRoots() w, trace i
        where i.grammar == "httpSecurity" and i.root == w.root and i.kind == "Ignore" and covers(i.request, r)

    from handler h
    select h.method, rawAll(h.request)
    assuming profiles("prod")
}
```
```java
Def0<TraceStep<SecurityEffect>> webRoots = Def0.def("webRoots", () -> {
    var w = GrammarFacts.TRACE.of(HttpSecurityGrammar.GRAMMAR).as("w");
    return from(w).where(w.get(TraceStep.OUTCOME).eq("ROOT").and(w.get(TraceStep.STATE).eq("WEB"))).select(w);
});
Exists1<RequestPattern> rawAll = Def.exists("rawAll", param("r", RequestPattern.TYPE), r -> {
    var w = webRoots.call().as("w");
    var i = GrammarFacts.TRACE.of(HttpSecurityGrammar.GRAMMAR).as("i");
    return from(w, i).where(i.get(TraceStep.ROOT).eq(w.get(TraceStep.ROOT)).and(i.get(TraceStep.KIND).eq("Ignore"))
            .and(WebFunctions.COVERS.call(i.get(MatcherRequests.REQUEST), r)));
});
Var<Handler> h = Handlers.HANDLER.as("h");
Query<?> q = from(h).select(h.get(Handler.METHOD), rawAll.call(h.get(Handler.REQUEST))).assuming(profiles("prod"));
// q.toText() prints the text above; or build it inside Settings.inheritAndOverride().assumptions(Assumptions.named("prod", profiles("prod"))).call(..)
```

| Endpoint (boot-4.2, `findings`) | no assumption | `profiles("dev")` | `profiles("prod")` |
|---|---|---|---|
| `LoneConditionalController#ignored()`: `loneIgnore` alone takes it | UNKNOWN | TRUE | FALSE |
| `TogetherIgnoredController#status()`: two `@Profile("dev")` customizers, GET and HEAD, take it only together (`fixture.findings.ignoredtogether`) | UNKNOWN | TRUE | FALSE |
| `MaybeIgnoredController#status()`: GET ignored for sure, HEAD under `@Profile("dev")` (`fixture.findings.ignoredmaybe`) | UNKNOWN | TRUE | FALSE |

The UNKNOWN rows say "the answer differs between the values it may be".
`ignoredAll`/`ignoredSome` in `security-endpoints.query` are this raw read (they don't bind `w.method.customizerBean b` or ask `enabled(b)`), so they give the same answers, except that under `profiles("prod")` they give `UNKNOWN` (not `FALSE`) wherever another customizer bean's object can't be read and may run the same code.
A chain's `Match` and `SecurityMatcher` steps don't read the assumptions: ask `enabled(b)` of the chain's bean (`chainOf(c.method) b`).
The raw read's row carries no `assuming` label (an attribute's value has none); read the premise from the statement and the header.
- `autoconfigured` / `notAutoconfigured`:
  - `proxied(c)` and `advice(c)` for transactions, only where no enabled configuration has `@EnableTransactionManagement`.
    With neither stated, they stay as the scan reads them: UNKNOWN where the scan has `TransactionAutoConfiguration`, FALSE where the whole classpath has none (boot-4.2's fixture has no `spring-boot-transaction`);
  - `enabled(b)` of a bean of one of the application's own registered auto-configurations: `notAutoconfigured` makes the class's bean and its `@Bean` methods FALSE, while `autoconfigured` makes the class's own bean TRUE and leaves its `@Bean` methods to their conditions;
  - `@ConditionalOnClass` (in `enabled(b)`, `holds(c)`): TRUE where every class it names is assumed applied.
    A simple name matches only a class the scan has, so on a scan without the class write the binary name.
- `version`: which strategies run, so which relation rows exist, plus the `NO_BODY` checks.

## Where an assumption goes

**On one statement**, at its end, as a comma list (`configBeans()` is the definition in `spring/src/test/resources/queries/examples.query`, which the Java defines too):

```
with domain spring {
    def configBeans() =
        from bean b
        where b.declaredBy.package == "fixture.config"
        select b

    from configBeans() b
    where enabled(b)
    select b.name
    assuming profiles("legacy"), config closed
}
```
```java
Def0<Bean> configBeans = Def0.def("configBeans", () -> {
    Var<Bean> b = BEAN.as("b");
    return from(b).where(b.get(Bean.DECLARED_BY).get(CodeTypes.PACKAGE).eq("fixture.config")).select(b);
});
Var<Bean> b = configBeans.call().as("b");
Query<Row1<String>> q = from(b).where(enabled(b)).select(b.get(Bean.NAME))
        .assuming(profiles("legacy"), configClosed());          // static imports from ConfigAssumptions
// q.toText() prints the text above.
```

Only a top-level statement takes `assuming`.
In a subquery it is ASSUMING_NOT_TOP_LEVEL and in a definition ASSUMING_IN_DEFINITION.
A definition runs under the assumptions of the statement that calls it.

**As a named configuration**, declared once and switched on for a block:

```
assumptions noTx = notAutoconfigured("TransactionAutoConfiguration")

with domain spring, assumptions noTx {
    from method m, m.calls c
    where m == probe.Caller#run(..)
    select c.target.name, proxied(c), advice(c)
}
```
```java
static final Assumptions NO_TX = Assumptions.named("noTx", ConfigAssumptions.notAutoconfigured("TransactionAutoConfiguration"));

// m = CodeFacts.METHOD.as("m"), c = m.get(CodeTypes.CALLS).as("c")
Query<?> q = Settings.inheritAndOverride().assumptions(NO_TX).call(() -> from(m, c)
        .where(m.subtypeOf(TypeRef.named("probe.Caller").method("run")))
        .select(c.get(CodeTypes.CALL_TARGET).get(CodeTypes.METHOD_NAME), Proxies.PROXIED.call(c), Proxies.ADVICE.call(c)));
// q.toText() prints exactly the text above: the declaration, then the with block.
```

A configuration may hold several assumptions: `assumptions prod = profiles("prod"), config closed`.

## Configuration rules

1. **Visible after its declaration**, document-wide, as a definition is, even when declared inside another block.
   A block before the declaration gets UNKNOWN_ASSUMPTIONS.
2. **Checked where `with` switches it on**, with that block's domains.
   So the declaration may sit outside `with domain spring`, and errors point at the declaration.
   A configuration nobody switches on is never checked, and is the warning UNUSED_ASSUMPTIONS at its declaration.
3. **The nearest wins, per intent.**
   A nested block's configuration, or a statement's own `assuming`, replaces an intent with the same key.
   Intents with other keys add up.
   The keys are in the table above.
4. **Auto-configurations are keyed one per class**, its simple and binary names one key.
   So a block's `notAutoconfigured("TransactionAutoConfiguration")` is replaced by a statement's `autoconfigured("TransactionAutoConfiguration")`, by `autoconfigured("TransactionAutoConfiguration", "DataSourceAutoConfiguration")`, and by `autoconfigured("<its binary name>")`; `notAutoconfigured("DataSourceAutoConfiguration")` adds to it.
   A block's `notAutoconfigured("TransactionAutoConfiguration", "DataSourceAutoConfiguration")` under a statement's `autoconfigured("TransactionAutoConfiguration")` still holds for `DataSourceAutoConfiguration`.
5. **Within one statement or one configuration, one intent is stated once**: `notAutoconfigured("X"), autoconfigured("X", "Y")` is DUPLICATE_ASSUMPTION (`autoconfiguration of X is assumed twice`), and `autoconfigured("X", "<X's binary name>")` is ASSUMPTION_ARGUMENTS.
   So a class can't be assumed both ways at once.
6. **Lists read in turn**: `with assumptions [a, b] { … }` means `with assumptions a { with assumptions b { … } }`, so `b` wins a shared key.
   Nested Java `Settings.assumptions(..)` calls write one such list, outer first.
7. **Java**: build the query inside `call(..)`/`run(..)`.
   A statement reads the settings when it is built, not when it runs.
   Two different configurations with one name throw `IllegalArgumentException` ("Two assumption configurations are named noTx"), and so does `Assumptions.named("x")` with no assumptions.

## Checker diagnostics

| Code | When | Message (as the checker writes it) |
|---|---|---|
| `UNKNOWN_ASSUMPTION` | no such assumption, or its domain isn't in scope where checked | `There is no assumption named notAutoconfigured here: notAutoconfigured is in domain spring (spring.environment): add 'with domain spring'` |
| `ASSUMPTION_ARGUMENTS` | wrong arity, a non-literal, or the assumption rejects them | `autoconfigured needs at least one String` · `Each auto-configuration is named once, by its simple or its binary name` · `An auto-configuration is named by its class's simple or binary name, with no spaces` · `An assumption's arguments are literals, known before anything runs` · `There is no component spring-bot; the components are [...]` · `version takes a component and a version or range: version("spring-boot", "3.2")` |
| `TYPE_MISMATCH` | a non-string argument | `autoconfigured takes String arguments, not Int` |
| `DUPLICATE_ASSUMPTION` | two intents with one key in one statement or one configuration | `autoconfiguration of TransactionAutoConfiguration is assumed twice` · `profiles is assumed twice` |
| `ASSUMING_NOT_TOP_LEVEL` | `assuming` in a subquery | `'assuming' applies to a whole statement; move it to the end of the outer query` |
| `ASSUMING_IN_DEFINITION` | `assuming` in a definition body | `A definition can't assume anything; write 'assuming' on the statement that calls it` |
| `UNKNOWN_ASSUMPTIONS` | `with assumptions x` before or without a declaration | `There is no assumption configuration named noTx; declare one before the block: assumptions noTx = ...` (or `; the configurations are a, b`) |
| `DUPLICATE_ASSUMPTIONS` | a configuration name declared twice | `The assumption configuration noTx is already declared` |
| `SETTING_VALUE` | `assumptions "noTx"` or `["noTx"]`: a value that isn't names | `assumptions names assumption configurations, one or a list: assumptions noTx, or assumptions [noTx, prod]` |
| `DUPLICATE_SETTING` | `assumptions` twice in one `with` | `assumptions is set twice in one 'with'` (write a list) |
| `EXPECTED_CLOSED` / `EXPECTED_ASSUMPTION` | parse: `config` alone, or a bare name | `Expected 'closed' after 'config', found …` · for `assuming closed`: `An assumption is a call, such as closed(...), or 'config closed'` |

Checker warnings (the statement still runs):

| Code | When | Message |
|---|---|---|
| `UNKNOWN_AUTOCONFIGURATION` | a name no registration file on the scan's classpath lists; once per declaration, however often it is switched on | `No auto-configuration on the scan's classpath is named TransactionAutoConfig; did you mean TransactionAutoConfiguration?` · `No auto-configuration on the scan's classpath is named Nothing; the assumption still stands for the deployment, which may add it, but check the name` |
| `UNUSED_ASSUMPTIONS` | a configuration no `with` switches on | `The assumption configuration bad is declared but no 'with' switches it on, so it is never checked or used: with assumptions bad { ... }` |

Warnings at run time: `HYPOTHETICAL_VERSION` (the assumed version contradicts the scanned one), and `UNVERIFIED_VERSION` (info: rows rest on a version requirement the scan can't confirm).

## Reading results

- A row's label follows its values: `  [UNKNOWN]` when the row may not hold, `  [partial]`, then `  assuming …`.
  On an `exists` result the label is on its `--` line.
- **A row lists only the assumptions its truth relied on**, not every one stated.
  A row the files or a written default settled lists nothing.
  `"stagingBanner"  assuming profiles("staging")` next to `"auditConfig"` shows that only the first rests on the profile.
- `because … as assumed` in the evidence marks a value an auto-configuration assumption settled.
- A select drops FALSE rows, so an assumption can remove rows.
  `stagingBanner` is missing under `config closed` because `default` is the only active profile.
- **The result's header names the premise.**
  The statement's text prints its own `assuming`.
  The `--` line names each configuration in force and what of it still holds, after the settings: `-- 1 row, complete, under scope App, assumptions noTx = notAutoconfigured("TransactionAutoConfiguration"): …`, `; ` between two.
  A configuration the statement's own `assuming` (or a nearer configuration) wholly replaced isn't listed; one partly replaced lists what's left, one intent each (`assumptions neither = notAutoconfigured("DataSourceAutoConfiguration")`).
  Java reads the same from `Result.configurations()`.
- A row such as `"new"  [UNKNOWN]  assuming version("test-lib", "[2.0,)")`, whose query stated no version, comes from a strategy that applies only in that range, which the scan can't confirm.
  State `version(..)` to decide it.
- **Some rows carry no label**: a row keeps its own shape, and the header carries the premise.
  `proxied(c)` settled by an auto-configuration assumption carries none (the label comes from `advice(c)` when it is TRUE).
  The FALSE that `notAutoconfigured` gives `proxied(c)`/`advice(c)` carries none ("no advisor applies").
  `targets(c)` and `m.callers` narrowed by `profiles(..)` carry none, nor does `covers(i.request, r)` on an `Ignore` step.
  Read the premise from the header, which always names it.

## Common mistakes

- **Misspelt class name**: `notAutoconfigured("TransactionAutoConfig")` names nothing, so the answer stays as the scan reads it, and the checker warns UNKNOWN_AUTOCONFIGURATION with "did you mean TransactionAutoConfiguration?".
  Read the warnings; don't silence one by switching generations.
- **Ignoring UNKNOWN_AUTOCONFIGURATION on a scan that lacks the class**: on boot-4.2's fixture the right name warns too, because the classpath has no such auto-configuration.
  The assumption still decides; the warning says the scan can't confirm the name.
- **Declaring a configuration and forgetting `with assumptions name`**: UNUSED_ASSUMPTIONS.
  Nothing in it is checked or applied.
- **Naming a class on both sides** to "cover both cases": DUPLICATE_ASSUMPTION in one statement.
  Run the statement twice, once under each assumption.
- **Expecting an assumption to change what the application decides**: with `@EnableTransactionManagement` on a configuration, `notAutoconfigured("TransactionAutoConfiguration")` changes nothing, and the row has no label.
  A property the files set unconditionally stays what they set under `config closed`.
  (`profiles(..)` is different: it replaces the profiles the files activate.)
- **Expecting one to decide a modelling gap** (`@Conditional`, `@ConditionalOnMissingBean`): still UNKNOWN.
- **Simple name in `@ConditionalOnClass` on a scan without the class**: on the transaction probe compiled against boot-4.2's libraries (`TxProbeConfig#onTx`; see [references/examples.md](references/examples.md), sections 1 and 3), `autoconfigured("TransactionAutoConfiguration")` leaves `onTx` UNKNOWN, and the binary name makes it TRUE.
- **Switching a spring configuration on without `with domain spring`** in that block: UNKNOWN_ASSUMPTION at the declaration.
- **`profiles()` to mean "no profile"**: it needs a name.
  `config closed` makes `default` active when the files activate none.
- **Java: building the query outside `Settings…call(..)`**: the configuration isn't switched on.
- **Expecting an UNKNOWN on boot-4.2 with nothing stated**: its fixture's complete classpath has no `TransactionAutoConfiguration`, so the probe's `advice(c)` is FALSE.
  That is right: the complete classpath decides it.
  State `autoconfigured(..)` to ask about a deployment that adds the class.
- **Treating an assumption as a default**: never write one to make a golden "look settled".
  The UNKNOWN with its `because` is the honest answer when nobody has stated the premise.

## Worked examples

[references/examples.md](references/examples.md) has the real rows, each from a `bprobe` run on the scan it names: the transaction probe under each assumption and generation, nearest-wins and lists, auto-configuration beans and `@ConditionalOnClass`, the main fixture's `@EnableTransactionManagement`, profiles and `config closed`, and versions.
