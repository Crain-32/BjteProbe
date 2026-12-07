# Query language reference

This is the reference for BjteProbe's text query language: what the lexer, parser, printer, type checker and evaluator in the `query` module accept, and what a statement means.
It is precise rather than friendly; for worked examples start with [writing queries](writing-queries.md).
The relations, functions and attributes each domain registers (spring, servlet, jackson, jpa, spring-data, validation) are listed in [domains](domains.md); the Java DSL, which builds the same trees, is in [Java DSL](java-dsl.md); running a query file is in [the CLI](cli.md).

A query file is a sequence of statements.
Each top-level statement runs against a scan and gives a result: rows with a truth each, or a single truth, with the result's completeness, the settings it was read under, and its diagnostics.

```
with domain spring {
    from method m, m.annotation a
    where a == @PreAuthorize
    select m, a.value.text
}
```

```
-- 8 rows, complete, under scope App: m | a.value.text
fixture.methodsecurity.AdminService#resetAll() | "hasRole('ADMIN')"
fixture.methodsecurity.ReportService#export() | "hasRole('ADMIN'"
…
```

(The second row's text is the fixture's deliberately malformed SpEL.)
Every example in this file was run with `bprobe` on the Boot 4.2 fixture, results trimmed with `…`, except the names marked illustrative.
The examples over `fixture.route` (flow routes and `verbosity`) read the fixture's route application, a scan of its own, as the `reaches` examples read its reach application.

## Lexical structure

Text is read one character at a time.

- **Whitespace** separates tokens.
  `//` starts a comment that runs to the end of the line.
- **Names**: a letter, `_` or `$`, then letters, digits, `_` or `$`.
  Case matters.
- **Strings**: double-quoted, on one line, with the escapes `\"`, `\\`, `\n`, `\t` and `\r`.
- **Integers**: decimal digits, up to `Long.MAX_VALUE` (`NUMBER_TOO_LARGE` beyond it).
- **Punctuation**: `@ # . .. , : ( ) { } [ ] = == === ! != !== * *= < >`, matched longest first.
  `===` is one token, and so is `*=`, so a spread compared without a space, `x*==y`, reads `*=`; write `x* == y`.
  `!` only marks a call (`!f(x)`); anywhere else it is `EXPECTED_CALL`, whose message says to write `not` (or `!=`, where `!` follows an operand).

**Reserved words** can never be names:

```
import def with from where select exists flow assuming and or not has in true false
```

A package named `in` is still written after a dot (`@com.in.X`), but not first, and not in an `import`, whose every part is a name.

The words `config`, `closed`, `source`, `sink`, `param`, `return`, `through`, `as`, `groupedBy`, `orderedBy`, `then` and `assumptions` mean something only in place, and are ordinary names elsewhere.
`count` is the built-in aggregate: no relation, function or definition may take that name.
Any word, reserved or not, may follow a dot or a `#` (except in an `import`), so `b.source`, `a.select` and `A#from` read attributes and members.

## Grammar

In EBNF; `{ x }` is zero or more, `[ x ]` optional.

```
document    = { import } { statement } ;
import      = "import" name { "." name } [ "." ( "*" | "{" name { "," name } "}" ) ]   (* vocabulary symbols *)
            | "import" "def" name { "," name } "from" string ;              (* definitions of another file *)
statement   = definition | query | with | assumptions ;
assumptions = "assumptions" name "=" assumption { "," assumption } ;        (* a named configuration *)
definition  = "def" name "(" [ param { "," param } ] ")" "=" query ;
param       = name ":" name ;                       (* a type: String, Int, Bool, Annotation, TypeRef, Bean, ... *)
with        = "with" setting { "," setting } "{" { statement } "}" ;
setting     = name [ settingOr ] ;                  (* bare: a Bool setting switched on: with ignoreDeadCode { } *)
settingOr   = settingAnd { "or" settingAnd } ;      (* App or Beans; "and" binds tighter *)
settingAnd  = settingTerm { "and" settingTerm } ;
settingTerm = value | "[" [ value { "," value } ] "]" | "(" settingOr ")" ;
value       = literal | name { "." name } ;         (* a word: App, All, Beans; a domain: spring, spring.beans *)
query       = ( select | exists | flow ) [ assuming ] ;
select      = "from" bindings [ "where" expr ] "select" expr { "," expr }
              [ "groupedBy" expr { "," expr } ]
              [ "orderedBy" orderKey { ( "," | "then" ) orderKey } ] ;   (* "," and "then" mean the same *)
orderKey    = keyExpr { "and" keyExpr } ;           (* keys merged into one order; left-associative *)
keyExpr     = expr binding at least as tightly as "not" ;   (* a boolean and/or key is parenthesised *)
exists      = "exists" bindings [ "where" expr ] ;
flow        = "flow" subject ( "source" endpoint [ waypoints ] [ "sink" endpoint [ pin ] ]
                             | [ waypoints ] "sink" endpoint [ pin ] ) ;
waypoints   = inOrder { "or" inOrder } ;              (* at least one of them crossed *)
inOrder     = waypoint { [ "and" ] waypoint } ;       (* crossed in order; binds tighter than "or" *)
waypoint    = "through" endpoint [ "as" name ]        (* a name for the call crossed there, beside the flow's variable *)
            | "(" waypoints ")" ;
pin         = "param" integer | "return" ;
subject     = typeName [ "#" name ] ;               (* parsed as an expression; checked to be one of these *)
endpoint    = methodRef                             (* A#x(..) *)
            | qname "(" [ expr { "," expr } ] ")"   (* a definition returning methods, call sites or parameters *)
            | "(" query ")" ;                       (* a subquery selecting methods, call sites or parameters *)
bindings    = binding { "," binding } ;
binding     = source name ;
source      = name                                  (* a relation *)
            | qname "(" [ expr { "," expr } ] ")"   (* a definition returning rows: f(x) *)
            | "(" query ")"                         (* a subquery selecting one column *)
            | name "." name { "." name }            (* a multi-valued attribute (m.annotation), or a relation its
                                                       domain qualifies (web.handler): the checker decides *)
            | postfix "*" ;                         (* a spread: a variable over a list's elements, m.tags* t *)
qname       = name { "." name } ;                   (* a name, qualified by its domain where needed: web.covers *)
assuming    = "assuming" assumption { "," assumption } ;
assumption  = "config" "closed" | name "(" [ literal { "," literal } ] ")" ;
expr        = see Expressions ;
primary     = literal | name | call | "!" call | "@" name { "." name } | "(" expr ")"
            | "exists" "(" expr ")" ;               (* the built-in exists(x) *)
call        = qname "(" [ expr { "," expr } ] ")" ;
postfix     = primary { "." name | "." qualified | "." grammarAttr | selection | "*" } [ member ] ;
                                                    (* member only after a name and its dotted parts *)
qualified   = "@" name { "." name } ":" name        (* a.@web.bind.annotation.RequestMapping:value *)
            | "@" name "." name ;                   (* a.@PreAuthorize.value; then more attributes *)
grammarAttr = "*" name ( "." | ":" ) name ;         (* s.*httpSecurity.matcherKind *)
selection   = "[" ( integer | [ integer ] ":" [ integer ] ) "]" ;   (* x[0], x[0:2], x[1:], x[:2] *)
member      = "#" name [ "(" ( ".." | [ paramType { "," paramType } ] ) ")" ] ;
typeName    = name { "." name } ;
paramType   = typeName { "[" "]" } ;
methodRef   = typeName "#" name "(" ( ".." | [ paramType { "," paramType } ] ) ")" ;
literal     = string | integer | "true" | "false" ;
```

Statements need no separator: a query ends where the next statement's first word begins (`def`, `with`, `from`, `exists`, `flow`, `import`, or `assumptions` followed by a name and `=`).
Imports come before every statement (`IMPORT_AFTER_STATEMENT` otherwise).
`assumptions` means something only as a statement and as a `with` setting.

**References to code:**

- `A#x(..)` is any overload of method `x` of type `A`; `A#x(String, int[])` is one overload; `A#x()` the one with no parameters.
  `A#new(..)` names the constructors.
- `B#foo` is field `foo`, distinct from an accessor `B#foo()`.
- The type before `#` is a type name as written (`RestTemplate`, `com.acme.Orders`, `com.acme.Orders$Line`).
  Parameter types are written as Java writes them: simple (`String`), dotted (`java.util.List`), primitive (`int`), arrays with `[]`.

