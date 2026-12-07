# Worked examples

Every result here comes from a `bprobe` run on the scan it names: a fixture's `.classpath` file (`fixtures/boot-2.7`, `boot-3.5`, `boot-4.2`; see `docs/writing-queries.md` for how to make one), or the transaction probe below.
`because` lines are shortened with `…` where they are long, and left out where they add nothing.
Rows are from boot-3.5 unless marked.

## 1. Transactions with no `@EnableTransactionManagement`

The probe is five small classes compiled against a fixture's main libraries (the same classes `AutoconfiguredTest.probe` builds): a `@Service Svc` with a `@Transactional public void save()`, a `@Component Caller` whose `run()` calls `svc.save()` through a field, a `TxProbeConfig` with `@Bean @ConditionalOnClass(name = "<TransactionAutoConfiguration's binary name>") Object onTx()`, an application auto-configuration `probeauto.ProbeAutoConfiguration` declaring `@Bean Object probeBean()` (registered in both `META-INF/spring.factories` and `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`), and a `@SpringBootApplication ProbeApplication`.
To scan it, compile them with `javac -parameters -g --release 17` against the `lib=` jars of the fixture's `.classpath` file, and write a `.classpath` file with the probe's `classes=` and `resources=` and the same `lib=` lines.

Nothing has `@EnableTransactionManagement`, so only Boot's `TransactionAutoConfiguration` could enable transactions, and only if the deployment applies it with a `TransactionManager` bean.

```
from method m, m.calls c where m == probe.Caller#run(..) select c.target.name, proxied(c), advice(c)
```

| Stated | boot-3.5 | boot-4.2 |
|---|---|---|
| nothing | `"save" \| UNKNOWN \| [@Transactional REQUIRED]  [UNKNOWN]` | `"save" \| FALSE \| []` |
| `with domain spring, assumptions noTx` | `"save" \| FALSE \| []` | `"save" \| FALSE \| []` |
| `… assuming autoconfigured("TransactionAutoConfiguration")` | `"save" \| TRUE \| [@Transactional REQUIRED]  assuming autoconfigured("TransactionAutoConfiguration")` | same as 3.5 |

The columns are `c.target.name`, `proxied(c)` and `advice(c)`.
With nothing stated, the call may go through a proxy (`UNKNOWN`) and the advice it would get is `[@Transactional REQUIRED]`, so the row is `[UNKNOWN]`.
boot-4.2's fixture has no `spring-boot-transaction` jar, so with nothing stated the scan finds no `TransactionAutoConfiguration` and answers FALSE, which is right: the complete classpath decides it.
`autoconfigured(..)` still makes it TRUE there, because the deployment may ship the class; on 4.2 the checker also warns UNKNOWN_AUTOCONFIGURATION for the name, since the scan's classpath has no such auto-configuration:

```
q.query:1:132: warning UNKNOWN_AUTOCONFIGURATION: No auto-configuration on the scan's classpath is named TransactionAutoConfiguration; the assumption still stands for the deployment, which may add it, but check the name
```

No assumption (UNKNOWN, with the reason):

```
from method m, m.calls c
where m == probe.Caller#run(..)
select c.target.name, proxied(c), advice(c)
-- 1 row, complete, under scope App: c.target.name | proxied(c) | advice(c)
"save" | UNKNOWN | [@Transactional REQUIRED]  [UNKNOWN]
    because bean svc (Svc) is proxied (@Transactional REQUIRED on its methods), a CGLIB proxy @ p.Caller#run:7
    because AopAutoConfiguration's ClassProxyingConfiguration … forces the auto-proxy creator to proxy classes … @ …
    because no @EnableTransactionManagement, but Boot's TransactionAutoConfiguration enables it when there is a TransactionManager bean, which isn't read @ o.s.t.a.ProxyTransactionManagementConfiguration#transactionAdvisor
```

A configuration switched on for the block (text, then the Java that prints the same text):

```
assumptions noTx = notAutoconfigured("TransactionAutoConfiguration")

with domain spring, assumptions noTx {
    from method m, m.calls c
    where m == probe.Caller#run(..)
    select c.target.name, proxied(c), advice(c)
}
```
```java
Assumptions noTx = Assumptions.named("noTx", ConfigAssumptions.notAutoconfigured("TransactionAutoConfiguration"));
Var<MethodRef> m = CodeFacts.METHOD.as("m");
Var<CallSite> c = m.get(CodeTypes.CALLS).as("c");
Query<?> java = Settings.inheritAndOverride().assumptions(noTx).call(() -> from(m, c)
        .where(m.subtypeOf(TypeRef.named("probe.Caller").method("run")))
        .select(c.get(CodeTypes.CALL_TARGET).get(CodeTypes.METHOD_NAME), Proxies.PROXIED.call(c), Proxies.ADVICE.call(c)));
// AutoconfiguredTest asserts java.document() equals the parsed text, and that both render alike.
```

Its result.
The `--` line names the configuration and what it holds.
The FALSE row carries no label: the header is where the premise shows.

```
from method m, m.calls c
where m == probe.Caller#run(..)
select c.target.name, proxied(c), advice(c)
-- 1 row, complete, under scope App, assumptions noTx = notAutoconfigured("TransactionAutoConfiguration"): c.target.name | proxied(c) | advice(c)
"save" | FALSE | []
    because no advisor applies to any method of Svc, so Spring doesn't proxy bean svc (Svc) @ p.Caller#run:7
```