**Not supported:** recursive definitions (`RECURSION_NOT_SUPPORTED`; to walk a call graph, the code built-in has [`reaches`](#reachesa-b)), aggregates other than `count()`, descending order, a `select` with no `from`, and `<=` and `>=` (write `not a > b`; `<=` is a syntax error whose message says so).
See [the roadmap](../ROADMAP.md).

### Expressions

| Precedence (loosest first) | Operators | Associativity |
|---|---|---|
| 1 | `or` | left |
| 2 | `and` | left |
| 3 | `not` (prefix) | chains: `not not a` |
| 4 | `==` `!=` `===` `!==` `<` `>` `has` `in` `*=` | none: `a == b == c` is `COMPARISONS_DONT_CHAIN` |
| 5 | `.name`, `.@X.name`, `.*g.name`, `[...]`, `*` (postfix), then `#member` | left |

`not a == b` is `not (a == b)`; `not a and b` is `(not a) and b`.
`list *= value` is `value in list` with the list first ("contains", as CSS's `[attr*=v]`); the two spellings are one operator and parse to one tree.
`!` belongs to the call it marks: `!f(x).name` reads `name` of `!f(x)`.
There is no `subtypeOf` operator: against a type symbol, `==` already means "this type or a subtype" (see [Equality](#equality)).

### Canonical text

The printer writes text that parses back to an equal tree, and printing that tree again gives the same text.
`bprobe` echoes each statement this way before its result.

- A top-level query puts `from`/`exists`, `where`, `select`, `groupedBy`, `orderedBy` and `assuming` on separate lines; a flow puts `source`, its waypoints (a line for each waypoint crossed in turn; alternatives joined by `or` share one), `sink` (with its `param` or `return`) and `assuming` on separate lines.
- A definition's body follows `=` on the next lines, indented four spaces.
- A subquery is written on one line in parentheses.
- An expression gets only the parentheses its precedence needs, plus a comparison operand that is itself a comparison.
- A typed attribute is written qualified (`a.@PreAuthorize.value`) only when the tree carries its annotation, as the Java DSL's always does; a bare `a.value` stays bare.
  After a fully qualified id the printer writes `:` (`a.@web.bind.annotation.RequestMapping:value`), after a simple name `.`.
- `orderedBy` keys are separated by commas, whether the text wrote a comma or `then`; merged keys are written with `and`, left-nested, and a key that is a boolean `and` or `or` is parenthesised.
- List membership is written `value in list`, whether the text wrote `in` or `*=`.
- A Java DSL variable narrowed where it is bound (`TRACE.of(HttpSecurityGrammar.GRAMMAR).as("s")`) is written as the where conjunct that narrows it, first in the where clause (`where s.grammar == "httpSecurity" and ...`; a union `(s.grammar == "a" or s.grammar == "b") and ...`), inside the `with domain` block its names need.
- A method reference is written `A#x(..)` or `A#x(T, U)`, its types as written.

```
from method m where m.params < 3 select m.name orderedBy m.params then m.name
```

prints as

```
from method m
where m.params < 3
select m.name
orderedBy m.params, m.name
```

## Names

### How a name resolves

- A **bare name** in an expression is a variable (a binding of this query or an enclosing one, or a definition's parameter) when one is in scope.
  Otherwise it is a **type name**, resolved as `@Name` is (below): `Repository`, `RestTemplate`.
- A **dotted bare name** (`com.acme.Orders`) is read as attributes of a variable when its first part is a variable or a relation, or when its last part starts with a lower-case letter (`b.name`, and `j.name` for a mistyped variable).
  Otherwise it is a type name: a symbol id, or a literal binary class name.
- A **name before `(`** is a definition declared earlier in the document (or imported with `import def`), a built-in, or a function or definition of a domain in scope (see [Domains](#domains)).
  The operator `has` calls the function of that name in the domains in scope (the spring domain's); without one, `t has @X` is `UNKNOWN_FUNCTION`.
- A **dotted name before `(`** is a name qualified by its domain (`web.covers(p, q)`), unless its first part is a variable: `a.value(x)` is an attribute with arguments, which nothing is (`EXPECTED_ATTRIBUTE`).
  The parser can't tell a domain from a variable, so the checker reports it.
- **Resolution order:** a variable; a definition of the document (declared earlier, or imported); a built-in; a name of a domain in scope.
- Relation, function and definition names share one namespace per domain.
  A definition may not take a built-in's name, nor a name that a domain in scope where it is declared registers (`NAME_TAKEN`); outside that domain it may.

### Attributes

- An **attribute** after a dot (`a.value`) is the entity's own attribute when its type has one by that name.
  Otherwise, on a variable whose type a narrowing matcher relates to annotation symbols (an `annotation` row), it is a typed attribute of the symbol the where clause narrowed the variable to (see [Narrowing](#narrowing)).
  A schema never gives a typed attribute the name of one of the row's own attributes, so `a.source` means the same whatever `a` is narrowed to.
- A **qualified attribute** `a.@PreAuthorize.value` names the annotation whose typed attribute it is.
  After a fully qualified id, `:` marks where the attribute starts (`a.@web.bind.annotation.RequestMapping:value`); after a simple or imported name, `.` and `:` both do.
  Written with dots only, the parser takes the first name as the annotation and the rest as attributes, and when that name is no symbol's simple name the checker reads the names at the longest symbol id they start with (`a.@web.bind.annotation.RequestMapping.value` is `a.@web.bind.annotation.RequestMapping:value`); a binary class name needs its `:`.
- On a variable whose type has **variants** (a `trace` row, whose `grammar` names its grammar), an attribute that isn't the row's own is an attribute of the variant the where clause narrowed the variable to (see [Variants](#variants)): `s.matcherKind` after `where s.grammar == "httpSecurity"`.
  A domain's variant is read only where that domain is in scope.
- A **grammar attribute** `s.*httpSecurity.matcherKind` names the variant that declares it, with `*` where an annotation has `@`: that variant's attribute, read at the point of use.
- **The `value` shorthand** (text only): on a variable narrowed to one annotation, `a.text` is `a.value.text`, any attribute of the type of the annotation's `value`.
  A row's own attributes come first (`a.source` is the row's), then the annotation's typed attributes, then the shorthand.
  It holds only on an annotation with one attribute, which is checked as the query runs (see [Narrowing](#narrowing)).

### Type names and symbols

`@Name` is a type symbol, read as an annotation, and every type name follows the same rules:

- A simple name is looked up among imported symbols first, then among every vocabulary symbol.
  One match is the symbol; two or more are `AMBIGUOUS_NAME`, listing them, settled by an `import` or by writing the id.
  No match is `UNKNOWN_ANNOTATION` for `@Name` and `UNKNOWN_NAME` otherwise.
- A dotted name is a symbol id (`@web.bind.annotation.RestController`), or else a literal binary class name (`@com.acme.Audited`).
  A literal is matched as written, with no version awareness, and the checker warns (`LITERAL_CLASS_ABSENT`) when the scan has no such class.
- The type in a method or field reference (`A#x(..)`, `B#foo`) is a type name too.

A vocabulary symbol stands for a class under every spelling it has across the supported library versions (a class that moved package is one symbol), so `@PreAuthorize` matches whichever class the scanned version has.

The symbols a query can name are the type symbols a domain registers with the schema, and only the spring domain registers any: its vocabulary's (`spring/src/main/java/dev/crain/bjteprobe/spring/vocabulary/`), which covers Spring Framework, Boot and Security, the Jakarta classes Spring reads, and some of Jackson's classes (`jackson.ObjectMapper`).
They can be named with or without `with domain spring`.
The library domains' tables (`JacksonVocabulary`, `ServletVocabulary`, `ValidationVocabulary`, `JpaVocabulary`, `SpringDataVocabulary`) are read only by those domains' own code, so their ids aren't symbols: `springData.Repository` or `jackson.TypeReference` is read as a literal class name, with `LITERAL_CLASS_ABSENT`, and matches nothing.
Name such a class by its binary name (`org.springframework.data.repository.Repository`), which is matched as written.
On boot-4.2's `route` source set, whose application has two repositories:

```
from type t where t == springData.Repository select t

from type t where t == org.springframework.data.repository.Repository select t
```

```
sym.query:1:24: warning LITERAL_CLASS_ABSENT: springData.Repository is no vocabulary symbol, and the scan has no class springData.Repository

from type t
where t == springData.Repository
select t
-- 0 rows, complete, under scope App: t

from type t
where t == org.springframework.data.repository.Repository
select t
-- 2 rows, complete, under scope App: t
fixture.route.OrderRepository
fixture.route.OrderStore
```

**Imports** make vocabulary symbols visible by simple name: `import a.b.C` (one id), `import a.b.*` (every id directly in `a.b`), `import a.b.{C, D}`.
An id no symbol has is `UNKNOWN_SYMBOL`.

```
import web.bind.annotation.RestController
with domain spring {
    from type t, t.annotation a
    where a == @RestController
    select t.simpleName
}
```

## Domains

Only the **built-ins** are in scope without a setting:

- the language's own: the built-in functions (`type`, `str`, `startsWith`, `endsWith`, `contains`, `matches`, `exists`, `size`, and the aggregate `count`) and the reference types `Annotation`, `TypeRef`, `MethodRef`, `FieldRef` and `Location`;
- the **code built-in**: the relations `type`, `method` and `field`, their attributes and navigations, the `Parameter`, `CallSite` and `FieldAccess` entities those reach (see [The code built-in](#the-code-built-in)), `==` and `===` against type, method and field references, and the settings `scope`, `flowDepth` and `ignoreDeadCode`.

Everything else a schema provider registers belongs to a **domain**, an area such as `spring.beans` whose path's first part is the namespace that bundles it (`spring`).
A query brings domains in with the `domain` setting:

```
with domain spring, scope (App or Beans) {
    from bean b, b.beanMethod m
    select b.name, order(b)
}
```

The domains of a full build are `spring` (with the areas `spring.annotations`, `spring.autoconfig`, `spring.beans`, `spring.dataflow`, `spring.environment`, `spring.grammar`, `spring.platform`, `spring.security`, `spring.spel` and `spring.web`), `servlet`, `jackson`, `jpa`, `springData` and `validation`.
What each registers is in [domains](domains.md).

- **What a domain registers:** relations, functions and definitions (one namespace per domain); settings; assumptions (`profiles(...)`, `config closed`); what `flow` means; the type names a definition's parameter may write (`b: Bean`); multi-valued attributes it adds to a built-in's type (`t.annotation`); the variants and families of an entity type, its own or another's (`spring.grammar`'s grammars, the variants of `trace`'s rows), with their attributes' types (`MatcherKind`); and words it predefines for another's setting (`Beans` for `scope`).
  Each is visible only where its domain is in scope.
  A setting's, assumption's or type's name is unique across domains; a relation's, function's or definition's may be shared.
  Vocabulary symbols, their typed attributes and what `==` means between two types belong to no domain.
- **Variants and families** are read as navigations are: an attribute a domain's variant or family declares, narrowed to it (`s.matcherKind`) or qualified (`s.*httpSecurity.matcherKind`), needs that domain in scope; otherwise it is `NO_SUCH_ATTRIBUTE`, saying which to bring in.
  Narrowing itself (`s.grammar == "httpSecurity"`) needs no domain: the discriminator is the type's own attribute.
  In the spring module `trace`, its grammars and their types are all `spring.grammar`'s, so a trace query is written inside `with domain spring`.
- **`with domain`** names one domain bare, several as a list: `with domain spring`, `with domain spring.beans`, `with domain [spring.beans, spring.annotations]`.
  A namespace brings in every area under it.
  Unlike other settings, the domains of a nested block **add** to those around it (a nested `scope` replaces the outer one), and they apply to the other settings of their own block: `with domain spring, scope Beans` and `with scope Beans, domain spring` both read `Beans` as the spring domain's word.
  An unknown domain is `SETTING_VALUE`, listing the domains.
- **Checking, not running.** The domain setting is read when names are resolved.
  A definition's body resolves its names with the domains in scope where the definition is declared, wherever it is called; `scope`, which changes how a statement runs, come from the statement that calls it.
  A result doesn't list the domains among its settings.
- **Out of scope:** a name only domains out of scope register is an error that says which to bring in: `UNKNOWN_RELATION`, `UNKNOWN_FUNCTION`, `UNKNOWN_SETTING`, `UNKNOWN_ASSUMPTION`, `UNKNOWN_TYPE`, `NO_FLOW`, `NO_SUCH_ATTRIBUTE` (a navigation, or a variant's or family's attribute) or `SETTING_VALUE` (a word):

  ```
  error UNKNOWN_RELATION: There is no relation named bean here: bean is in domain spring (spring.beans): add 'with domain spring'
  ```

- **Collisions are qualified.** A name two domains in scope register is `AMBIGUOUS_NAME`, whose message offers each qualified spelling.
  A qualifier names the area by its path or its trailing parts: `web.covers(p, q)`, `spring.web.covers(p, q)`, `from web.handler h`, `!web.covers(p, q)`.
  A qualifier that names several areas with the name is ambiguous too; one that names none in scope says so.
  There is no overloading by type.
  A built-in can't be qualified, and no domain may take a built-in's name.
  `has`, navigations, `flow`, assumptions and setting words can't be qualified in text.

### Versions and bodies

A domain fixes each name and its signature, which is what checking reads; the scan picks the body, as a relation's strategies' applicability does.
A strategy says which versions of a library it is the body for (`FactStrategy.covers`, declared with its applicability), and so does a Java function (`Fn1.covering(...)`, `Fn2.covering(...)`).
Read against the scan's version facts, narrowed by the statement's `assuming version(...)`:

- **The library is present at a version no body covers:** the relation has no rows from those bodies and is **incomplete**, with the warning `NO_BODY` naming the qualified name, the library and the version (`spring.beans.defaultOrder has no body for spring-framework 5.2.0`); a function call is undetermined, with that reason as evidence and the same warning.
- **The library is absent** from a classpath the scan was given whole: the relation has no rows and is **complete**; a function call has **no value** (a FALSE fact, which drops the row; `!f(x)` keeps it), and the result carries the warning `LIBRARY_ABSENT`, once per function per statement.
  In a comparison such a call is UNKNOWN, unlike a call with no value, which equals nothing (see [Values that don't exist](#values-that-dont-exist)).
- **A version range inferred from the code that the bodies cover only part of:** the relation keeps the rows of bodies that may apply (UNKNOWN) and is incomplete, its `NO_BODY` naming the part no body covers (`... has no body for test-lib [2.0,2.5), part of the scan's [1.5,2.5)`, an illustrative library); a function call keeps its body's value, UNKNOWN, with that evidence.
- **The scan can't tell** whether the library is there (not given every library, no version shown): incomplete, and a function's value UNKNOWN, with `NO_BODY` saying "may have no body".

A name with no coverage declared has one body for every scan: a relation whose strategies don't apply has no rows and is complete.
Fact rows from a strategy the scan can't confirm applies (no version information) are UNKNOWN and carry the requirement they rest on as an assumption.

### Importing definitions from another file

`import def chainRoots, chainOf from "security-rules.query"` makes another query file's definitions this document's, by name.
Each is checked in its own file, with the domains around it there; the file's queries don't run.
A definition imported this way has one body whatever the scan.

The caller supplies the files: `Queries.run(name, text, scan, library)` takes a `Library`, which resolves each import knowing which file writes it (`Library.read(file, importer)`), so an import can be relative to the importing file, as `bprobe`'s are (see [the CLI](cli.md) for `--path`).
A cycle is found by the id each import resolves to, not by the name it writes.
Without a library, or without the file, the import is `UNKNOWN_FILE`; a name the file doesn't define is `UNKNOWN_DEFINITION`; a file with errors is `IMPORTED_ERRORS`, giving the first; a file that imports itself through others is `IMPORT_CYCLE`.
Messages name each file as its import wrote it.

```
// lib.query
def greetingTypes() = from type t where t.package == "fixture.web" select t
```

```
import def greetingTypes from "lib.query"
from greetingTypes() t select t.simpleName
```

```
-- 6 rows, complete, under scope App: t.simpleName
"AuditFilter"
"Greeting"
…
```

### Domains in the Java DSL's text

A Java query prints as a document that wraps the query, and the Java definitions it copies in, in one `with` block whose first setting brings in the namespaces its names come from (`with domain spring, scope Beans { ... }`).
A definition a domain exports is called by name, not copied.
The verbose print, `toText(true)`, lists each area instead (`with domain [spring.annotations, spring.beans]`) and writes every relation, function and definition a domain registers qualified (`from beans.bean b where beans.enabled(b)`).
Both parse back to the tree they print and run alike.

## Types

`String`, `Int` (64-bit), `Bool` (TRUE, FALSE or UNKNOWN), `Location`, lists (`List<String>`, and lists of lists: a flow row's `legs` is a `List<List<CallSite>>`), enums, and the entity types the schema registers (`Type`, `Method`, `Bean`, `Property`, ...).
Entity types have attributes, read with `.name`.
The language's own references:

| Written | Type | Attributes |
|---|---|---|
| `@Name` | `Annotation`: a type symbol, as an annotation | `id` |
| `Name`, `a.b.Name` | `TypeRef`: a type symbol | `id` |
| `A#x(..)`, `A#x(T)` | `MethodRef` | |
| `B#foo` | `FieldRef` | |

A `Location` has `text`, its rendering.

**Enums.** An attribute may hold a Java enum's constants (`matcherKind`, a `MatcherKind`; `c.kind`, a `CallKind`).
Text writes a constant as a string, `s.matcherKind == "ANT"`, which the checker reads as the constant; a string that names none is `UNKNOWN_CONSTANT`, listing them.
A constant prints by name, unquoted (`ANT`); `type()` gives the enum's simple name and `str()` the constant's; `orderedBy` orders constants as the enum declares them.
A definition's parameter may name an enum type that a domain in scope registers (`k: MatcherKind`, inside `with domain spring`); its argument is a value of that type (`s.matcherKind`) or a string literal naming a constant (`matching("ANT")`).
The same holds for a Java function's enum-typed parameter.

**Lists.** A `List<E>` holds values of one type, as a `String[]` annotation element does, and prints as JSON writes an array (`["a", "b"]`).
An element may itself be a list: `f.legs[0]` is the `List<CallSite>` that is the first element of `f.legs`.
Selecting from a list works as in JSON paths and SpEL:

- `x[0]` is the element at 0.
  Past the end there is none, and in a column the row drops, as for a function with no value;
- `x[0:2]` is a list of the elements from 0 up to 2, exclusive; either bound may be left out (`x[1:]`, `x[:2]`), and both stop at the end;
- indices are literal integers.
  An element the list holds with no value (a flow row's `waypoints`, at one the route didn't cross) is UNKNOWN, with evidence saying why, and prints as `UNKNOWN` inside the list.
  `x[*]` is a syntax error (`EXPECTED_SELECTOR`); the spread `x*` gives the elements as rows (see [Spreads](#spreads)).
  Selecting from anything but a list is `TYPE_MISMATCH`.

Text can't write a list type.
`value in list` (or `list *= value`) asks whether a list holds a value (see [List membership](#list-membership)).
An element past the end doesn't exist: in a comparison it equals nothing; an element of an undetermined list is undetermined and compares as UNKNOWN.

```
with domain spring {
    from trace s
    where s.grammar == "httpSecurity" and s.kind == "Match"
    select s.method, s.matcherKind, s.patterns, s.patterns[0], s.patterns[1:], size(s.patterns)
}
```

```
-- 16 rows, partial: s.method | s.matcherKind | s.patterns | s.patterns[0] | s.patterns[1:] | size(s.patterns)
…FilterChainSecurityConfig#api(…HttpSecurity) | REQUEST | ["/public/**"] | "/public/**" | [] | 1
…DispatcherSecurityConfig#dispatch(…HttpSecurity) | DISPATCHER_TYPE | ["FORWARD", "ERROR"] | "FORWARD" | ["ERROR"] | 2
…
```

**Unions.** A value may have one of several types, written `Int | String` in messages: a narrowed row's attribute when the annotations it may be give it different types, or a function parameter that accepts several (`evaluate(text: String | Spel)`).
A union of one type is that type.
A value of a member type, or of a union of members, is accepted where the union is expected; `==` compares a union with any of its members; a value prints as the member whose Java class it has.
Unions can't be written in text, and a union value has no attributes.
An attribute whose union members declare it with different types is `MIXED_TYPES` wherever it is read, except as the argument of a parameter that accepts all of them: the built-ins below, or a union parameter.

### Built-in functions

Built-in functions are in every schema.
No schema function or definition may take their names; a relation may (the code built-in's `type`), since a call and a relation are never written in one place.

| Function | Result | Meaning |
|---|---|---|
| `type(x)` | `String` | The name of the type of x's value, as queries write it (`"Int"`, `"Spel"`, `"List<String>"`); a union's value has the member type whose Java class it has. |
| `str(x)` | `String` | x's value as text: a string as it is, anything else as a result prints it (`3`, `TRUE`, an entity's rendering, `["a"]`). |
| `exists(x)` | `Bool` | Whether x has a value: TRUE where it has one; FALSE where it doesn't exist (a call with no value, an element past the end), so a column shows FALSE rather than dropping the row; UNKNOWN where it is undetermined, the `Bool` UNKNOWN included. |
| `size(list)` | `Int` | How many elements a list has; no value where the list is undetermined, and none (the row drops) where it doesn't exist. Anything but a list is `TYPE_MISMATCH`. |
| `startsWith(s, prefix)` | `Bool` | String test. |
| `endsWith(s, suffix)` | `Bool` | String test. |
| `contains(s, part)` | `Bool` | String test. A list given to it gets a hint to write `part in list`. |
| `matches(s, regex)` | `Bool` | Whether a Java regular expression (`java.util.regex`) is **found** in `s`, anchored only where the pattern says so: `matches(p, "^/api/v[0-9]+/.*")`. |
| `count()` | `Int` | The aggregate; see [groupedBy and count()](#groupedby-and-count). |

- `type` and `str` take a value of any type, a mixed attribute's included.
  No value in, or the `Bool` UNKNOWN's text, is no value out.
- `exists` is a reserved word, read as this call where `(` follows it in an expression, where no query can start.
  `exists(priorityOrdered(b))` is "b is `PriorityOrdered`".
- The string tests take two `String`s.
  Each is UNKNOWN when either argument is undetermined, and FALSE when either doesn't exist.
  Any other type is `TYPE_MISMATCH`.
  A literal pattern given to `matches` is compiled when the query is checked, and one that isn't a Java regular expression is `INVALID_REGEX`; a pattern that isn't a literal (a definition's parameter) and turns out invalid as the query runs makes the test UNKNOWN, with the reason as evidence.
- The string tests, `in` and `*=` compare text, not the requests a pattern matches: on a handler's patterns, `startsWith(p, "/greet")` holds for `"/greetings"`, as `startsWith(p, "/admin")` would for `"/administrators"`.
  Compare request sets with the spring domain's `covers`, `overlaps` and `moreSpecific` ([domains](domains.md)).

```
from method m
where startsWith(m.name, "get") and endsWith(m.owner.name, "Controller") and matches(m.name, "^get[A-Z]")
select m, type(m.params), str(m.params)
```

```
-- 2 rows, complete, under scope App: m | type(m.params) | str(m.params)
fixture.handlers.MappingFormsController#getValue() | "Int" | "0"
fixture.handlers.MappingFormsController#getPath() | "Int" | "0"
```

### Operator types

- `where`, `and`, `or` and `not` need `Bool`.
- `==`, `!=`, `===` and `!==` take two values of one type (or a union and a member of it), or an entity and a reference the schema relates (a `Type` and a `TypeRef`, an annotation row and an `Annotation`).
  Comparing a row with a bare type name where an annotation is meant is `TYPE_MISMATCH`, with a hint to write `@Name`.
- `<` and `>` take two `Int`s, or two values of one type with a partial order (see [`<` and `>`](#-and-)).
- `in` (and `*=`) takes a value and a `List` whose elements it may equal as `==` would compare them; a string literal names an enum element's constant.
  A right side that isn't a list, or elements of another type, is `TYPE_MISMATCH`.

Types are checked before anything runs, and every error is reported with its span.

## Meaning

### Rows, truth and labels

- A **row** of a query binds each variable to a row of its source.
  It holds when every binding's fact holds and `where` is TRUE.
  Rows whose truth is FALSE are dropped; UNKNOWN rows are kept and say why (their `because` lines).
- Each row carries a **label**: completeness, evidence, and the assumptions its truth relied on, gathered from the facts that settled it.
  For `a and b` that is FALSE because `a` is, only `a`'s label counts; likewise an `or` that is TRUE.
- A result is **complete** when every relation it read was complete where it read it, and **partial** otherwise, with diagnostics saying why.
  A row is `[partial]` when its own facts were.
- **`[AMBIGUOUS]`: a row that holds on one branch.** Where several candidates could serve a call (several beans could be injected into the field it is made on), the call is read as an `if`: a flow, a caller or a target through it is TRUE, meaning "may", with an `AMBIGUOUS: ...` note among its evidence naming the candidates.
  The row prints `[AMBIGUOUS]` after its truth (`... DIRECT  [AMBIGUOUS]`, or `[UNKNOWN]  [AMBIGUOUS]` where the note is why a single value such as `proxied(c)` isn't settled).
  Java reads it from the row's fact, as `fact.ambiguous()` and `fact.ambiguities()`.

### Equality

Between two values of one type, `==` and `===` are both equality, and `!=` and `!==` both its negation.
Against a symbol they differ:

- `t == Repository` is the **branch**: `t` is that type or a subtype.
  It is UNKNOWN when a supertype of `t` is missing from the classpath.
- `t === Repository` is the **node**: `t` is exactly that type (one of the symbol's spellings in this scan).
- `a == @PreAuthorize`, for an `annotation` row, is the branch: the row is that annotation, written on its element directly or through a meta-annotation (a composed `@IsAdmin` carrying it).
  `a === @PreAuthorize` is the node: written directly.
- `!=` and `!==` negate them.
  Either side may be the symbol.
- Which entity and reference types relate, and how, is the schema's (a `Matcher`): `Type` against `TypeRef`, `MergedAnnotation` against `Annotation`, `Method` against `MethodRef`.

```
with domain spring {
    from method m, m.annotation a
    where a == @PreAuthorize and not a === @PreAuthorize
    select m, a.root
}
```

```
-- 3 rows, complete, under scope App: m | a.root
fixture.methodsecurity.ReportService#audit(java.lang.String) | fixture.methodsecurity.IsAuditor
fixture.methodsecurity.TenantService#purge(java.lang.String) | fixture.methodsecurity.IsTenantAdmin
…
```

### Narrowing

A where clause that compares a variable with an annotation symbol through a matcher that narrows (`a == @PreAuthorize` or `a === @PreAuthorize`, either side) narrows the variable to that symbol wherever the comparison has been TRUE, so the symbol's typed attributes can be read: `a.value`.

- It holds for the rest of its `and` chain (the right operand of an `and` is evaluated only where the left isn't FALSE), for the `select`, and for the sources of the bindings after the variable (`from method m, m.annotation a, a.value* role where a == @Secured`), which are read only where the narrowing isn't FALSE.
  Not before it, and not on the other side of an `or`: `a == @X or a.value ...` is an error.
- `l and r` narrows what either side narrows; a variable both narrow is narrowed to the symbols both allow.
- `a == @X or a == @Y` narrows `a` to the disjoint union `@X | @Y`: `or` narrows a variable only when both sides do, to either side's symbols.
  A row reads the attribute of the member it is.
  An attribute is **aligned** when every member declares it with one type, and only then reads bare:
  - one that some members lack needs further narrowing: a later where conjunct (`and a == @X`), or a qualifier at the point of use (`a.@X.note`), which narrows the value while the rows stay (other members' rows have no value).
    Without either it is `NEEDS_NARROWING`, whose message offers both;
  - one the members declare with different types (an `Int` on `@Marker`, a `String` on `@Other`) is `MIXED_TYPES`: read one annotation's (`m.@Marker.level`), narrow further, or convert with `type()` and `str()`.
    A parameter that accepts every member's type may take it too.
- `not`, `!=` and `!==` don't narrow, nor does a comparison with a variable or parameter of type `Annotation` (which symbol it is isn't known before the query runs).
- Narrowing belongs to the query that writes it: a definition returning narrowed rows, or a subquery, returns plain rows.
  `select a.value` inside such a definition's body works; reading `.value` on its rows needs a narrowing in the caller.
- Reading `a.value` where `a` isn't narrowed is `NEEDS_NARROWING`, whose message says what to add (`'a == @Secured and ...'`) and which annotations have a `value`.
  Narrowed to symbols none of which has it, it is `NO_SUCH_ATTRIBUTE`, naming them.

**Qualified attributes.** Every single-element annotation's element is `value` (JLS §9.7.3), so `a.value` alone doesn't say whose it is.
`a.@PreAuthorize.value` does: the where clause must narrow `a` to `@PreAuthorize`, alone or in a union (`a == @PreAuthorize or a == @Secured`); otherwise it is `NEEDS_NARROWING`, and an annotation with no such attribute is `NO_SUCH_ATTRIBUTE`.
At the point of use the value narrows and the rows stay: a row that is another member of the union has no value; it prints `UNKNOWN`, and in a comparison it equals nothing.
Narrowed to that annotation alone, `a.@PreAuthorize.value` and `a.value` are the same plan.

```
with domain spring {
    from method m, m.annotation a
    where a == @PreFilter or a == @PostFilter
    select m, a.annotation, a.value, a.@PreFilter.filterTarget
}
```

```
-- 2 rows, complete, under scope App: m | a.annotation | a.value | a.@PreFilter.filterTarget
…FamiliesService#notify(java.util.List, java.lang.String) | …PreFilter | "filterObject != authentication.name" | "users"
…FamiliesService#documents() | …PostFilter | "filterObject.startsWith('public-')" | UNKNOWN
```

**The shorthand** `a.text` for `a.value.text` needs `a` narrowed to one annotation (narrowed to several, `NO_SUCH_ATTRIBUTE` says so) and that annotation to have one attribute.
That is the scan's to say, so it is checked as the query runs: the schema's narrowing matcher says which elements an annotation declares (the spring module's: the merged attributes, defaults included).
With more than one, the value is UNKNOWN, saying why, and the result has the error `AMBIGUOUS_SHORTHAND`.
Where they can't be read (the class is missing), the value is UNKNOWN.

### Variants

An entity type may have a **discriminator**, one of its `String` attributes whose value names the **variant** a row is: `trace`'s `grammar` (`"httpSecurity"`, `"httpClient"`, ...).
Each variant declares attributes of its own, and a **family** declares attributes for every variant of a kind (for traces, a parent effect type: an attribute it declares reads on every grammar whose effects extend it).
Every row's discriminator names a declared variant.
Text narrows in the where clause, and the checker verifies it, as for annotation symbols:

- A where conjunct `s.grammar == "httpSecurity"` (either side; `==` or `===`) narrows `s` to that variant for the rest of its `and` chain and the `select`; `or` narrows to the union of both sides' variants, `and` to those both allow.
  `!=`, `not`, and a comparison with anything but a string literal narrow nothing.
  A string that names no variant, in `==` or `!=`, is `UNKNOWN_VARIANT`: no row could have it.
- On a variable narrowed to one variant, `s.matcherKind` reads that variant's attribute, its own or its family's.
  Narrowed to several, an attribute is **aligned** when each member declares it with one type, itself or through a family they share, and reads bare: each row reads its own variant's.
  One some members lack is `NEEDS_NARROWING`; one members declare with different types is `MIXED_TYPES`.
  Not narrowed, an attribute some variant declares is `NEEDS_NARROWING`, naming the variants and the conjunct to write; one no variant declares is `NO_SUCH_ATTRIBUTE`.
- **The grammar qualifier** `s.*httpSecurity.matcherKind` reads that variant's attribute at the point of use and needs no narrowing in the where clause: the value narrows and the rows stay, so a row of another variant has no value (it prints `UNKNOWN` and equals nothing in a comparison; a family's attribute read this way has no value on the family's other members either).
  Where the where clause narrows `s` to variants without the attribute, it can never have a value: `NO_SUCH_ATTRIBUTE`.
  A variant no type has is `UNKNOWN_VARIANT`.
- A union is written as the `or` of its members' conjuncts; there is no spelling for a family in text.

```
with domain spring {
    from trace s
    where s.kind == "AddFilter"
    select s.grammar, s.*httpSecurity.anchorType, s.*serverHttpSecurity.anchorOrder
}
```

```
-- 4 rows, partial: s.grammar | s.*httpSecurity.anchorType | s.*serverHttpSecurity.anchorOrder
"httpSecurity" | org.springframework.security.web.authentication.www.BasicAuthenticationFilter | UNKNOWN
…
"serverHttpSecurity" | UNKNOWN | "AUTHENTICATION"
diagnostic WARNING TRACE_HANDED: httpClient: REST_TEMPLATE is written into Clients.restTemplate of this (p0(restTemplateBuilder).RestTemplateBuilder#rootUri("http://users-service").RestTemplateBuilder#build()), an object the method didn't allocate; the code that reads it there isn't traced, so what it does with the chain is not @ f.c.Clients#new:20
diagnostic WARNING TRACE_HANDED: httpClient: CLIENT is written into Clients.webClient of this (p1(webClientBuilder).Builder#baseUrl("http://orders-service").Builder#build()), an object the method didn't allocate; the code that reads it there isn't traced, so what it does with the chain is not @ f.c.Clients#new:21
diagnostic WARNING TRACE_HANDED: httpClient: CLIENT is written into Clients.restClient of this (p2(restClientBuilder).Builder#baseUrl("http://billing-service").Builder#build()), an object the method didn't allocate; the code that reads it there isn't traced, so what it does with the chain is not @ f.c.Clients#new:22
diagnostic INFO TRACE_READ_PAST: httpSecurity: URLS.dispatcherTypeMatchers reads past withObjectPostProcessor, which the grammar doesn't recognise; what they configured is not traced, but none of them can set the chain's request matcher (matcherWriter), so its SecurityMatcher steps are complete @ f.s.d.DispatcherSecurityConfig#lambda$dispatch$0:21
diagnostic WARNING TRACE_UNFIXED: httpClient: REST_TEMPLATE.getForObject is given a value the code doesn't fix (p0(id) not fixed: it is a parameter of Clients#account, which its caller passes), so what it configures isn't known @ f.c.Clients#account:32
```

The `trace` relation, its grammars and their attributes are the spring domain's; see [domains](domains.md).

### Values that don't exist

A value that doesn't exist, with nothing in doubt, is:

- an element past the end of a list that has a value (`x[5]` of a list of two);
- a call whose function answers no value (a FALSE fact) for certain, its library present and its body covering the scan: `getOrder(b.class) == 3` is FALSE for a class that isn't `Ordered`;
- a qualified attribute on a row that is another annotation (`a.@PreFilter.filterTarget == "x"` is FALSE on a `@PostFilter` row; on a row the where clause left UNKNOWN it may be the annotation, so there it is in doubt); likewise a grammar-qualified attribute on a row of another variant, or of a family's other member;
- anything read from one: its attribute, element or slice, and `type(..)` or `str(..)` of it.

In a comparison it **equals nothing**: `==` is FALSE and `!=` TRUE (as `not ==` is), `<` and `>` are FALSE, `==` against a symbol is FALSE, `in` is FALSE (as the value or as the list), and so are the string tests.
The row stays, and in an `or` the other side decides.
Two values that don't exist aren't equal either.
Selected, nothing changes: an element or a call drops the row, and a qualified attribute prints `UNKNOWN`.

These compare as **UNKNOWN** instead:

- an undetermined value (it may have one);
- a reading a variant's effect doesn't have (a `trace` step attribute that doesn't apply to the step's kind), which can't be told apart from a value the code doesn't fix;
- a call whose library is absent from the classpath, or whose body may not cover the scan;
- `!f(x)`, whose missing value is UNKNOWN by design.

A value the engine **can't determine** (`evaluate(...)` of SpEL only the running application can work out) prints as `UNKNOWN`, unquoted, in every column type, distinct from the string `"UNKNOWN"`; `==` or `!=` against it is UNKNOWN.
The Java DSL sees null.

```
with domain spring {
    from trace s
    where s.grammar == "httpSecurity" and s.kind == "Match" and s.method.name == "api"
    select s.patterns, s.patterns[5] == "a", s.patterns[5] != "a", exists(s.patterns[5])
}
```

```
-- 2 rows, partial: s.patterns | s.patterns[5] == "a" | s.patterns[5] != "a" | exists(s.patterns[5])
["/public/**"] | FALSE | TRUE | FALSE
    because the list has 1 element, so no element 5 @ -
…
```

A column whose value doesn't exist (a function returning a FALSE fact, such as `propertyValue` of a property that `config closed` says is missing) drops its row.

### List membership

`value in list`, or `list *= value`, is the `or` of `==` between the value and each element: TRUE if an element equals the value; FALSE if the list has a value and none does (an empty list holds nothing, so that is FALSE even for an undetermined value); UNKNOWN if the list is undetermined, or if no element equals it but the value or an element is undetermined.
A value or list that doesn't exist makes it FALSE.
It narrows nothing.

```
with domain spring {
    from trace s
    where s.grammar == "httpSecurity" and s.kind == "Match" and ("/admin/**" in s.patterns or s.patterns *= "/api/**")
    select s.method, s.patterns
}
```

```
-- 2 rows, partial: s.method | s.patterns
…FilterChainSecurityConfig#api(…HttpSecurity) | ["/admin/**"]
…MatcherObjectsConfig#matcherChain(…HttpSecurity) | UNKNOWN  [UNKNOWN]
diagnostic INFO TRACE_READ_PAST: httpSecurity: URLS.dispatcherTypeMatchers reads past withObjectPostProcessor, which the grammar doesn't recognise; what they configured is not traced, but none of them can set the chain's request matcher (matcherWriter), so its SecurityMatcher steps are complete @ f.s.d.DispatcherSecurityConfig#lambda$dispatch$0:21
```

The statement prints back with `"/api/**" in s.patterns`.

### `<` and `>`

`<` and `>` compare two `Int`s: UNKNOWN when either is undetermined, FALSE when either doesn't exist.

On a **partially ordered type** (one that declares a `PartialOrder` with `EntityType.ordered`, as the spring domain's `Role` and `BeanRegistration` do), they follow its order: TRUE or FALSE where it decides, UNKNOWN where it leaves the two incomparable, with its reason as evidence (`role("ADMIN") > role("USER")` when no role hierarchy joins them).
Both sides have one type; anything else is `TYPE_MISMATCH`.
`a > b` is `b < a`, so its reason names them the other way round.

```
with domain spring { exists bean b where role("ADMIN") > role("USER") }
```

```
-- UNKNOWN, complete
    because hasRole("USER") checks the authority USER: the GrantedAuthorityDefaults bean grantedAuthorityDefaults sets the role prefix "" @ …
…
```

### `!f(x)`

`!f(x)` is a call whose "no value" (a FALSE fact, which drops the row) is UNKNOWN instead, keeping the row with the call's evidence.
Without `!`, no value drops the row.
In a comparison too: `!getOrder(b.class) == 3` is UNKNOWN where `getOrder(b.class) == 3` is FALSE.

```
with domain spring {
    from bean b
    where b.name == "fixtureClock" or b.name == "greetingController"
    select b.name, exists(priorityOrdered(b)), !order(b)
}
```

```
-- 2 rows, complete: b.name | exists(priorityOrdered(b)) | !order(b)
"fixtureClock" | UNKNOWN | UNKNOWN  [UNKNOWN]
    because the class of the object the @Bean method returns isn't known: it is declared as java.time.Clock, an abstract class @ …
…
"greetingController" | FALSE | 2147483647
    because fixture.web.GreetingController isn't PriorityOrdered, which order(b) orders @ f.w.GreetingController
    because no @Order, @Priority or Ordered: Spring's default, Ordered.LOWEST_PRECEDENCE @ f.w.GreetingController
    because OrderComparator.getOrder(Object) returns Ordered.LOWEST_PRECEDENCE for an object with no order @ o.s.c.OrderComparator#getOrder
```

### `orderedBy`

`orderedBy` orders a select's rows by its keys, ascending.
`Int`s compare as numbers, `String`s by their characters, `FALSE` before `TRUE`, enum constants in declaration order, and anything else as it prints, except a type with a **partial order**: its values are listed in the order it gives, and a row tied on every earlier key with a row whose value it leaves undetermined is `[UNKNOWN]`, with the reason as evidence (bean registration, `registered(b)`, is one).

A key may be any expression over the row (in a grouped select, a `groupedBy` key or `count()`), and a key with no value never drops a row.
For one key, the rows it has a value for come first, in its order; then the rows whose value is **undetermined** (the `Bool` UNKNOWN too); then the rows it has **no value** for.
Every row keeps its label.

- **Keys in turn.** `orderedBy k1, k2` and `orderedBy k1 then k2` are one query.
  The rows are ordered by `k1`, and `k2` breaks `k1`'s ties.
  The rows `k1` has no value for move on to `k2`, in `k2`'s order.
  A row whose `k1` is undetermined stays with `k1`'s rows, after their values, which is what makes `orderedBy priorityOrdered(b), order(b)` Spring's order for a `PriorityOrdered` bean whose order is undetermined.
  Rows a key puts together are tied for the next key: equal values, both undetermined, or both without a value, so the next key orders the undetermined rows as it breaks other ties.
  Rows equal on every key keep the order they came in.
- **`k1 and k2`** puts both keys' values in one order; they must have one type (`TYPE_MISMATCH` otherwise).
  A row with both values is ordered by `k1`'s, and an undetermined `k1` makes the merged key undetermined.
  `and` binds tighter than the comma and `then`, left-associative, and a key binds at least as tightly as `not`, so a boolean `and` or `or` key is parenthesised (`orderedBy (a or b)`); an unparenthesised `or` is `EXPECTED_ORDER_KEY`.

### Spreads

`x*`, after a list, is one row per element. (`mark`, `m.tags` and `m.roles` below are illustrative names, not a shipped relation.)

- **In a select** (a column, or a `groupedBy` or `orderedBy` key), each row the where clause keeps gives a row per element: `from method m, m.annotation a where a == @Secured select m, a.value*` is a row per role.
  The spread is read in the scope the where clause narrows, so it never reads a row the where clause drops.
- **The same spread written twice is one element** (`select m.tags*, str(m.tags*)`), and **two different ones give a row per pair**, the product (`select m.tags*, m.roles*`).
  A spread inside another (`f(m.tags*)*`) reads each element of the inner one.
- **An empty list gives no rows** for that row, nor does a list with no value and nothing in doubt, nor a FALSE one.
  A list whose value is undetermined (it may have elements) gives one row whose element has no value, UNKNOWN, with the list's evidence.
- **Grouped or ordered by a spread**, the rows are counted or sorted per element: `select m.tags*, count() groupedBy m.tags*` counts the rows each tag is on.
- **As a binding's source** (`from mark m, m.tags* t`), a spread is a variable over the elements, which the where clause can filter (`where t != "y"`).
  The list is read where the variable is bound, and the where clause's narrowing of a variable bound before it counts there, so an annotation's typed attribute can be spread.
  A row the narrowing excludes doesn't read the source at all, so it adds no diagnostics and leaves the result as complete as it was.
  A variant's attribute can be spread too, narrowed or qualified (`from trace s, s.*httpSecurity.patterns* p`).
- **Anywhere else** (a where clause, a source's arguments) a spread is `MISPLACED_SPREAD`, whose message says to bind it.
  Spreading what isn't a list is `TYPE_MISMATCH`.

```
with domain spring {
    from method m, m.annotation a, a.value* role
    where a == @Secured
    select m, role
}
```

```
-- 2 rows, complete, under scope App: m | role
fixture.methodsecurity.families.FamiliesService#rotateKeys() | "ROLE_ADMIN"
fixture.methodsecurity.families.FamiliesService#rotateKeys() | "ROLE_OPS"
```

### `groupedBy` and `count()`

`groupedBy` makes each row of a select a **group**: the rows with equal `groupedBy` values, in the order groups first appear.
Each column (and `orderedBy` key) is then one of the `groupedBy` expressions, written as it is there, or **`count()`**, the only aggregate; anything else is `NOT_GROUPED`.
A `count()` column without `groupedBy` makes all the rows one group, even none (`count()` is then 0).
`count()` anywhere else is `MISPLACED_COUNT`.

- `count()` is how many of the group's rows are TRUE.
  A group that also has UNKNOWN rows keeps its count, with an `[UNKNOWN]` label and those rows as evidence (`may also count: b = userService`): "3, maybe more".
  A group of only UNKNOWN rows counts 0, UNKNOWN.
  When the relations read are partial, each count is `[partial]` too.
- A group holds (TRUE) when one of its rows is TRUE, and is UNKNOWN when they all are.
  A group whose key is undetermined is UNKNOWN, since its rows may belong to any group.
- `groupedBy` and `orderedBy` come after `select`, in that order.
  Either before `select` is `EXPECTED_SELECT`; a `groupedBy` after `orderedBy` is `EXPECTED_STATEMENT`, since the statement ended there.

```
with domain spring {
    from trace s
    where s.grammar == "httpSecurity" or s.grammar == "serverHttpSecurity"
    select s.kind, count()
    groupedBy s.kind
    orderedBy count() then s.kind
}
```

```
-- 16 rows, partial: s.kind | count()
"CustomDsl" | 1  [partial]
"Disable" | 2  [partial]
"AuthorizeExchange" | 3  [partial]
…
```

### `exists`

`exists` is TRUE if a row is TRUE; FALSE only if there are no rows and every relation it read (itself, or through the definitions and subqueries whose rows it binds) was complete where it read it; UNKNOWN otherwise.
What the rest of the statement read doesn't decide it, though it does decide the statement's completeness.

- An `exists` called in a where clause (a definition whose body is `exists`) answers for what it read: TRUE, FALSE only where its own reads were complete, or UNKNOWN, which keeps the row UNKNOWN.
  An outer `exists` reads that answer, and the inner one's reads don't decide it again; they still make the statement partial.
- It **stops at its first TRUE row**, an `exists` statement and a definition whose body is `exists` alike.
  The answer is that row's; the rows after it aren't read, so the statement's completeness and diagnostics are those of what was read, and the result says so with the info diagnostic `STOPPED_AT_MATCH`, naming the statement's `exists` or the definition, once each per statement.
  FALSE and UNKNOWN read every row.

```
exists method m where m == fixture.web.GreetingController#greet(..)
```

```
-- TRUE, complete, under scope App
diagnostic INFO STOPPED_AT_MATCH: exists stopped at its first TRUE row: the rows after it weren't read, so their completeness and diagnostics aren't in this result @ -
```

### Navigation

A binding may range over a **multi-valued attribute** of an earlier binding's value: `from method m, m.annotation a`.
The source is a variable bound before it (in this query or an enclosing one), then any single-valued attributes, then the multi-valued one (`from bean b, b.class.annotation a`).
Each row of the outer variable gives the inner one its rows of that attribute, which carry their own labels; when some may be missing, the result is partial and says why, as for a relation.
A navigated variable is like any other: a where clause narrows it, and `exists` and subqueries may bind one.
A multi-valued attribute is rows, not a value: reading it in an expression is `NOT_A_VALUE`, and binding a single-valued one is `NOT_ROWS`.
The schema declares them (`EntityType.many`).

### Definitions

A definition is visible to the statements after it.
One whose body is a `select` returns rows and must select one column (`DEFINITION_COLUMNS`); one whose body is `exists` returns a `Bool`.
Definitions see only their parameters, may not state assumptions (`ASSUMING_IN_DEFINITION`), and may not call themselves.
A subquery bound to a variable selects one column too (`SUBQUERY_COLUMNS`).
A definition used as a relation without `(...)` is `NOT_A_RELATION`.

```
def hasField(t: Type) = exists field f where f.owner == t
from type t where t.package == "fixture.web" and not hasField(t) select t.name
```

```
-- 5 rows, complete, under scope App: t.name
"fixture.web.AuditFilter"
…
diagnostic INFO STOPPED_AT_MATCH: hasField's exists stopped at its first TRUE row: …
```

A parameter's type is `String`, `Int`, `Bool`, `Annotation`, `TypeRef`, `MethodRef`, `FieldRef`, `Location`, an entity type (`Type`, `Method`, `Bean`, ...) or an enum type a domain in scope registers; another name is `UNKNOWN_TYPE`.
Definitions run under the settings of the statement that calls them; see [Java DSL](java-dsl.md) for `Def0`-`Def3` and `Def.exists`, which print as `def`.

### `flow`

`flow` follows a **subject** between methods: a field (`B#foo`), or every instance field a class declares (`B`); anything else is `FLOW_SUBJECT`.
A class that isn't the application's (`String`, `UUID`: a library's or the JDK's) is followed as a **value**: the subject is a value of that class or a subtype, and a row for it has no `field`.
`flow` is the spring domain's (`NO_FLOW` without it in scope).

A **source** is where a value comes out of a method (its return), a **sink** where it goes into one (its parameters).
An endpoint is a method reference, matched as `m == A#x(..)` matches (that method on the type or a subtype: overrides, implementations, `new` for constructors), or a definition call or subquery selecting methods (`Method`; anything else is `TYPE_MISMATCH`).
`param n` pins the sink's parameter.
`through` adds **waypoints** between the source and the sink (below):

```
flow subject [source e] [through e [as n] ...] [sink e [param n | return]]
```

- **A source of parameters:** a definition call or subquery selecting `Parameter`s (`m.parameters p`) is where values **enter** those methods.
  A value is followed up from where it ends, through callers, until it is one of those parameters; `start` is the parameter's method.
- **A sink of parameters:** a definition call or subquery selecting `Parameter`s is where values **reach** those parameters, as calls' arguments: a call of a listed parameter's method is a sink at that argument only.
  A row's `end` and `param` are the parameter's, and it carries the parameter row's label.
  It takes no `param n` and no `return` (`FLOW_PARAM`).
- **A sink's returns:** `sink endpoint return` is where values leave its methods (the application's, with code): `param` is `-1` and `at` starts `return`.
  `return` and `param` don't mix (`RETURN_AND_PARAM`), and `return` needs a sink (`EXPECTED_SINK`).
- **What a call's result holds:** where a value is a call nothing here analyses (a library's repository), its declared generic return type says what it holds, type variables bound through the hierarchy as the class the call names binds them (`findAll()` declared `List<T>` in a `CrudRepository<Order, Long>`): the subject in its elements is at `return[].total`.
- **Sink only:** what reaches a sink's parameters, wherever the subject was read.
  **Source and sink:** the same, keeping only what came out of a source's return.
  **Source only:** where the subject goes once a source returns it, up to where it leaves analysed code: a parameter of a call nothing models, the return of a method nothing here calls, a static field, or a field of `this` in such a method.
- It analyses the application's own methods, whatever the `scope`, and of those only the ones between its ends on the call graph `reaches` walks (the chop; see [architecture](architecture.md#flow)); calls into libraries are followed only where a model says what they do.
  Calls are resolved by the spring domain's `targets(c)` (Spring's choice of injected bean), so a call with several candidate targets gives each target its own row, `[AMBIGUOUS]` where the candidates are a branch and UNKNOWN with the reason where they aren't known.
  Where Spring injects nothing into the receiver, `targets(c)` is `[]`, UNKNOWN, since only a bean the scan doesn't read (a library's) could fill it: the call matches none of the application's methods, and the method it names is a row only as UNKNOWN.
  The dispatch rules are in [domains](domains.md).

### Routes and waypoints

A row is one **route**: the calls the value crossed from the source to the sink, in order.
These are the source's call, each call its result was returned across, each call it was passed down through, and the sink's call (a `return` sink has no sink call).
Two routes between the same ends are two rows.
Rows are listed shortest route first, then by the calls' places.
A route crosses each call at most once, and a row is only for a route the value really crossed.

A route through methods that call each other (a recursion cycle) is read going round the cycle once: it lists the calls inside the cycle the value was returned or passed across, so a waypoint on any method of the cycle the value crosses matches it.
Going round again would cross the same calls again, so it is left out.
A value read inside a cycle and returned straight out has a route that doesn't go round it, and one that goes round it once: two rows.
Its row carries the label `[RECURSIVE: OrderService#ping ↔ OrderService#pong]`, naming the methods of the cycle (`Class#method`, ` ↔ ` between them), and an evidence line saying the route is read going round them once.

A `through` waypoint is an endpoint written like a source or sink: a method reference `A#x(..)`, a definition call or a parenthesised subquery.
It selects `Method`s, which a call that runs one of them crosses, or `CallSite`s, which that call crosses.
Anything else is `TYPE_MISMATCH` ("A flow's waypoint is Method or CallSite values, not …"), and parameters can't be waypoints.
Several `through`s are crossed in order, written one after another or joined by `and`, which means the same.
Waypoints joined by `or` are alternatives: a route crossing at least one of them is a row.
`and` binds tighter than `or`, and parentheses group, as in a where clause: `through a through b or through c` is a route crossing `a` then `b`, or one crossing `c`; `through a (through b or through c)` crosses `a`, then `b` or `c`.
A route that doesn't cross the waypoints as they say is no row.
Waypoints no route could cross as they say (one no call crosses, or every alternative's) are a complete "no flow".

Each waypoint is matched at the first call on the route, from where the waypoint before it was crossed, that crosses it; the same call may cross two waypoints.
Alternatives are each matched from the same place: every one the route crosses counts, the next waypoint is looked for from the earliest of them, and the row carries the labels of the surest.

`as n` names a waypoint: `n` is a variable beside the flow's, the `CallSite` its row crossed there.
It binds only where `from (flow ...) f` binds the flow; on a bare `flow` statement, or in a definition's body, a name is `WAYPOINT_NAME_UNBOUND`, and a name that is already a variable is `DUPLICATE_VARIABLE`.
On a row whose route took another alternative, the name is UNKNOWN, with the evidence "the route crossed no call at waypoint n: it took another alternative".
`f.waypoints` is every waypoint's call, in the order the statement writes them, UNKNOWN at those not crossed.

`legs` cuts the route at its ends and waypoints.
`legs[i]` is the calls from end i to end i+1, and the call that reaches a waypoint closes its leg; the waypoints crossed cut the route in route order.
With no waypoint there is one leg, the whole route; two waypoints matched by the same call leave an empty leg between them; the legs together are the route.

"Every endpoint that reads from a repository and uses a cache": the repository's `find` methods are the source, the calls the cache advises the waypoint, and the handlers that write their return as the body the sink.
A bare `Repository` names Spring's stereotype annotation, so the repository type is written in full.

```
with domain spring {
    def repositoryReads() = from method m where m.owner == org.springframework.data.repository.Repository and startsWith(m.name, "find") select m
    def bodies() = from handler h where writesBody(h) select h.method
    def cachedCalls() = from method m, m.calls c, advice(c)* a where a.family == "CACHE" select c
    from (flow fixture.route.Order#total source repositoryReads() through cachedCalls() sink bodies() return) f
    select f.end, f.legs[0], f.legs[1]
}
```

```
-- 3 rows, complete, under flowDepth 16, scope App: f.end | f.legs[0] | f.legs[1]
fixture.route.OrderController#cached(java.lang.Long) | [f.r.OrderService#cached:18 -> f.r.OrderRepository#findById(Long), f.r.OrderController#cached:20 -> f.r.OrderService#cached(Long)] | []
    because Order.total read from OrderRepository#findById()@OrderService#cached@L18 in OrderController#cached @ f.r.OrderController#cached
    because @EnableCaching on RouteApplication: BeanFactoryCacheOperationSourceAdvisor, ordered by @EnableCaching's order; AnnotationCacheOperationSource reads any method a proxy can call (6.0.0 on: constructed with publicMethodsOnly false) @ o.s.c.a.ProxyCachingConfiguration#cacheAdvisor
    because bean orderService (OrderService) is proxied (@Cacheable orders, @Cacheable codes on its methods), a CGLIB proxy @ f.r.OrderController#cached:20
    because AopAutoConfiguration's ClassProxyingConfiguration (or CglibAutoProxyConfiguration with AspectJ) matches when spring.aop.proxy-target-class is true or missing, and forces the auto-proxy creator to proxy classes (Boot 2.7.18, 3.5.16, 4.2.0) @ o.s.b.a.a.AopAutoConfiguration$ClassProxyingConfiguration#new
    because OrderController has @ResponseBody (through @RestController): the return value is the body @ f.r.OrderController#cached
fixture.route.OrderController#either(java.lang.Long, java.lang.String) | [f.r.OrderService#cached:18 -> f.r.OrderRepository#findById(Long), f.r.OrderController#either:39 -> f.r.OrderService#cached(Long)] | []
    because Order.total read from OrderRepository#findById()@OrderService#cached@L18 in OrderController#either @ f.r.OrderController#either
    …
fixture.route.OrderController#either(java.lang.Long, java.lang.String) | [f.r.OrderService#cachedByCode:24 -> f.r.OrderRepository#findByCode(String), f.r.OrderController#either:41 -> f.r.OrderService#cachedByCode(String)] | []
    because Order.total read from OrderRepository#findByCode()@OrderService#cachedByCode@L24 in OrderController#either @ f.r.OrderController#either
    …
```

`either` has two routes, so two rows.
The cached call closes the first leg, so `legs[1]`, the calls after it to the handler's return, is empty here.

"Where is the cache, or the recursive walk, on each route?": two named alternatives, each selected beside `f` (the same definitions).

```
with domain spring {
    from (flow fixture.route.Order#total source repositoryReads()
          through cachedCalls() as cache or through fixture.route.OrderService#walk(..) as hop
          sink bodies() return) f
    select f.end, cache, hop
}
```

```
-- 5 rows, complete, under flowDepth 16, scope App: f.end | cache | hop
fixture.route.OrderController#cached(java.lang.Long) | f.r.OrderController#cached:20 -> f.r.OrderService#cached(Long) | UNKNOWN  [UNKNOWN]
    because Order.total read from OrderRepository#findById()@OrderService#cached@L18 in OrderController#cached @ f.r.OrderController#cached
    …
    because the route crossed no call at waypoint hop: it took another alternative @ -
fixture.route.OrderController#either(java.lang.Long, java.lang.String) | f.r.OrderController#either:39 -> f.r.OrderService#cached(Long) | UNKNOWN  [UNKNOWN]
    …
fixture.route.OrderController#either(java.lang.Long, java.lang.String) | f.r.OrderController#either:41 -> f.r.OrderService#cachedByCode(String) | UNKNOWN  [UNKNOWN]
    …
fixture.route.OrderController#walk(java.lang.Long) | UNKNOWN | f.r.OrderController#walk:47 -> f.r.OrderService#walk(Long, int)  [UNKNOWN]  [RECURSIVE: OrderService#walk]
    because Order.total read from OrderRepository#findById()@OrderService#walk@L40 in OrderController#walk @ f.r.OrderController#walk
    because RECURSIVE: OrderService#walk: the route goes through methods that call each other, and is read going round them once @ f.r.OrderController#walk
    because OrderController has @ResponseBody (through @RestController): the return value is the body @ f.r.OrderController#walk
    because the route crossed no call at waypoint cache: it took another alternative @ -
fixture.route.OrderController#walk(java.lang.Long) | UNKNOWN | f.r.OrderService#walk:42 -> f.r.OrderService#walk(Long, int)  [UNKNOWN]  [RECURSIVE: OrderService#walk]
    …
```

`walk` has two routes: straight out of `OrderService#walk`, and round its recursion once, which crosses `walk`'s call of itself first.
Each row crossed one alternative, so the other's name is UNKNOWN, and so is the row: a value selected UNKNOWN makes its row UNKNOWN, as anywhere.
Selecting only a name every row binds (`cache`, with `through cachedCalls() as cache` alone) keeps the rows TRUE.

When a `flow` reaches the statement's `timeout` while following values, it keeps the routes found so far, found breadth first so shorter ones come first.
The result is partial, never complete, with the warning `TIMEOUT` ("flow stopped at the statement's timeout: these are the routes found before it, shortest first; longer ones weren't followed").

### The rows

A flow is a relation of `FlowRow`s, with `start` and `end` (`Method`s: the source, or for a sink alone the method whose code shows the subject reaching it; the sink, or for a source alone where the value leaves), `param` (`Int`; -1 for a return or a field), `at` (where in that value: `arg1`, `arg0.salary`, `return[].salary`), `kind` (`DIRECT` copy, `DERIVED` computed from it, `CUT` seen only where the analysis stopped), `field` (`Field`), `site` (`Location`), `via` (`Method`: whose code connects them), `origin` (`String`: what the subject was read from), `route` (`List<CallSite>`: the calls the value crossed, in order), `legs` (`List<List<CallSite>>`: the route cut at the ends and waypoints) and `waypoints` (`List<CallSite>`: the call crossed at each waypoint, UNKNOWN at an alternative not taken), all [above](#routes-and-waypoints).
A bare `flow` statement lists its rows in one column, `flow`; a definition may return them; `from (flow ...) f` binds them.

A row is a flow that **may** happen.
The result's completeness tells "no flow" (complete) from "maybe hidden" (partial, with a diagnostic): a value read at an end was cut, or objects made at one place nest more than `flowDepth` deep (`FLOW_CUT`); an object holding the subject was given to a call nothing models (`FLOW_UNMODELLED`); a value going round a recursive method a fourth time wasn't followed (`FLOW_CYCLE`); or a value read was returned by a call inside a recursion cycle whose summaries couldn't be solved (`SUMMARY_CYCLE`, `SUMMARY_DEPTH`).
The walk up through callers has no depth bound and no step budget; the statement's `timeout` is the only cost bound.
Where the walk comes round to a method again, from the second time the value is followed as an opaque value of its sources, which going round again rarely changes, so the walk meets a value it followed before and ends.
Objects that refer to each other are read once on each path, so a cycle alone leaves the result complete.
Not followed: a value one method stores in the heap (a field, a library's collection) and another reads back; see [limitations](limitations.md).

```
with domain spring {
    flow String
    source (from handler h, h.method.parameters p where binding(p) == "REQUEST_PARAM" select p)
    sink JdbcTemplate#queryForList(..) param 0
}
```

```
-- 1 row, complete, under flowDepth 16: flow
fixture.proxies.OrderController#search(java.lang.String) -> org.springframework.jdbc.core.JdbcTemplate#queryForList(java.lang.String) param 0 at arg0 DERIVED
    because the value read from p0(name) in OrderController#search @ …
    because fixture.proxies.OrderController#search(java.lang.String) param 0 has @RequestParam: REQUEST_PARAM @ …
```

### Assumptions

`assuming` belongs to a top-level statement (`ASSUMING_NOT_TOP_LEVEL` elsewhere) and applies to everything it calls.
Its arguments are literals (`ASSUMPTION_ARGUMENTS` otherwise).
A no-argument assumption is written as a call, `name()`, except `config closed`.
Assumptions are registered by domains; the spring domain's are `profiles(...)`, `config closed`, `autoconfigured(...)` and `notAutoconfigured(...)` (see [domains](domains.md)), and `version(...)` is built in.

- **One intent per key.** Each kind of assumption declares its intent key, and each intent may be stated once per statement or configuration (`DUPLICATE_ASSUMPTION` otherwise): `profiles` and `config closed` have one key each, `version` one per component, and `autoconfigured`/`notAutoconfigured` one per class, shared by the two, with a class's simple and binary names one key.
  So `autoconfigured("A", "B")` is two intents, and `notAutoconfigured("A"), autoconfigured("A", "B")` is `DUPLICATE_ASSUMPTION`.
- **`version("component", "3.2.0")`** (or a range, `"[3.0,4.0)"`) is built in, for every component the schema registers.
  It narrows the platform before fact strategies are chosen, so the statement reads the facts that version would give; when it contradicts the scanned version the result carries a `HYPOTHETICAL_VERSION` warning.
- **`autoconfigured("X", ...)`** and **`notAutoconfigured("X", ...)`** state that Boot does or doesn't apply those auto-configurations when the application runs, whatever the scanned classpath has.
  A name that no registration file on the scan's classpath lists is the warning `UNKNOWN_AUTOCONFIGURATION`, with "did you mean" where one is close; the assumption still holds, of the deployment.

```
with domain spring {
    from bean b select count() assuming version("spring-boot", "3.5.0")
}
```

```
-- 1 row, complete: count()
258
diagnostic WARNING HYPOTHETICAL_VERSION: The scan has spring-boot 4.2.0, but the statement assumes version("spring-boot", "3.5.0"): strategies are chosen for the assumed version, and the classes are still the scanned ones @ -
```

**Assumption configurations.** `assumptions noTx = notAutoconfigured("TransactionAutoConfiguration"), config closed` declares a configuration once, by name; `with assumptions noTx { ... }`, or a list `with assumptions [noTx, prod] { ... }`, switches it on for every statement in the block, as if each wrote them in its `assuming`.

- It is **checked where it is switched on**, with that block's domains, so a declaration outside `with domain spring` works; errors point at the declaration.
- **The nearest wins, per intent:** a nested block's configuration adds to the outer one's and replaces an intent with the same key; a statement's own `assuming` replaces the block's likewise.
  A statement's `autoconfigured("TransactionAutoConfiguration")` leaves a block's `notAutoconfigured("TransactionAutoConfiguration", "DataSourceAutoConfiguration")` holding for `DataSourceAutoConfiguration` only.
  A list, `with assumptions [a, b]`, reads its configurations in turn, as nested blocks would.
  Two intents of one configuration with one key are `DUPLICATE_ASSUMPTION`.
- It is **visible after its declaration**, document-wide.
  A name declared twice is `DUPLICATE_ASSUMPTIONS`, one with no declaration `UNKNOWN_ASSUMPTIONS`, and a value that isn't a name or a list of names `SETTING_VALUE`.
  One declared and never switched on is the warning `UNUSED_ASSUMPTIONS`: it is never checked, so a mistake in it would otherwise be silent.

**A result's header names the configurations in force**, after its count, completeness and settings: `assumptions noTx = notAutoconfigured("TransactionAutoConfiguration")` per configuration, `; ` between two, each with those of its intents still in force, printed one intent at a time.
The statement's own `assuming` is in its text, so the header doesn't repeat it, and a configuration it (or a nearer one) wholly replaced is left out.
Rows list the assumptions their truth relied on, wherever they were stated; some rows rely on none that shows, so the header is where the premise always shows.

```
assumptions prod = profiles("prod"), config closed
with domain spring, assumptions prod {
    from bean b where b.name == "greetingController" select b.name, enabled(b)
}
```

```
-- 1 row, complete, assumptions prod = profiles("prod"), config closed: b.name | enabled(b)
"greetingController" | TRUE
```

The same assumptions can be given to every statement from the command line with `--assume` (see [the CLI](cli.md)).

### Settings

Settings change precision, cost and which classes are looked at, never what a fact means.
A `with` block's settings apply to every statement in it, including nested blocks, which may override them; a setting appears once per `with` (`DUPLICATE_SETTING`).
The schema registers each setting and says what it accepts (`SETTING_VALUE` otherwise; a literal of the wrong type is `TYPE_MISMATCH`; a name no domain in scope registers is `UNKNOWN_SETTING`).
Only a `Bool` setting may be written bare, which switches it on: `with flowDepth { ... }` is `SETTING_VALUE`, "flowDepth needs a value, an Int: with flowDepth 16 { ... }".

| Setting | Value | Default | Meaning |
|---|---|---|---|
| `domain` | a domain, or a list | none | The domains whose names are in scope (see [Domains](#domains)). Read when checking; nested blocks add. |
| `scope` | a condition over classes | `App` | Which classes the code relations list (below). |
| `flowDepth` | `Int`, at least 1 | 16 | How deeply `flow` reads objects made at one place nested in each other on a path (a tree a constructor builds); past it the walk stops with a `FLOW_CUT` naming the setting, and the result is partial. A cycle ends whatever the depth. |
| `ignoreDeadCode` | `Bool` | `false` | Whether code the analysis can't show runs is ignored (below). |
| `timeout` | `Int` seconds, at least 0 | 60 | How long a statement may run before it stops with what it finished (below); 0 is no limit. It is the only cost bound on summaries and on `flow`'s walk up through callers. |
| `verbosity` | `short` or `full` | `short` | How a result shows call sites and the places evidence names (below). Display only: it changes no answer. |
| `assumptions` | a configuration, or a list | none | Switches on [assumption configurations](#assumptions). |

`flowDepth` and `ignoreDeadCode` are registered by the code built-in, so they need no domain; `flow`, which reads them, is still the spring domain's.
`timeout` and `verbosity` are the language's own, as `domain` is.
The spring domain registers no settings of its own.

**`scope`** is a condition over the classpath's classes, as `select * from <classes> where <condition>` would choose them:

- `App` is the application's own classes; `All` every class on the classpath (not the JDK);
- a string ending in `.*` is a package and its subpackages (`"com.acme.*"`); any other string a module, a jar named by its source's name or its artifact name (`"spring-web"`).
  A jar given on its own (a `lib=` line) is named by its file name (`"spring-web-6.2.1.jar"`), but a library inside a Boot jar or a war by its path there (`"BOOT-INF/lib/spring-web-6.2.1.jar"`, `"WEB-INF/lib/spring-web-6.2.1.jar"`), so its bare file name matches nothing (`SCOPE_UNMATCHED`); the artifact name matches either way, and `t.module` shows the name;
- `Beans`, a word the spring domain predefines, is the `class` of each `bean` row whose truth isn't FALSE, whatever its conditions (a scope chooses which classes to look at; `enabled(b)` asks about conditions).
  A `@Bean` method contributes its declared return type; the configuration class declaring it is a bean of its own.
  Under a partial `bean` relation, the code relations are partial too;
- conditions compose with `and` and `or` (`and` binds tighter; parentheses group), and a list is a union: `with scope [App, "spring-web"]` is `App or "spring-web"`, and `with scope Beans and "com.acme.*"` lists the beans' classes in that package.
  A result writes a union as a list, and a lone package or module as a list of one.

A scope that matches no class gives the warning `SCOPE_UNMATCHED`.
The scope decides which classes the relations list, not what is on a class reached another way: navigations such as `t.annotation` and `m.callers` don't depend on it, and `flow` analyses the application's code whatever it is.

```
with scope ["spring-web"] {
    from type t where t.simpleName == "RestTemplate" select t.name, t.module, t.origin
}
```

```
-- 1 row, complete, under scope ["spring-web"]: t.name | t.module | t.origin
"org.springframework.web.client.RestTemplate" | "spring-web-7.1.0.jar" | "LIBRARY"
```

**`ignoreDeadCode`.** Off (the default), code the analysis can't show runs still counts as code that may run, so the default is the safest reading of the application.
On, such code contributes nothing: for example, a `new O(..)` in a method no entry point reaches is no longer a way for `O`'s fields to be set, and an `ignoring()` in a helper nothing calls no longer makes a request's ignore UNKNOWN.
It is an engine setting, not an assumption: no `assuming` names it.
Text writes it bare to switch it on, and `false` only to override a block around it (`with ignoreDeadCode { with ignoreDeadCode false { ... } }`); `with ignoreDeadCode true` is the same as bare.
A result read with it on says `under ignoreDeadCode`; off, it says nothing of it.

What counts as an entry point:

- **The engine's own** (plain Java only): `main(String[])`, every static initializer, and every class the application lists in `META-INF/services`.
  From code reached, a call reaches its target and, virtual or interface, every application override; a lambda or method reference its target; a `new X(..)` or `X::new` every method of `X` and its application supertypes, which a library may call back; and a lambda or method reference of an application interface that interface's default methods.
  Where reached code can't be read, nothing is dead.
- **A domain's**, for the domains in scope (and those a definition the statement calls brings in, and the domains those include): each contributes entry points in Java through `LiveCodeContributor`.
  With the setting off, none runs.
  The spring domain's (beans, classes Spring makes by name, what Spring binds) and the library domains' (jackson, servlet, validation, jpa, springData) rules are in [domains](domains.md); writing one is in [extending](extending.md).

**`timeout`** bounds every statement, whatever it reads.
On the deadline the statement stops at its next cancellation check (as a cancel does; see [architecture](architecture.md#evaluation)) and keeps what it finished:

- a `select` returns the rows it had produced, ordered among themselves by its `orderedBy`, and is partial;
- a grouped `select` returns the groups it had seen: a group is TRUE where a row of it was, and each `count()` is UNKNOWN, since more rows may count;
- an `exists` with no TRUE row by then is UNKNOWN, never FALSE.

The result has the warning `TIMEOUT`, saying the statement stopped after N s and the rows after these weren't read, and its header names the timeout (`under timeout 1`); a statement that finished in time names no timeout, whatever it was.
A cancel (Esc in the TUI) still cancels with no rows.
The bound of each mechanism (`flowDepth`) still applies inside it.
Priming's warming statements run with no deadline.

```
with timeout 3 {
    from method m, method n, method o where n == m and o == m or endsWith(o.name, "#") select m
}
with timeout 1 {
    exists method m, method n, method o where endsWith(o.name, "#")
}
```

```
-- 36 rows, partial, under scope App, timeout 3: m
fixture.FixtureApplication#new()
fixture.FixtureApplication#main(java.lang.String[])
…
fixture.beanrules.CoFruit#eat(java.lang.String)
diagnostic WARNING TIMEOUT: the statement stopped after 3 s, its timeout: the rows after these weren't read, so their completeness and diagnostics aren't in this result @ -

-- UNKNOWN, partial, under scope App, timeout 1
    because exists stopped after 1 s, its timeout, with no TRUE row: the rows after it weren't read @ -
diagnostic WARNING TIMEOUT: exists stopped after 1 s, its timeout, with no TRUE row: the rows after it weren't read, so their completeness and diagnostics aren't in this result @ -
```

How many rows a timed-out statement has found depends on the machine: the three-way join above finds one row for each method in the time it reads every pair of methods.

**`verbosity`** says how a result shows a call site (a `CallSite` value, in `m.calls`, a flow's `route` and `legs`) and the place after `@` on each `because` and `diagnostic` line.
`short`, the default, abbreviates each package to its first letter, names a method without its descriptor and a place by its line: `f.r.OrderService#cached:18 -> f.r.OrderRepository#findById(Long)`.
Where two classes a result shows would then print alike, the package segment closest to the class name is written out, then the next, until they don't (`f.route.OrderService`, `f.rest.OrderService`).
Where two methods a result shows would print alike because their parameter types share simple names, those types are written as classes are (`a.b.Util#m(j.u.Date)`, `a.b.Util#m(j.s.Date)`).
Where two places in different methods would print alike (overloads declared on one line), each names its method's parameters (`a.b.Util#go(int):4`, `a.b.Util#go(String):4`), written as classes are if their simple names agree too.
So two different call sites never print alike, but for two calls of one method at one line in one method: a `finally` block javac copies, or the same call written twice on a line, which `full` tells apart by their offsets.
Nothing is written out where nothing would print alike.
`full` prints binary names and JVM descriptors, with the bytecode offset.
Method, type and field values print in full either way, as a query writes them, and so does the text of evidence itself.
It is display only: rows, their order, `str()` and JSON output are the same under both, and no result header names it.
A front end's own option overrides it: `bprobe --verbosity` ([the CLI](cli.md)).

```
from method m, m.calls c where m.owner == fixture.route.OrderService and m.name == "cached" select c
with verbosity full {
    from method m, m.calls c where m.owner == fixture.route.OrderService and m.name == "cached" select c
}
```

```
-- 1 row, complete, under scope App: c
f.r.OrderService#cached:18 -> f.r.OrderRepository#findById(Long)

-- 1 row, complete, under scope App: c
fixture.route.OrderService#cached(Ljava/lang/Long;)Lfixture/route/Order;:18@5 -> fixture.route.OrderRepository#findById(java.lang.Long)
```

**A result says which settings it was computed under**: those the relations and functions it read depend on, after its summary line (`-- 3 rows, complete, under scope App: ...`), so an absence under `App` doesn't read as an absence everywhere.
A statement that reads no setting says nothing.
`timeout` is named only where it stopped the statement.
`--with` on the command line gives settings to every statement (see [the CLI](cli.md)).

```
with domain spring, ignoreDeadCode {
    from method m, m.calls c where m.owner.simpleName == "GreetingController" select c.target, targets(c)
}
```

```
-- 2 rows, complete, under ignoreDeadCode, scope App: c.target | targets(c)
java.lang.Object#new() | [java.lang.Object#new()]
…
```

### Partitions and completeness

A relation may keep its completeness per value of a key (`trace`'s, per chain, by `root`), so one partial chain doesn't make every question about the others UNKNOWN.

- A read of the whole relation is partial when any partition is.
  A binding's read is **restricted to one partition** when a top-level conjunct of the where clause equates its key with a value known before it is bound (`s.root == root`, a definition's parameter; `s.root == c.root`, an earlier binding), written with nothing but variables and attributes; it is then as complete as that partition.
  `!=`, `or` and functions don't restrict.
- **A binding is read for every row before it.**
  A source is read once for each row of the bindings before it, before the where clause is evaluated, so also for the rows the where clause then drops, and each of those reads counts towards the result's completeness.
  So a join on the key can be partial where a narrowed read is complete: below, `s` is read restricted to the chain of every step `c`, not only of the `webMvcFn` roots the where clause keeps, and the partial chains of other grammars make the result partial.
  Narrowing `s` by a shared attribute too (`s.grammar == "webMvcFn"`, next item) makes it complete, and so does binding the roots through a subquery or definition that gives only them (`from (from trace c where … select c.root) r, trace s where s.root == r`), since `s` is then read only for those rows.

  ```
  with domain spring {
      from trace c, trace s
      where c.outcome == "ROOT" and c.grammar == "webMvcFn" and s.root == c.root
      select count()

      from trace c, trace s
      where c.outcome == "ROOT" and c.grammar == "webMvcFn" and s.root == c.root and s.grammar == "webMvcFn"
      select count()
  }
  ```
  ```
  -- 1 row, partial: count()
  29  [partial]
  diagnostic WARNING TRACE_HANDED: httpClient: REST_TEMPLATE is written into Clients.restTemplate of this (p0(restTemplateBuilder).RestTemplateBuilder#rootUri("http://users-service").RestTemplateBuilder#build()), an object the method didn't allocate; the code that reads it there isn't traced, so what it does with the chain is not @ f.c.Clients#new:20
  …

  -- 1 row, complete: count()
  29
  ```
- A relation may declare attributes its partitions' rows share (a chain's steps share its `grammar`) and the rows that head each partition (a chain's `ROOT` step, present however partial the rest of the chain is).
  A top-level conjunct that equates a shared attribute with known values, or an `or` of such equalities on one attribute (`s.grammar == "httpSecurity"`), makes the read as complete as the partitions whose rows have those values.
  A conjunct equating the head's attribute with its value (`c.outcome == "ROOT"`) makes the read as complete as the relation's strategies.
- A relation may declare a scope attribute (`trace`'s `kind`), and a partition may be partial except in some of its values: a security chain that read past calls none of which can set its request matcher is partial in every kind but `SecurityMatcher`.
  A read narrowed by equalities, `or`s and `and`s to values a partition has all of is complete there.
  A kind the partition isn't said to have all of stays partial, even one no step has.
- **Problems by partition.** A diagnostic may be about one partition (`trace`'s `TRACE_*` diagnostics are each about their chain).
  A statement shows it only where a read may keep a row of that partition by the shared attributes, narrowed as above: a statement over `httpSecurity` doesn't list an `httpClient` chain's `TRACE_HANDED`.
  Where the grammars can't be told (no such conjunct, `!=`, a function of the grammar, a value that can't be determined) it shows every problem.
  Only the shared attributes narrow problem lists, not the key, head or scope.
- A relation, function, attribute, navigation, matcher or `flow` that reads partitions besides the statement's own reads declares them where it is registered (`Schema.Area#reads`), and a statement shows those partitions' problems too: a statement comparing `role(..)`s lists the `authority` chains' problems.
  Only problem lists change, and only by gaining these.

The rows and their truths are the same however the read is planned; the completeness, and the problems listed, depend on which reads the plan makes, as above.

### The code built-in

The code built-in is pure Java, read from class files: none of it knows a library.
Its relations are `type`, `method` and `field`, which list the classes `scope` chooses and their declared methods and fields; its function is `reaches(a, b)` ([below](#reachesa-b)).
The `method` relation lists no compiler-made method (bridges, lambda bodies, accessors); those show on methods reached otherwise (`c.target`, `c.method`, `m.enclosing`, a trace step's `method`).

**`Type`** (`t`): a class by binary name; as the type a declaration has (`p.type`, `m.returnType`, `f.type`) it may also be a primitive, by its keyword (`int`, `void`), or an array, as Java writes it (`java.lang.String[]`).

| Attribute | Type | Meaning |
|---|---|---|
| `name`, `simpleName`, `package` | `String` | The binary name and its parts. |
| `kind` | `String` | `CLASS`, `INTERFACE`, `ENUM`, `RECORD` or `ANNOTATION`; `MISSING` when the scan can't read it; `PRIMITIVE` or `ARRAY` for a type that is no class. |
| `origin` | `String` | `APPLICATION`, `LIBRARY`, `JDK` or `MISSING`; a primitive's is `JDK`, an array's its element class's. |
| `module` | `String` | The jar it is read from (`spring-web-6.2.1.jar`), or the application's classes; empty for the JDK and a primitive. |
| `visibility` | `Visibility` | `PUBLIC`, `PROTECTED`, `PACKAGE` (no modifier written) or `PRIVATE`, as the source declared it. |
| `public`, `protected`, `private` | `Bool` | The same, one at a time. |
| `static` | `Bool` | A nested class declared `static`, or implicitly so (a member interface, enum or record); FALSE for a top-level, inner, local or anonymous class. |
| `final`, `abstract` | `Bool` | Declared, or implicit: a record and an enum whose constants have no body are final; an interface, an annotation type and an enum with an abstract method are abstract. |
| `synthetic` | `Bool` | Written by the compiler (the class javac writes for a switch on another class's enum). |
| `sealed` | `Bool` | Its class file lists the subclasses it permits (Java 17 and later). |
| `supertype` (rows) | `Type` | Every supertype, classes and interfaces, transitively, without the class itself. Partial when the class or a supertype can't be read. |

`==` against a symbol is FALSE for a primitive, and for an array TRUE only against `Object`, `Cloneable` and `Serializable` (JLS 4.10.3), whatever the classpath; no class file is looked for.

A class's modifiers are UNKNOWN where the scan can't read it.
A nested class's `private`, `protected` and `static` are recorded only in its `InnerClasses` entry (its own flags say package-private or public), so every modifier of a nested class is read from there.
A primitive or an array has the modifiers `Class#getModifiers` gives it: `final` and `abstract`, a primitive `PUBLIC`, an array as visible as its element class, and nothing else.

**`Method`** (`m`):

| Attribute | Type | Meaning |
|---|---|---|
| `owner` | `Type` | The declaring class. |
| `name`, `descriptor` | `String` | The JVM name (`<init>` for a constructor) and descriptor. |
| `params` | `Int` | The number of parameters. |
| `returns` | `String` | The erased return type's name (`java.util.Optional`, `void`). |
| `returnType` | `Type` | The erased return type, so `m.returnType == org.reactivestreams.Publisher` is "returns a Publisher or a subtype". Its generic arguments aren't readable from text. |
| `visibility` | `Visibility` | `PUBLIC`, `PROTECTED`, `PACKAGE` (no modifier written) or `PRIVATE`; no value (UNKNOWN) where the method can't be read. |
| `public`, `protected`, `private`, `static`, `final`, `abstract`, `synchronized`, `native`, `varargs` | `Bool` | Modifiers; UNKNOWN where the method can't be read. `abstract` includes an interface's methods without a body; `final` is the method's own modifier, whatever its class's (`m.owner.final`); `varargs` is a last parameter declared `T...`. |
| `default` | `Bool` | An interface's default method: an instance method with a body, neither private nor abstract. FALSE for a class's methods. |
| `synthetic`, `bridge` | `Bool` | `synthetic` is compiler-written: a bridge, a lambda's body, an accessor (javac copies a method's annotations onto its bridges). |
| `source` | `Location` | The method. |
| `overridden` (rows) | `Method` | The supertype methods it overrides or implements, by name and descriptor as the JVM decides (JVMS 5.4.5): none static, private or a constructor, and a package-private method of another package only where a class between them overrides it and is overridden in turn; a generic method overridden through a bridge isn't listed. |
| `parameters` (rows) | `Parameter` | Its parameters, in declaration order. |
| `calls` (rows) | `CallSite` | The calls its code makes, in bytecode order. |
| `callers` (rows) | `CallSite` | The call sites in the application's code that name it. |
| `enclosing` (rows) | `Method` | For a lambda's body, the method whose code makes the lambda; none for any other method. |

A method an instruction names in a class that only inherits it (`WebClient.RequestHeadersUriSpec#uri`, declared in `UriSpec`) is read where the JVM resolves the reference (JVMS 5.4.3.3): its modifiers, parameter names and code.
A constructor only in its own class.
Matching (`c.target == A#x(..)`) is the method on the type or a subtype.

**`Field`** (`f`): `owner` (`Type`), `name` (`String`), `type` (`Type`: declared, erased), `source` (`Location`), and the rows `reads` and `writes` (`FieldAccess`): where the application's code reads (`getfield`, `getstatic`) and writes (`putfield`, `putstatic`) the field, naming it directly or through a subtype (JVMS 5.4.3.2).
Its modifiers are `visibility` (`Visibility`, as a method's) and the `Bool`s `public`, `protected`, `private`, `static`, `final`, `volatile`, `transient`, `synthetic` and `enumConstant`.
`final` includes an interface's fields, a record's components and an enum's constants; `synthetic` is a field the compiler wrote (an inner class's `this$0`, a captured local, an enum's `$VALUES`, a switch map), which the `field` relation lists too; `enumConstant` is one of an enum's constants, not its other fields.
A field an instruction names through a subtype (`a.field`) is read where the JVM resolves it, as a method is; its modifiers are UNKNOWN where a class on the way can't be read.

**`Parameter`** (`p`, from `m.parameters`), read from the descriptor (an inner class constructor's outer instance first), complete: `method` (`Method`), `index` (`Int`, from 0), `type` (`Type`, erased), `name` (`String`, as the class file records it; UNKNOWN where it records none) and `nameSource` (`METHOD_PARAMETERS` from `javac -parameters`, `LOCAL_VARIABLE_TABLE` from `javac -g`, or `NONE`).
A parameter prints as `fixture.web.GreetingController#greet(java.lang.String) param 0`.

**`CallSite`** (`c`, from `m.calls` and `m.callers`): `method` (`Method`: whose code), `target` (`Method`: what the instruction names, not what runs; Spring's resolution of it is the spring domain's `targets(c)`), `kind` (`CallKind`: `VIRTUAL`, `INTERFACE`, `SPECIAL`, `STATIC`, `NEW` for `new T(..)`, whose target is the constructor, and `LAMBDA` and `REFERENCE` for an `invokedynamic` that makes a function), `receiver` (`Receiver`: `THIS`, `FIELD`, `PARAM`, `NEW`, `RESULT` for another call's, `LOCAL` for anything else, or `STATIC` for none), followed through casts and through phis whose inputs agree, and `location` (`Location`: the instruction, with its line and offset).
Code is read in an SSA IR that class files are lifted into, where a phi merges a value's definitions at a join; see [architecture](architecture.md).

- `m.calls` reads the method's code only when a query asks.
  A **lambda** is a site of kind `LAMBDA` whose target is the synthetic method javac writes for its body; the body's calls are its target's (`c.target.calls`).
  A **method reference** is `REFERENCE`, its target the method it names, its receiver what it binds (`this::x` is `THIS`, `Authentication::getName` `STATIC`).
  Other `invokedynamic`s (string concatenation, records' methods) are no site.
  The code is the IR's, so what it normalises is normalised: a `StringBuilder` chain is a concatenation, not calls, and a pre-Java-11 `access$NNN` accessor's call is the call or field access it makes.
  Unreachable code has no sites.
  None for a method without code; partial (`UNREADABLE_CLASSES`, `UNREADABLE_CODE`) when its class or code can't be read.
- `m.callers`, outside `with domain spring`, is the call sites in the application's code whose instruction names `m`, or names it through a subtype that inherits it (a call naming an override isn't one: only dispatch reaches that), constructors only by their own class, lambda bodies' and bridges' code included, whatever the `scope`.
  Under a domain that contributes a dispatch (`with domain spring`) it is instead the call sites whose call may run `m`, as the dispatch says: the call graph `reaches` walks, reversed, so `m.callers` and `reaches` agree (see [domains](domains.md)).
  Partial where a method's code, or a supertype a reference is resolved through, can't be read.

**`FieldAccess`** (`a`): `method` (`Method`), `field` (`Field`: as the instruction names it), `kind` (`READ` or `WRITE`) and `location` (`Location`).

Nothing is read while a scan loads: `m.calls` and `m.enclosing` lift that method, or its class's methods, once per scan; `m.callers`, `f.reads` and `f.writes` build one index of every application method's call sites the first time one is read.

```
from method m
where m.returnType == org.reactivestreams.Publisher
select m.owner.simpleName, m.name, m.returnType, m.returnType === org.reactivestreams.Publisher
orderedBy m.owner.simpleName, m.name
```

```
-- 9 rows, complete, under scope App: m.owner.simpleName | m.name | m.returnType | m.returnType === org.reactivestreams.Publisher
"AuditWebFilter" | "filter" | reactor.core.publisher.Mono | FALSE
…
```

#### `reaches(a, b)`

`reaches(a, b)` is a `Bool`: whether a path of one or more calls leads from method `a`'s code to `b`.
`a` is a `Method`; `b` is a `Method` or a method reference, matched as `c.target == A#x(..)` matches a call's target: the method on that type or a subtype, any overload with `(..)`.
The Java form is `CodeFunctions.REACHES.call(m, ref)` ([Java DSL](java-dsl.md#functions-and-assumptions)).

- **A step** is a call in a method's code to a method it may run, as the dispatch in scope says, and a call reaches the method it names, as `c.target` does.
  Outside every domain the dispatch is the class hierarchy: a static, special or constructor call runs what it names, TRUE; a virtual or interface call runs that method on each concrete class the receiver may be (the class it names and its application subtypes), a library class's where a library class may be the receiver, and the body of each lambda or method reference the application makes of the interface, TRUE where that is one method and each UNKNOWN where there are several.
  The method a class runs is the one the JVM selects (JVMS 5.4.6): a private method runs itself, whatever the receiver's class, and a subclass's method of the same name and descriptor that doesn't override the method the call names (JVMS 5.4.5: beside a private method, or a package-private one of another package) never runs for it.
  Under a domain that contributes a dispatch, the domain's: under `with domain spring`, `targets(c)` ([domains](domains.md#calls-through-spring-and-flow)).
- **Also a step:** `new X(..)` to `X`'s constructor, TRUE; a lambda or method reference to its body or target, UNKNOWN, since the function object is made there and its body runs where it is called, which isn't read; a class's static initializer on its first use (a static call, a `new`, a static field), UNKNOWN, since it runs once.
- **Library methods are ends**: a path reaches one where application code on it calls it, and the walk doesn't read library code.
  A library method may still call back what it is given: an application class's overrides of the library type's other methods, which the code it inherits may call (`put` calling `removeEldestEntry`), and, for a parameter of a library interface or class, what an application implementation or a lambda of it runs (`executor.submit(task)` calling `run`); each is an UNKNOWN step.
  Not read so: a parameter declared `Object`, and reflection.
- **Truth.** TRUE where a path of TRUE steps leads to `b`, naming the shortest such path; UNKNOWN where only paths with an UNKNOWN step do, naming one and the step that made it unknown, or where the walk can't rule `b` out; FALSE only where the walk from `a` completed without reaching it.
  The walk can't rule anything out past code it can't read (a native method, an unreadable class), nor past the statement's `timeout`: such an answer is UNKNOWN and partial.
  An `AMBIGUOUS` note or an assumption the dispatch gives a step travels with the path that shows the answer.
- **Recursion** ends: each method is expanded once, and a method met first through an UNKNOWN step and later through TRUE ones is TRUE, whatever order the calls are read in.
  `reaches(m, m)` is TRUE only through a cycle.
- **No row source.** Listing what a method reaches is a join, `from method m, method n where m == X and reaches(m, n)`; a start's reach is walked once per scan, dispatch in scope and the settings that dispatch reads, and each `n` tested against it.
- A library method as `a` is UNKNOWN: its code isn't read.

On the Boot 4.2 fixture's reach application (`fixture.reach`, a scan of its own):

```
from method m
where m.owner == fixture.reach.ReachController and (m.name == "fetch" or m.name == "each" or m.name == "local")
select m, reaches(m, RestClient#get(..))
```

```
-- 3 rows, complete, under scope App: m | reaches(m, RestClient#get(..))
fixture.reach.ReachController#fetch(java.lang.String) | TRUE
    because reaches org.springframework.web.client.RestClient#get(..): fixture.reach.ReachController#fetch(java.lang.String) -> fixture.reach.Directory#lookup(java.lang.String) -> fixture.reach.Gateway#call(java.lang.String) -> org.springframework.web.client.RestClient#get() @ f.r.ReachController#fetch:35
fixture.reach.ReachController#each(java.util.List) | UNKNOWN
    because may reach org.springframework.web.client.RestClient#get(..): fixture.reach.ReachController#each(java.util.List) -> fixture.reach.ReachController#lambda$each$0(java.lang.StringBuilder, java.lang.String) -> fixture.reach.Directory#lookup(java.lang.String) -> fixture.reach.Gateway#call(java.lang.String) -> org.springframework.web.client.RestClient#get() @ f.r.ReachController#each:57
    because the step to fixture.reach.ReachController#lambda$each$0(java.lang.StringBuilder, java.lang.String) is unknown: a lambda is made here: its body runs where the function object is called, which isn't read @ f.r.ReachController#each:57
fixture.reach.ReachController#local(java.lang.String) | FALSE
```

```
from method m, method n where m == fixture.reach.ReachController#fetch(..) and reaches(m, n) select n
```

```
-- 2 rows, complete, under scope App: n
fixture.reach.Directory#lookup(java.lang.String)
    because reaches fixture.reach.Directory#lookup(java.lang.String): fixture.reach.ReachController#fetch(java.lang.String) -> fixture.reach.Directory#lookup(java.lang.String) @ …
fixture.reach.Gateway#call(java.lang.String)
    because reaches fixture.reach.Gateway#call(java.lang.String): fixture.reach.ReachController#fetch(java.lang.String) -> fixture.reach.Directory#lookup(java.lang.String) -> fixture.reach.Gateway#call(java.lang.String) @ …
```

`reaches` is a built-in function, so no definition may be named `reaches`.
General recursion stays out of the language: a definition still may not call itself (`RECURSION_NOT_SUPPORTED`).

### Library domains

Everything else is a domain's: the spring domain adds `t.annotation`, `m.annotation`, `f.annotation` and `p.annotation` (the `annotation` relation's rows for that element, with merged attributes and typed attributes such as `@PreAuthorize`'s `value`, a `Spel`), and relations and functions such as `bean`, `property`, `handler`, `trace`, `injection`, `enabled(b)`, `order(b)`, `targets(c)`, `covers(p, q)`, `binding(p)` and `role(..)`, with their assumptions and `flow`.
They are described, per domain and per area, in [domains](domains.md).

## Problem codes

A result shows each problem once, as a `diagnostic` line, sorted by code, then location, then message.
Problems are distinct on their location and message: where several share both, one line shows, at the worst severity (`ERROR` over `WARNING` over `INFO`), with that problem's code; where they share a severity and differ in code, the code first in order shows.
A location is compared as a place, not as its rendering.
A problem about one partition of a relation shows only on a statement that reads that partition (see [Partitions](#partitions-and-completeness)).

Errors in the query text are reported before anything runs, as `file:line:column: error CODE: message`, with the line and a caret under the span.
Parsing recovers per statement: after an error it skips, over bracketed text whole, to the next word that starts a statement, so one run reports one error per broken statement.
Checking reports every error it finds.
`bprobe` exits with status 1 when the query has errors.

```
le.query:1:30: error EXPECTED_EXPRESSION: There is no <= operator; write 'not a > b' for a <= b
  from method m where m.params <= 2 select m
                               ^^
```

### Syntax

| Code | Meaning |
|---|---|
| `UNEXPECTED_CHARACTER` | A character that starts no token. |
| `UNTERMINATED_STRING`, `BAD_ESCAPE` | A string not closed on its line; an escape other than `\" \\ \n \t \r`. |
| `NUMBER_TOO_LARGE` | An integer above `Long.MAX_VALUE`. |
| `EXPECTED_<TOKEN>` | A token was expected (`EXPECTED_LPAREN`, `EXPECTED_RBRACE`, `EXPECTED_SELECT`, ...): punctuation by kind, a word by its upper-case spelling. |
| `EXPECTED_NAME` | A name was expected. |
| `RESERVED_WORD` | A reserved word where a name is expected. |
| `EXPECTED_STATEMENT` | Something other than `def`, `with`, `from`, `exists`, `flow` or `assumptions` where a statement starts. |
| `EXPECTED_QUERY` | A query was expected (a definition's body, a subquery). |
| `EXPECTED_EXPRESSION` | An expression was expected; also `<=` and `>=`. |
| `EXPECTED_ATTRIBUTE` | `(` after an attribute (`f(x).y(z)`), or a dotted call on a variable (`a.value(x)`, `a.value(@X)`), which the checker reports. |
| `EXPECTED_CALL` | `!` not before a call. |
| `EXPECTED_SELECTOR` | `[...]` that is neither an index nor a slice, such as `[*]`. |
| `EXPECTED_ORDER_KEY` | An unparenthesised `or` in `orderedBy`. |
| `EXPECTED_LITERAL` | An assumption's argument that isn't a literal. |
| `EXPECTED_ASSUMPTION`, `EXPECTED_CLOSED` | An assumption was expected; `config` not followed by `closed`. |
| `EXPECTED_MEMBER` | Nothing after `#`. |
| `EXPECTED_TYPE_NAME` | `#` after something other than a type name. |
| `EXPECTED_SOURCE_OR_SINK`, `EXPECTED_ENDPOINT` | A `flow` with neither; an endpoint that isn't a method reference, call or subquery. |
| `EXPECTED_SINK` | `param` or `return` with no sink. |
| `EXPECTED_WAYPOINT` | `and` or `or` between waypoints not followed by one (`through ...` or a parenthesised group). |
| `EXPECTED_INT` | No index after `param`. |
| `RETURN_AND_PARAM` | A sink with both `return` and `param`. |
| `EXPECTED_SETTING_VALUE` | A setting's value is malformed. |
| `COMPARISONS_DONT_CHAIN` | `a == b == c`, `a < b < c`. |
| `IMPORT_AFTER_STATEMENT` | An `import` after a statement. |

### Checking

| Code | Meaning |
|---|---|
| `UNKNOWN_SYMBOL` | An `import` naming no vocabulary symbol or package of them. |
| `UNKNOWN_RELATION`, `UNKNOWN_FUNCTION`, `UNKNOWN_SETTING`, `UNKNOWN_ASSUMPTION`, `UNKNOWN_TYPE` | No such name here; if a domain out of scope has it, the message says which to bring in. |
| `UNKNOWN_NAME`, `UNKNOWN_ANNOTATION` | A type name or `@Name` that no symbol matches. |
| `AMBIGUOUS_NAME` | A simple name two symbols have, or a name two domains in scope register; the message lists each spelling. |
| `NAME_TAKEN` | A definition named as a built-in, `count`, or a name a domain in scope registers. |
| `SETTING_VALUE` | A value a setting doesn't accept, an unknown domain, a bare non-`Bool` setting. |
| `DUPLICATE_SETTING` | A setting twice in one `with`. |
| `NO_SUCH_ATTRIBUTE` | No such attribute; also a qualifier that can have no value on any row, and a navigation, variant or family attribute of a domain out of scope. |
| `NEEDS_NARROWING` | A typed attribute of a variable no where clause narrowed, or not to the qualifier's annotation, or one some members of its union lack; the same for a variant's attribute. |
| `MIXED_TYPES` | An attribute that union members declare with different types. |
| `UNKNOWN_VARIANT` | A discriminator compared with, or a grammar qualifier naming, a variant no row can be. |
| `UNKNOWN_CONSTANT` | A string, compared with an enum value or given for an enum parameter, that names none of its constants. |
| `TYPE_MISMATCH` | Operand or argument types that don't fit. |
| `ARGUMENT_COUNT` | A call with the wrong number of arguments. |
| `MISPLACED_SPREAD` | A spread outside a select's columns and keys and a binding's source. |
| `NOT_A_RELATION` | A definition or other non-relation bound without being called. |
| `NOT_A_VALUE`, `NOT_ROWS` | A multi-valued attribute read as a value; a single-valued one bound as rows. |
| `SUBQUERY_COLUMNS`, `DEFINITION_COLUMNS` | A bound subquery, or a row-returning definition, that doesn't select exactly one column. |
| `NOT_GROUPED`, `MISPLACED_COUNT` | A column or key of a grouped select that is no `groupedBy` key or `count()`; `count()` elsewhere. |
| `DUPLICATE_VARIABLE`, `DUPLICATE_DEFINITION` | A name bound or defined twice. |
| `DUPLICATE_ASSUMPTION` | Two assumptions with one intent key in a statement or configuration. |
| `DUPLICATE_ASSUMPTIONS`, `UNKNOWN_ASSUMPTIONS` | A configuration declared twice; one never declared. |
| `ASSUMPTION_ARGUMENTS` | An assumption's arguments aren't literals of the right type or number. |
| `ASSUMING_NOT_TOP_LEVEL`, `ASSUMING_IN_DEFINITION` | `assuming` on a subquery or in a definition. |
| `RECURSION_NOT_SUPPORTED` | A definition that calls itself. |
| `NO_FLOW` | No domain in scope says what `flow` means. |
| `FLOW_SUBJECT`, `FLOW_PARAM` | A subject that is neither a field nor a class; `param n` or `return` on a sink of parameters. |
| `TYPE_MISMATCH` (waypoint) | A `through` that selects neither `Method`s nor `CallSite`s (parameters included). |
| `WAYPOINT_NAME_UNBOUND` | A waypoint named (`as n`) in a flow no `from` binds directly (a bare `flow`, a definition's body), or under a domain whose flow rows don't say which call crossed each waypoint. |
| `UNKNOWN_FILE`, `UNKNOWN_DEFINITION`, `IMPORTED_ERRORS`, `IMPORT_CYCLE` | `import def` problems (see [Importing definitions](#importing-definitions-from-another-file)). |
| `INVALID_REGEX` | A literal pattern given to `matches` that isn't a Java regular expression. |
| `LITERAL_CLASS_ABSENT` (warning) | A literal class name the scan has no class for. |
| `UNUSED_ASSUMPTIONS` (warning) | A configuration no `with` switches on. |
| `UNKNOWN_AUTOCONFIGURATION` (warning) | An auto-configuration name no registration file on the classpath lists. |

### Running

The engine's own:

| Code | Severity | Meaning |
|---|---|---|
| `AMBIGUOUS_SHORTHAND` | error | `a.text` on an annotation with more than one attribute. |
| `NO_BODY` | warning | A relation or function with no body for the scan's version of a library. |
| `LIBRARY_ABSENT` | warning | A function whose library isn't on the classpath. |
| `HYPOTHETICAL_VERSION` | warning | `assuming version(..)` contradicts the scanned version. |
| `UNVERIFIED_VERSION` | info | The scan can't tell whether a relation's strategies apply to it. The scan's vocabulary also records it, with the same code, when it can't tell which of a symbol's spellings the scanned versions have and so tries them all; that one stays on the symbol's resolution and is in no statement's diagnostics. |
| `STOPPED_AT_MATCH` | info | An `exists` stopped at its first TRUE row. |
| `TIMEOUT` | warning | The statement stopped at its `timeout`; the rows it finished are its result, partial (see [Settings](#settings)). |
| `STACK_OVERFLOW` | warning | The statement ran out of Java stack; the rows it found before are its result, partial, and an `exists` with no TRUE row is `UNKNOWN`. Other statements are unaffected. |
| `STRATEGY_FAILED` | error | A fact strategy threw; its relation's rows are partial. |
| `RELATION_CYCLE` | error | Relations whose strategies read each other; the rows are partial. |

The code built-in's and `flow`'s:

| Code | Meaning |
|---|---|
| `SCOPE_UNMATCHED` | The `scope` matches no class. |
| `UNREADABLE_CLASSES`, `UNREADABLE_CODE` | A class, or a method's code, can't be read or lifted; what depends on it is partial. |
| `NO_CODE_INDEX` | The scan has no index of the application's code to read call sites from. |
| `FLOW_CUT`, `FLOW_UNMODELLED`, `FLOW_CYCLE` | Why a `flow` result is partial (see [`flow`](#flow)). |
| `TIMEOUT` (warning, from `flow`) | A `flow` reached the statement's `timeout`: the routes found before it, shortest first, are the result, partial (see [Routes and waypoints](#routes-and-waypoints)). |
| `SUMMARY_CYCLE` | A recursion cycle of methods didn't settle in 12 rounds of summaries, so the calls inside it are unanswered (info); a `flow` that reads what one returned is partial (see [`flow`](#flow)). |
| `SUMMARY_DEPTH` | A recursion cycle longer than 256 methods, or than the summaries a caller's thread with a small stack holds (the message says so): summaries nest that deep inside it, so its calls past that are unanswered (info); a `flow` that reads what one returned is partial. |

The spring domain's include `TRACE_HANDED`, `TRACE_UNFIXED`, `TRACE_CUT` and `TRACE_DROPPED` (warnings, each making its chain partial), `TRACE_READ_PAST` (info) and `TRACE_UNREAD_MATCHER` (warning); `UNREADABLE_ANNOTATIONS` and `MALFORMED_SPEL` from `annotation`; `PATH_PREFIX_UNREAD`, `ROUTER_UNREAD` and `CUSTOMIZER_UNREAD`; `PROPERTY_DEPRECATED` and `PROPERTY_REMOVED` from the config files.
They are explained with the relations that report them in [domains](domains.md).

### Loading a scan

The engine records these while it reads the classes (with the scan, or on a method's lifted code), not as a statement's diagnostics; `bprobe` doesn't print them (see [limitations](limitations.md)).
The archive and classpath codes (`NO_CLASSPATH_INDEX`, `UNREADABLE_ARCHIVE`, `NO_APPLICATION_CLASSES`, `PROVIDED_LIBRARIES_SKIPPED`, `MISSING_INPUT`) are described in [the CLI](cli.md).

| Code | Severity | Meaning |
|---|---|---|
| `DUPLICATE_CLASS` | warning | A class is in two sources, at least one the application's; the first on the classpath hides the other. |
| `DUPLICATE_LIBRARY_CLASSES` | info | Classes are in more than one library; the first on the classpath wins (one line for all of them). |
| `UNREADABLE_CLASS` | warning | A class file can't be parsed; the class is treated as missing. |
| `PLATFORM_DETECTORS` | info | More than one platform detector recognised the input: which one decided, and the others set aside. |
| `NO_PLATFORM` | warning | No platform detector is installed or recognised the input; the scan has a bare platform, with no components or versions. |
| `NO_FIXPOINT` | warning | A method's dataflow was still changing after its last pass. |
| `LIFT_FAILED` | warning | A method's code couldn't be lifted; it has no body. |
| `UNSUPPORTED_BYTECODE` | warning | A method's bytecode has a shape the lifter doesn't support (an inconsistent stack, say); its body is empty. |
| `OPAQUE_INVOKEDYNAMIC` | info | An `invokedynamic` whose bootstrap isn't a lambda, string concatenation, a record's methods or a pattern `switch`; its result is opaque. |
| `BAD_ALIAS` | warning | An `@AliasFor` names neither another annotation nor an attribute. |
| `ALIAS_CONFLICT` | warning | Aliased attributes are given different values, which Spring rejects. |