The statement's own assumption, which is printed in the statement's text and on the row (the `--` line names only configurations, so it doesn't repeat it):

```
from method m, m.calls c
where m == probe.Caller#run(..)
select c.target.name, proxied(c), advice(c)
assuming autoconfigured("TransactionAutoConfiguration")
-- 1 row, complete, under scope App: c.target.name | proxied(c) | advice(c)
"save" | TRUE | [@Transactional REQUIRED]  assuming autoconfigured("TransactionAutoConfiguration")
    because bean svc (Svc) is proxied (@Transactional REQUIRED on its methods), a CGLIB proxy @ p.Caller#run:7
    because AopAutoConfiguration's ClassProxyingConfiguration … @ …
    because no @EnableTransactionManagement; Boot's TransactionAutoConfiguration is applied, as assumed, its nested configuration's TransactionManager condition included, and enables it @ o.s.t.a.ProxyTransactionManagementConfiguration#transactionAdvisor
```

In Java the statement's own assumption is `.assuming(ConfigAssumptions.autoconfigured("TransactionAutoConfiguration"))` on the built query.
Inside `Settings…assumptions(noTx).call(..)` it prints as the last line of the statement in the `with domain spring, assumptions noTx { … }` block.

## 2. The nearest wins, keys, lists and nesting

The same probe query `Q` (above), with the declarations `assumptions noTx = notAutoconfigured("TransactionAutoConfiguration")`, `assumptions txOn = autoconfigured("TransactionAutoConfiguration")` and `assumptions neither = notAutoconfigured("TransactionAutoConfiguration", "DataSourceAutoConfiguration")`.
boot-3.5 rows.
On boot-4.2, every row this table gives as UNKNOWN is `"save" | FALSE | []` instead.

| Written | Row | Why |
|---|---|---|
| `with domain spring, assumptions noTx { Q assuming autoconfigured("TransactionAutoConfiguration") }` | `"save" \| TRUE \| [@Transactional REQUIRED]  assuming autoconfigured("TransactionAutoConfiguration")`; header lists no configuration (`noTx` wholly replaced) | same key: the statement's own wins |
| `with domain spring, assumptions noTx { Q assuming notAutoconfigured("DataSourceAutoConfiguration") }` | `"save" \| FALSE \| []`; header `assumptions noTx = notAutoconfigured("TransactionAutoConfiguration")` | another key: both hold |
| `with domain spring, assumptions [noTx, txOn] { Q }` | `"save" \| TRUE \| [@Transactional REQUIRED]  assuming autoconfigured("TransactionAutoConfiguration")`; header `assumptions txOn = autoconfigured("TransactionAutoConfiguration")` | a list reads in turn: `txOn` last |
| `with domain spring, assumptions [txOn, noTx] { Q }` | `"save" \| FALSE \| []`; header `assumptions noTx = …` | `noTx` last |
| `with domain spring, assumptions noTx { with assumptions txOn { Q } }` | TRUE, as `[noTx, txOn]` | the inner block wins |
| `with domain spring, assumptions noTx { Q assuming autoconfigured("TransactionAutoConfiguration", "DataSourceAutoConfiguration") }` | `"save" \| TRUE \| [@Transactional REQUIRED]  assuming autoconfigured("TransactionAutoConfiguration")` | one key per class: the statement's own wins for TransactionAutoConfiguration; the label names only the intent the row rests on |
| `with domain spring, assumptions noTx { Q assuming autoconfigured("org.springframework.boot.autoconfigure.transaction.TransactionAutoConfiguration") }` | `"save" \| TRUE \| [@Transactional REQUIRED]  assuming autoconfigured("org.springframework.boot.autoconfigure.transaction.TransactionAutoConfiguration")` | simple and binary names are one key |
| `with domain spring, assumptions neither { Q assuming autoconfigured("TransactionAutoConfiguration") }` | `"save" \| TRUE \| …`; header `assumptions neither = notAutoconfigured("DataSourceAutoConfiguration")` | only the class the statement names is replaced |
| `with domain spring { Q assuming notAutoconfigured("TransactionAutoConfiguration"), autoconfigured("TransactionAutoConfiguration", "DataSourceAutoConfiguration") }` | error `DUPLICATE_ASSUMPTION: autoconfiguration of TransactionAutoConfiguration is assumed twice` | one intent, stated twice in one statement |
| `with domain spring { Q assuming notAutoconfigured("TransactionAutoConfig") }` | UNKNOWN as with nothing stated, with warning `UNKNOWN_AUTOCONFIGURATION: No auto-configuration on the scan's classpath is named TransactionAutoConfig; did you mean TransactionAutoConfiguration?` (4.2: no "did you mean", the scan has no such class) | misspelt: names nothing |
| `with domain spring { Q assuming notAutoconfigured("org.springframework.boot.autoconfigure.transaction.TransactionAutoConfiguration") }` | `"save" \| FALSE \| []` | the binary name names it too |

On boot-4.2 the scan's classpath has neither `TransactionAutoConfiguration` nor `DataSourceAutoConfiguration`, so every name an assumption here gives warns `UNKNOWN_AUTOCONFIGURATION: No auto-configuration on the scan's classpath is named <the name as written>; the assumption still stands for the deployment, which may add it, but check the name`.
That is `TransactionAutoConfiguration`, `DataSourceAutoConfiguration`, boot-3.5's binary name `org.springframework.boot.autoconfigure.transaction.TransactionAutoConfiguration` and the misspelt `TransactionAutoConfig` alike.
It warns once per name, at each declaration a `with` switches on and at the statement's own `assuming`; a declaration no `with` switches on isn't checked.
The warnings change no row: the rows are the table's, with boot-4.2's FALSE for its UNKNOWN.
On boot-3.5 only the misspelt name warns.
With the declaration `noTx` and the statement's own `assuming autoconfigured("TransactionAutoConfiguration", "DataSourceAutoConfiguration")` (the sixth row), boot-4.2 gives:

```
q.query:1:20: warning UNKNOWN_AUTOCONFIGURATION: No auto-configuration on the scan's classpath is named TransactionAutoConfiguration; the assumption still stands for the deployment, which may add it, but check the name
q.query:2:150: warning UNKNOWN_AUTOCONFIGURATION: No auto-configuration on the scan's classpath is named TransactionAutoConfiguration; the assumption still stands for the deployment, which may add it, but check the name
q.query:2:150: warning UNKNOWN_AUTOCONFIGURATION: No auto-configuration on the scan's classpath is named DataSourceAutoConfiguration; the assumption still stands for the deployment, which may add it, but check the name
```

Java nesting writes one list, outer first (asserted by `AutoconfiguredTest`):

```java
Assumptions noDataSource = Assumptions.named("noDataSource", ConfigAssumptions.notAutoconfigured("DataSourceAutoConfiguration"));
Query<?> nested = Settings.inheritAndOverride().assumptions(noTx).call(() ->
        Settings.inheritAndOverride().assumptions(noDataSource).call(() -> from(m, c)./* … */select(/* … */)));
// nested.toText() contains: with domain spring, assumptions [noTx, noDataSource] {
```

The same in text.
The list keeps the order the blocks switched the configurations on, and so does the header:

```
assumptions noTx = notAutoconfigured("TransactionAutoConfiguration")
assumptions noDataSource = notAutoconfigured("DataSourceAutoConfiguration")
with domain spring, assumptions [noTx, noDataSource] { Q }

-- 1 row, complete, under scope App, assumptions noTx = notAutoconfigured("TransactionAutoConfiguration"); assumptions noDataSource = notAutoconfigured("DataSourceAutoConfiguration"): c.target.name | proxied(c) | advice(c)
"save" | FALSE | []
```

## 3. Beans: an application's auto-configuration, and `@ConditionalOnClass`

On the probe, `from bean b where b.name == "probeBean" or b.name == "onTx" select b.name, enabled(b) orderedBy b.name`:

| Stated | Rows |
|---|---|
| nothing | `"onTx" \| UNKNOWN`, `"probeBean" \| TRUE` |
| `assuming notAutoconfigured("ProbeAutoConfiguration")` | `"onTx" \| UNKNOWN`, `"probeBean" \| FALSE  assuming notAutoconfigured("ProbeAutoConfiguration")` |
| `assuming autoconfigured("<tx binary name>", "probeauto.ProbeAutoConfiguration")` | `"onTx" \| TRUE  assuming autoconfigured("<tx binary name>")`, `"probeBean" \| TRUE` |
| `assuming autoconfigured("TransactionAutoConfiguration")` | 3.5: `"onTx" \| TRUE  assuming autoconfigured("TransactionAutoConfiguration")`; 4.2: `"onTx" \| UNKNOWN` (a simple name matches only a class the scan has); `"probeBean" \| TRUE` |

`<tx binary name>` is `org.springframework.boot.autoconfigure.transaction.TransactionAutoConfiguration` on boot-3.5 and `org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration` on boot-4.2.

With the auto-configuration class's own bean too (`… or b.class.package == "probeauto" select b.name, b.kind, enabled(b) orderedBy b.name`):

```
-- assuming notAutoconfigured("ProbeAutoConfiguration")
"onTx" | "BEAN_METHOD" | UNKNOWN
    because @ConditionalOnClass is decided by the running application @ p.TxProbeConfig#onTx
"probeBean" | "BEAN_METHOD" | FALSE  assuming notAutoconfigured("ProbeAutoConfiguration")
    because Boot doesn't apply the auto-configuration ProbeAutoConfiguration, as assumed, so it registers no bean @ p.ProbeAutoConfiguration#probeBean
"probeauto.ProbeAutoConfiguration" | "AUTO_CONFIGURATION" | FALSE  assuming notAutoconfigured("ProbeAutoConfiguration")
    because Boot doesn't apply the auto-configuration ProbeAutoConfiguration, as assumed, so it registers no bean @ p.ProbeAutoConfiguration

-- assuming autoconfigured("ProbeAutoConfiguration"): the class's own bean is TRUE; probeBean keeps its own (no) conditions
"onTx" | "BEAN_METHOD" | UNKNOWN
    because @ConditionalOnClass is decided by the running application @ p.TxProbeConfig#onTx
"probeBean" | "BEAN_METHOD" | TRUE
"probeauto.ProbeAutoConfiguration" | "AUTO_CONFIGURATION" | TRUE  assuming autoconfigured("ProbeAutoConfiguration")
    because Boot applies the auto-configuration ProbeAutoConfiguration, as assumed, so its conditions held @ p.ProbeAutoConfiguration

-- assuming autoconfigured("TransactionAutoConfiguration")  (boot-3.5)
"onTx" | TRUE  assuming autoconfigured("TransactionAutoConfiguration")
    because @ConditionalOnClass names org.springframework.boot.autoconfigure.transaction.TransactionAutoConfiguration, auto-configurations Boot applies, as assumed @ p.TxProbeConfig#onTx

-- assuming autoconfigured("org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration", "probeauto.ProbeAutoConfiguration")  (boot-4.2)
"onTx" | TRUE  assuming autoconfigured("org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration")
```

## 4. The main fixture: `@EnableTransactionManagement` decides it

`fixture.proxies.ProxyConfig` has `@EnableTransactionManagement`, so transactions are on whatever is assumed about `TransactionAutoConfiguration`.
`from method m, m.calls c where m == fixture.proxies.OrderService#place(..) select c.target, proxied(c), advice(c)` gives the same three rows on boot-2.7, boot-3.5 and boot-4.2, with nothing stated, under `with … assumptions noTx`, and with `assuming autoconfigured("TransactionAutoConfiguration")`.
None of them has an `assuming` label; under `noTx` the header still names it (`assumptions noTx = notAutoconfigured("TransactionAutoConfiguration")`):

```
fixture.proxies.AuditPort#record(java.lang.String) | TRUE | []
fixture.proxies.PaymentService#charge(fixture.proxies.Order) | TRUE | [@Transactional REQUIRED]
    because bean paymentService (PaymentService) is proxied (@Transactional REQUIRED on its methods), a CGLIB proxy @ …
    because AopAutoConfiguration's ClassProxyingConfiguration … @ …
    because @EnableTransactionManagement on ProxyConfig: BeanFactoryTransactionAttributeSourceAdvisor, ordered by @EnableTransactionManagement's order; … @ o.s.t.a.ProxyTransactionManagementConfiguration#transactionAdvisor
fixture.proxies.OrderService#validate(fixture.proxies.Order) | FALSE | []
```

An assumption about something the application already decides changes nothing and shows nowhere in the rows, only in the header or the statement's text.

## 5. Profiles and `config closed`

From `spring/src/test/resources/queries/examples.query`, `from configBeans() b where enabled(b) select b.name`:

```
-- nothing stated: 10 rows, including
"stagingBanner"  [UNKNOWN]
    because @Profile("staging & !legacy"): the config files activate no profiles, so the runtime decides which are active @ f.c.StagingOnlyConfig#stagingBanner
"cloudOnlyService"  [UNKNOWN]
    because @Conditional is decided by the running application @ f.c.CloudOnlyService

-- assuming config closed: 8 rows; stagingBanner and stagingOnlyConfig are gone (only "default" is active),
-- cloudOnlyService is still [UNKNOWN] (a modelling gap no assumption decides)

-- assuming profiles("staging"): 10 rows, including
"auditConfig"
"stagingBanner"  assuming profiles("staging")
    because @Profile("staging & !legacy") matches active profiles [staging] @ f.c.StagingOnlyConfig#stagingBanner
```

From `environment.query`:

```
from boot() c
select propertyValue("fixture.users-endpoint"), propertyValue("fixture.feature"), propertyValue("fixture.audit.enabled")
-- 1 row, complete: …
"http://users-service/users" | "off" | UNKNOWN  [UNKNOWN]
    because fixture.users-endpoint reads fixture.users-url, which is set by a profile-specific document, and the runtime decides which profiles are active @ build/resources/main!/application.yml:12
    because fixture.audit.enabled is not set in the config files, so the runtime decides it @ -

from boot() c
select propertyValue("fixture.users-endpoint"), propertyValue("fixture.feature")
assuming profiles("staging")
-- 1 row, complete: …
"http://users-service.staging/users" | "off"  assuming profiles("staging")

from boot() c
select propertyValue("fixture.audit.enabled")
assuming config closed
-- 0 rows, complete: propertyValue("fixture.audit.enabled")
```

The last result has no rows: under `config closed` the property is missing, and a column whose value doesn't exist drops its row.

The same premises as configurations:

```
assumptions staging = profiles("staging")
with domain spring, assumptions staging { from bean b where b.name == "stagingBanner" or b.name == "auditTrail" or b.name == "cloudOnlyService" select b.name, enabled(b) }
-- 3 rows, complete, assumptions staging = profiles("staging"): b.name | enabled(b)
-- "auditTrail" | FALSE                            (the files decide it: unset, matchIfMissing false; no label)
-- "cloudOnlyService" | UNKNOWN
-- "stagingBanner" | TRUE  assuming profiles("staging")

assumptions closedFiles = config closed
with domain spring, assumptions closedFiles { … the same statement … }
-- 3 rows, complete, assumptions closedFiles = config closed: b.name | enabled(b)
-- "auditTrail" | FALSE
-- "cloudOnlyService" | UNKNOWN                    (because @Conditional is decided by the running application)
-- "stagingBanner" | FALSE  assuming config closed
--      because @Profile("staging & !legacy") doesn't match active profiles [default]

assumptions prod = profiles("prod"), config closed
assumptions staging = profiles("staging")
with domain spring, assumptions prod { with assumptions staging { from bean b where b.name == "stagingBanner" select b.name, enabled(b) } }
-- 1 row, complete, assumptions prod = config closed; assumptions staging = profiles("staging"): b.name | enabled(b)
-- "stagingBanner" | TRUE  assuming profiles("staging")   (the inner profiles replaces prod's; config closed stays)
```

On the command line, `bprobe --assume 'profiles("staging")'` switches on a configuration named `<cli>` for every statement: the header reads `assumptions <cli> = profiles("staging")`.

A profile also narrows call targets.
With nothing stated, `OrderService#announce`'s call `Channel#send` has two targets, and the row is labelled `[AMBIGUOUS]` (either may run, read as a branch):

```
from method m, m.calls c where m == fixture.proxies.OrderService#announce(..) select c.target, targets(c), proxied(c)
-- 1 row, complete, under scope App: c.target | targets(c) | proxied(c)
fixture.proxies.Channel#send(java.lang.String) | [fixture.proxies.MailChannel#send(java.lang.String), fixture.proxies.SmsChannel#send(java.lang.String)] | FALSE  [AMBIGUOUS]
    because AMBIGUOUS: 2 beans could be injected into OrderService.channel (mailChannel, smsChannel); which one serves the call depends on their conditions @ f.p.OrderService#announce:64
    …
```

With `assuming profiles("mail")`:

```
fixture.proxies.Channel#send(java.lang.String) | [fixture.proxies.MailChannel#send(java.lang.String)] | FALSE
```

This row has no `assuming profiles("mail")` label, so the premise shows in the statement's text.
Under `with … assumptions mail` the header shows it: `-- 1 row, complete, under scope App, assumptions mail = profiles("mail"): c.target | targets(c) | proxied(c)`.

## 6. Versions

`version(..)` reads the scan as if another version ran.
On boot-2.7, the application's auto-configuration registrations, then read as Boot 3.0 would:

```
from registration r
where r.origin == "APPLICATION"
select r.className, r.mechanism
-- 2 rows, complete: r.className | r.mechanism
"fixture.autoconfig.FixtureAutoConfiguration" | "IMPORTS_FILE"
"fixture.autoconfig.LegacyAutoConfiguration" | "SPRING_FACTORIES"

from registration r
where r.origin == "APPLICATION"
select r.className, r.mechanism
assuming version("spring-boot", "3.0.0")
-- 1 row, complete: r.className | r.mechanism
"fixture.autoconfig.FixtureAutoConfiguration" | "IMPORTS_FILE"
diagnostic WARNING HYPOTHETICAL_VERSION: The scan has spring-boot 2.7.18, but the statement assumes version("spring-boot", "3.0.0"): strategies are chosen for the assumed version, and the classes are still the scanned ones @ -
diagnostic WARNING IGNORED_REGISTRATION: fixture.autoconfig.LegacyAutoConfiguration is registered in spring.factories, which Spring Boot 3.0 and later don't read for auto-configuration; it loads only if component scanning finds it. List it in META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports instead @ build/resources/main!/META-INF/spring.factories
```

Java: `.assuming(Assumed.version(SpringComponents.SPRING_BOOT, "3.0.0"))`.

When the scan can't tell a library's version (a class directory scanned without its jars, say), a strategy that applies only in some range still runs: its rows are UNKNOWN and labelled `assuming version(..)` with the range they need, and the result says so with UNVERIFIED_VERSION.
On boot-4.2's classes alone (`bprobe --sources fixtures/boot-4.2/build/classes/java/main`), the handler strategies can't be confirmed, and here no handler row is found at all:

```
from handler h
where h.type == fixture.handlers.SecuredPathsController
select h.method, h.request
-- 0 rows, partial: h.method | h.request
diagnostic INFO UNVERIFIED_VERSION: The scan can't tell whether [grammar.http-security-customizers] apply to trace, so their rows are UNKNOWN and say what they assume @ -
diagnostic INFO UNVERIFIED_VERSION: The scan can't tell whether [web.handler.annotated.6.0.10, web.handler.annotated.6.2.8] apply to handler, so their rows are UNKNOWN and say what they assume @ -
```

State `version(..)` to decide such rows, or better, scan with the libraries.

## 7. Errors, rendered

A spring configuration switched on in a block without the domain is reported at the declaration:

```
assumptions noTx = notAutoconfigured("TransactionAutoConfiguration")
with assumptions noTx { exists type t }

q.query:1:20: error UNKNOWN_ASSUMPTION: There is no assumption named notAutoconfigured here: notAutoconfigured is in domain spring (spring.environment): add 'with domain spring'
  assumptions noTx = notAutoconfigured("TransactionAutoConfiguration")
                     ^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^
```

Two assumptions with one key in one configuration:

```
assumptions both = autoconfigured("TransactionAutoConfiguration"), notAutoconfigured("TransactionAutoConfiguration")
with domain spring, assumptions both { exists type t }

q.query:1:68: error DUPLICATE_ASSUMPTION: autoconfiguration of TransactionAutoConfiguration is assumed twice
```

The key is one per class, so `autoconfigured("TransactionAutoConfiguration", "DataSourceAutoConfiguration"), notAutoconfigured("DataSourceAutoConfiguration", "TransactionAutoConfiguration")` gives two, at the second: `autoconfiguration of DataSourceAutoConfiguration is assumed twice` and `autoconfiguration of TransactionAutoConfiguration is assumed twice`.
One class by both names in one assumption:

```
… assuming autoconfigured("TransactionAutoConfiguration", "org.springframework.boot.autoconfigure.transaction.TransactionAutoConfiguration")

q.query:1:132: error ASSUMPTION_ARGUMENTS: Each auto-configuration is named once, by its simple or its binary name
```

A configuration that is never switched on isn't checked, and warns:

```
assumptions bad = notAutoconfigurd("X")
with domain spring { exists type t }

q.query:1:1: warning UNUSED_ASSUMPTIONS: The assumption configuration bad is declared but no 'with' switches it on, so it is never checked or used: with assumptions bad { ... }
```

Switched on (`with domain spring, assumptions bad { … }`), it is checked: `error UNKNOWN_ASSUMPTION: There is no assumption named notAutoconfigurd`.

Others, each from a one-statement run:

| Written | Error |
|---|---|
| `exists bean b assuming profiles()` | `ASSUMPTION_ARGUMENTS: profiles needs at least one String` |
| `exists bean b assuming version("spring-bot", "3.0")` | `ASSUMPTION_ARGUMENTS: There is no component spring-bot; the components are [jackson2, jackson3, reactor-core, servlet-api, spring-boot, spring-framework, spring-security]` |
| `exists bean b assuming version("spring-boot")` | `ASSUMPTION_ARGUMENTS: version takes a component and a version or range: version("spring-boot", "3.2")` |
| `… assuming autoconfigured(" Foo")` | `ASSUMPTION_ARGUMENTS: An auto-configuration is named by its class's simple or binary name, with no spaces` |
| `exists bean b assuming autoconfigured(1)` | `TYPE_MISMATCH: autoconfigured takes String arguments, not Int` |
| `exists bean b assuming profiles("a"), profiles("b")` | `DUPLICATE_ASSUMPTION: profiles is assumed twice` |
| `from (from bean x select x assuming config closed) b select b.name` | `ASSUMING_NOT_TOP_LEVEL: 'assuming' applies to a whole statement; move it to the end of the outer query` |
| `def f() = from bean b select b assuming config closed` | `ASSUMING_IN_DEFINITION: A definition can't assume anything; write 'assuming' on the statement that calls it` |
| `with domain spring, assumptions nope { … }` | `UNKNOWN_ASSUMPTIONS: There is no assumption configuration named nope; declare one before the block: assumptions nope = ...` |
| `assumptions a = config closed` twice | `DUPLICATE_ASSUMPTIONS: The assumption configuration a is already declared` |
| `with domain spring, assumptions "a" { … }` | `SETTING_VALUE: assumptions names assumption configurations, one or a list: assumptions noTx, or assumptions [noTx, prod]` |
| `with domain spring, assumptions a, assumptions a { … }` | `DUPLICATE_SETTING: assumptions is set twice in one 'with'` |
| `exists bean b assuming config` | `EXPECTED_CLOSED: Expected 'closed' after 'config', found '}'` |
| `exists bean b assuming closed` | `EXPECTED_ASSUMPTION: An assumption is a call, such as closed(...), or 'config closed'` |
