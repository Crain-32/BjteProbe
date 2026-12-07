# The `bprobe` command line

`bprobe` runs a query file on one or more compiled applications and prints the results, as text or as JSON lines.
With `--tui` it is a full-screen editor that keeps the applications loaded and runs statements on them as you write.

For the query language itself, see [the query language](query-language.md) and [writing queries](writing-queries.md).

## Building it

```sh
$ ./gradlew :cli:bprobe            # writes cli/build/bprobe; ./gradlew build builds it too
$ cli/build/bprobe --version
bprobe 0.1.0-SNAPSHOT
includes Lanterna 3.1.5 (LGPL-3.0), SnakeYAML 2.7 (Apache-2.0); see META-INF/licenses
```

`cli/build/bprobe` is one executable file: a short shell script in front of a runnable jar.
It needs JDK 25.
Copy it anywhere on your `PATH`; `java -jar cli/build/bprobe …` works too.
The bundled libraries and their licenses are listed in [THIRD-PARTY.md](../THIRD-PARTY.md); the license texts are inside the executable under `META-INF/licenses/`.

## Usage

```
$ bprobe --help
Usage: bprobe --sources <path>... [options]

Runs a query file on each source and prints the results.

  --sources <path>...      what to scan, one scan per path, in order:
                             a Spring Boot jar or war (with its libraries),
                             a .classpath file (classes=, resources= and lib= lines),
                             or a class directory or plain jar (classes only)
                           each scan is named by the file's stem (employee-service.jar -> employee-service)
  --query-file <file>      the query file; without it, the query is read from standard input
  --output-file <file>     where to write the output; without it, standard output
  --output-format <fmt>    text (the default) or jsonl
  --path <dir>             where `import def ... from "f.query"` looks after the query file's directory
                             (the working directory for standard input); may be repeated
  --with '<settings>'      settings for every statement: --with 'domain spring, flowDepth 32'
  --assume '<assumptions>' assumptions for every statement: --assume 'profiles("prod"), config closed'
  --timeout <seconds>      how long each statement may run before it stops with the rows it has
                             (default 60, 0 for no limit); the same as --with 'timeout <seconds>'
  --verbosity <level>      how call sites and places print: short (the default) or full;
                             overrides the query's own `with verbosity`
  --tui                    the full-screen front end
  --no-index               with --tui, no background call-site indexing
  --help                   this text
  --version                the version

Exit status: 0 it ran, 1 the query has errors, 2 a usage or I/O error, 3 an internal error.
```

A first run, on a `.classpath` file for a Spring Boot 4.2 application:

```
$ cat beans.query
with domain spring {
    from bean b where b.name == "greetingController" select b, b.name, b.source
    exists bean b where b.name == "greetingController"
}
$ bprobe --sources boot-4.2.classpath --query-file beans.query
from bean b
where b.name == "greetingController"
select b, b.name, b.source
-- 1 row, complete: b | b.name | b.source
greetingController | "greetingController" | fixture.web.GreetingController

exists bean b
where b.name == "greetingController"
-- TRUE, complete
diagnostic INFO STOPPED_AT_MATCH: exists stopped at its first TRUE row: the rows after it weren't read, so their completeness and diagnostics aren't in this result @ -
```

The flags in detail:

- **`--sources <path>...`** takes every argument up to the next flag.
  Each path is one scan; the query runs on each in that order ([Sources](#sources)).
- **`--query-file <file>`**: the query.
  Without it, the query is read from standard input (`bprobe --sources app.jar < q.query`); if standard input is a terminal, that is a usage error.
- **`--output-file <file>`**: where the output goes, created or truncated; without it, standard output.
  Output is always UTF-8.
  It may not be a file the run reads (the query file, a source, or an entry of a `.classpath` file).
- **`--output-format text|jsonl`**: [Output](#output).
- **`--path <dir>`**, repeatable: where imports look after the importing file's directory ([Imports](#imports-and---path)).
  A directory that doesn't exist is a usage error (exit 2): `bprobe: --path: no such directory: lib2 (see bprobe --help)`.
- **`--with '<settings>'`** and **`--assume '<assumptions>'`**: settings and assumptions for every statement ([below](#--with-and---assume)).
- **`--timeout <seconds>`**: how long each statement may run, 60 by default and 0 for no limit; the same as adding `timeout <seconds>` to `--with` (both at once is `DUPLICATE_SETTING`).
  A statement that reaches it stops with the rows it had, partial, with a `TIMEOUT` warning, and the run carries on with the next statement; the exit status is still 0:

  ```
  $ bprobe --sources boot-4.2.classpath --query-file long.query --timeout 2
  from method m, method n, method o
  where endsWith(o.name, "#")
  select m
  -- 0 rows, partial, under scope App, timeout 2: m
  diagnostic WARNING TIMEOUT: the statement stopped after 2 s, its timeout: the rows after these weren't read, so their completeness and diagnostics aren't in this result @ -
  ```

- **`--verbosity short|full`**: how every result shows call sites and the places evidence names, whatever the query's own `with verbosity` says ([verbosity](query-language.md#settings)); unlike `--timeout`, it isn't a setting given to `--with`, which a query's own block would override.
  The TUI shows its results the same way.
  JSON output (`--output-format jsonl`) is always full.
- **`--tui`**: the full-screen front end ([The TUI](#the-tui)).
  **`--no-index`** turns off its background indexing; the one-shot command accepts it and ignores it.
- **`--help`** and **`--version`** print and exit 0, whatever else is on the line.

Every flag but `--path` may be given once.
An unknown flag, a repeated flag, a stray argument, a flag with no value and an empty value are usage errors.
`--flag=value` is not accepted; write `--flag value`.
A value that starts with `--` is read as the next flag:

```
$ bprobe --sources boot-4.2.classpath --query-file=beans.query
bprobe: unknown flag --query-file=beans.query (see bprobe --help)
$ bprobe --sources boot-4.2.classpath --query-file --with
bprobe: --query-file needs a file (see bprobe --help)
```

## Sources

Each `--sources` path is one scan, named by its file name without the last extension (a directory by its whole name).

| Path | Read as | Libraries | Scan name |
|---|---|---|---|
| A Spring Boot jar (it has `BOOT-INF/`), or a Boot war (it has `WEB-INF/lib/` and `WEB-INF/classpath.idx`) | The application classes, then the nested library jars in `classpath.idx` order | Complete: the archive's own | `shop-app.jar` → `shop-app` |
| Any other war (named `.war`, or with `WEB-INF/classes/`, `WEB-INF/lib/` or `WEB-INF/web.xml`) | `WEB-INF/classes/`, then each `WEB-INF/lib/*.jar` in name order | Incomplete: the servlet container brings its own jars | `shop.war` → `shop` |
| A `.classpath` file | Its `classes=`, `resources=` and `lib=` lines ([below](#the-classpath-file)) | Complete when it has `lib=` lines | `boot-4.2.classpath` → `boot-4.2` |
| A directory, or any other jar | Classes only | Unknown | `build/classes/java/main` → `main` |

"Libraries complete" means the scan holds everything the application runs with, so a class that isn't there is absent.
When they are incomplete or unknown, an answer that depends on a missing class is UNKNOWN rather than FALSE.
The same question on the same application, read four ways:

```
$ cat servlet.query
with domain spring { exists webApplicationType w where w.type == "SERVLET" }
$ bprobe --sources shop-app.jar boot-4.2.classpath build/classes/java/main --query-file servlet.query
== shop-app ==
exists webApplicationType w
where w.type == "SERVLET"
-- TRUE, complete
    because Boot deduces SERVLET from the classpath (Servlet present, ConfigurableWebApplicationContext present, …) @ o.s.b.WebApplicationType#deduce
…
== boot-4.2 ==
…
-- TRUE, complete
…
== main ==
exists webApplicationType w
where w.type == "SERVLET"
-- UNKNOWN, complete  assuming version("spring-boot", "[3.0,4.0.1)"), version("spring-boot", "[4.0.1,)")
    because Boot deduces SERVLET from the classpath (DispatcherHandler maybe present, DispatcherServlet maybe present, …), if what isn't known allows @ o.s.b.WebApplicationType#deduceFromClasspath
…
diagnostic INFO UNVERIFIED_VERSION: The scan can't tell whether [platform.web-application-type.3.0, platform.web-application-type.4.0.1] apply to webApplicationType, so their rows are UNKNOWN and say what they assume @ -
$ bprobe --sources shop.war --query-file servlet.query      # a war without the servlet container's jars
exists webApplicationType w
where w.type == "SERVLET"
-- UNKNOWN, complete
    because Boot deduces SERVLET from the classpath (Servlet maybe present, ConfigurableWebApplicationContext present, …), if what isn't known allows @ o.s.b.WebApplicationType#deduce
```

Details:

- **A war for a servlet container**: only entries directly under `WEB-INF/lib/` ending in `.jar` are libraries, as a container reads them.
  A jar in it that can't be read is skipped (`UNREADABLE_ARCHIVE`, a warning) and the rest still load.
  A war with no classes under `WEB-INF/classes/` is noted (`NO_APPLICATION_CLASSES`).
  A jar that merely holds something under `WEB-INF/` (web resources, say) is not a war: it is read as classes only.
- **`WEB-INF/lib-provided/`** (a Spring Boot executable war's jars that the container would provide): a Boot war with `classpath.idx` reads them as libraries, as `java -jar` runs it.
  A war without `classpath.idx` doesn't (`PROVIDED_LIBRARIES_SKIPPED`, info).
- **A Boot jar without `classpath.idx`** (Boot before 2.3) reads its libraries in name order (`NO_CLASSPATH_INDEX`).
- The codes above, and `MISSING_INPUT` below, are diagnostics the engine records with the scan.
  `bprobe` doesn't print them, in text, jsonl or the TUI, so such a scan's results still read as complete (see [limitations](limitations.md)).
- **Two sources with the same name**, a missing or unreadable path, or a file that is neither a directory, a `.classpath` file nor a zip, are usage errors before anything loads:

  ```
  $ bprobe --sources boot-4.2.classpath a/boot-4.2.classpath --query-file beans.query
  bprobe: --sources: …/boot-4.2.classpath and …/a/boot-4.2.classpath would both be the scan 'boot-4.2'; each scan is named by its file's stem, so rename one (see bprobe --help)
  $ bprobe --sources gone.jar --query-file beans.query
  bprobe: --sources: no such file or directory: gone.jar (see bprobe --help)
  ```

- The scans run one at a time: each is loaded, queried and closed before the next.

### The `.classpath` file

A text file, one `key=path` per line, that names one application's classes and the libraries it runs with:

```
# comments and blank lines are skipped
classes=build/classes/java/main          a class directory or jar of application code; several may be joined with ':'
resources=build/resources/main           application resources (read as application code, as Boot does)
lib=/home/me/.m2/.../spring-web-7.0.jar  a library jar or class directory, in classpath order
```

- A relative path is relative to the `.classpath` file's directory.
  Leading and trailing blanks, a byte order mark and CRLF line ends are ignored.
  `classes=` entries are joined with the platform's path separator (`:`, or `;` on Windows).
- With at least one `lib=` line the libraries are complete; with none, the scan is classes only.
- A `classes=` or `resources=` path that doesn't exist is skipped (the engine records `MISSING_INPUT`, which `bprobe` doesn't print).
  A `lib=` path that doesn't exist is an error, since the libraries would be claimed complete without it.
- Any other key, a line with no `=`, or a key with no path is an error naming the file and line:

  ```
  $ bprobe --sources bad.classpath --query-file beans.query
  bprobe: …/bad.classpath:2: unknown key 'libs'; a .classpath has classes=, resources= and lib= lines (see bprobe --help)
  ```

### Making one for your build

**Gradle.** The runtime classpath of the `main` source set is what the application runs with.
A task in your `build.gradle.kts` can write it (it is configuration-cache compatible):

```kotlin
// Writes build/bprobe.classpath: the main source set's classes and resources, then its runtime libraries.
val bprobeClasspath by tasks.registering {
    val main = sourceSets.main.get()
    val classes = main.output.classesDirs
    val resources = main.output.resourcesDir!!
    val libraries: FileCollection = configurations.runtimeClasspath.get()
    val out = layout.buildDirectory.file("bprobe.classpath")
    dependsOn(main.output)
    inputs.files(libraries)
    outputs.file(out)
    doLast {
        val lines = classes.files.map { "classes=$it" } + "resources=$resources" + libraries.files.map { "lib=$it" }
        out.get().asFile.writeText(lines.joinToString("\n", postfix = "\n"))
    }
}
```

```
$ ./gradlew -q bprobeClasspath
$ head -3 build/bprobe.classpath
classes=…/demo/build/classes/java/main
resources=…/demo/build/resources/main
lib=…/.gradle/caches/modules-2/files-2.1/org.springframework.boot/spring-boot-starter-webmvc/4.2.0/…/spring-boot-starter-webmvc-4.2.0.jar
$ bprobe --sources build/bprobe.classpath --query-file handlers.query
from handler h
select h.method, h.patterns, h.httpMethods
-- 1 row, complete: h.method | h.patterns | h.httpMethods
demo.DemoApplication#hello() | ["/hello"] | ["GET"]
```

**Maven, or any other build.** Write the same three kinds of line: `classes=` for the compiled classes directory (`target/classes`), `resources=` if resources are copied elsewhere, and one `lib=` per runtime dependency jar, in classpath order.
If your build produces a Spring Boot jar or war, you can pass that instead and skip the file.

## Imports and `--path`

`import def a from "f.query"` resolves relative to the directory of the file that writes it, then in each `--path` directory in order.
For the query itself that is the query file's directory, or the working directory when the query comes from standard input.
Nothing is imported implicitly.

```
$ cat lib/shared.query
with domain spring {
    def named(n: String) = from bean b where b.name == n select b
}
$ cat q/main.query
import def named from "shared.query"
with domain spring {
    from named("greetingController") b select b.name, b.class
}
$ bprobe --sources boot-4.2.classpath --query-file q/main.query
q/main.query:1:1: error UNKNOWN_FILE: There is no query file shared.query
  import def named from "shared.query"
  ^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^
q/main.query:3:10: error UNKNOWN_FUNCTION: There is no function or definition named named
      from named("greetingController") b select b.name, b.class
           ^^^^^^^^^^^^^^^^^^^^^^^^^^^
$ bprobe --sources boot-4.2.classpath --query-file q/main.query --path lib
from named("greetingController") b
select b.name, b.class
-- 1 row, complete: b.name | b.class
"greetingController" | fixture.web.GreetingController
```

A file imported from a `--path` directory resolves its own imports from its own directory first, then the `--path` directories; it never searches the query file's directory unless that is one of them.
One file reached by two names (`../a/x.query`, a symbolic link) is one file; a cycle of imports is an `IMPORT_CYCLE` error.
Messages name each file as its import wrote it.

## `--with` and `--assume`

`--with` takes a setting list and `--assume` an assumption list, written as in the language (`with …` and `assumptions <name> = …`).
They apply to every statement in the file, as if the file's statements were wrapped like this:

```
<the file's imports>
with domain <every domain the file names> {
    assumptions <cli> = <--assume>
    with assumptions <cli>, <--with> {
        <the file's statements>
    }
}
```

The configuration from `--assume` is named `<cli>`, a name a query file can't write, so it never clashes with one the file declares.
The file's own `with` and `assumptions` still apply, nested inside: an inner `with` overrides a setting, and of two assumptions on the same key the nearest wins.
The result header shows what is in force:

```
$ cat props.query
with domain spring {
    def boot() = from component c where c.name == "spring-boot" select c
    from boot() c select propertyValue("fixture.users-endpoint"), propertyValue("fixture.feature")
}
$ bprobe --sources boot-4.2.classpath --query-file props.query
from boot() c
select propertyValue("fixture.users-endpoint"), propertyValue("fixture.feature")
-- 1 row, complete: propertyValue("fixture.users-endpoint") | propertyValue("fixture.feature")
"http://users-service/users" | "off"  [UNKNOWN]
    because fixture.users-endpoint reads fixture.users-url, which is set by a profile-specific document, and the runtime decides which profiles are active @ build/resources/main!/application.yml:12
$ bprobe --sources boot-4.2.classpath --query-file props.query --assume 'profiles("staging"), config closed'
from boot() c
select propertyValue("fixture.users-endpoint"), propertyValue("fixture.feature")
-- 1 row, complete, assumptions <cli> = profiles("staging"), config closed: propertyValue("fixture.users-endpoint") | propertyValue("fixture.feature")
"http://users-service.staging/users" | "off"  assuming profiles("staging")
```

```
$ bprobe --sources boot-4.2.classpath --query-file calls.query --with 'flowDepth 32'
from method m, m.calls c
where m == fixture.proxies.OrderService#announce(..)
select c.target, targets(c), proxied(c)
-- 1 row, complete, under scope App: c.target | targets(c) | proxied(c)
…
```

- **Domains.** `--assume` is declared inside every domain the file names in its `with domain` blocks, so an assumption such as `config closed` works when the file says `with domain spring { … }`.
  A file that names no domain needs `--with 'domain spring'`; the error says so:

  ```
  $ bprobe --sources boot-4.2.classpath --query-file nodomain.query --assume 'config closed'
  nodomain.query:1:6: error UNKNOWN_RELATION: There is no relation named bean here: bean is in domain spring (spring.beans): add 'with domain spring'
  …
  <--assume>:1:1: error UNKNOWN_ASSUMPTION: There is no assumption named config closed here: config closed is in domain spring (spring.environment): pass --with 'domain spring', or name the domain in the query file: with domain spring { ... }
    config closed
    ^^^^^^^^^^^^^
  ```

  With `--assume`, a statement outside the file's `with domain` blocks also runs with those domains in scope.
- **The flags are parsed, never spliced in as text.** A syntax error in a flag is a usage error (exit 2); a type error (an unknown setting, an argument of the wrong type) is a query error (exit 1), reported against the flag:

  ```
  $ bprobe --sources boot-4.2.classpath --query-file beans.query --with 'domain spring } from bean b select b'
  bprobe: <--with>:1:15: error EXPECTED_EOF: Expected the end of the input after the settings, found '}' (see bprobe --help)
  $ bprobe --sources boot-4.2.classpath --query-file beans.query --with 'flowDepth 32, nosuch 3'
  <--with>:1:15: error UNKNOWN_SETTING: There is no setting named nosuch
    flowDepth 32, nosuch 3
                  ^^^^^^^^
  ```

## Output

The query runs on each scan in turn, in `--sources` order.
Each scan is separate: a statement reads one scan, so there are no joins across scans.

### text

What the engine renders for each result: the run's warnings first, then for each statement its text, its header line (`-- 1 row, complete, under scope App: columns`), its rows with each row's evidence (`because …`) and assumptions (`assuming …`), and the statement's diagnostics.
With more than one source, a `== <scan> ==` line comes before each scan's output, with a blank line between scans (see [Sources](#sources) for an example).
A row's labels: `[UNKNOWN]` when it may not hold, `[AMBIGUOUS]` when Spring's choice depends on what the scan can't decide, `[partial]` when the row may be incomplete.

### jsonl

One JSON object per line, UTF-8, each with `"kind"` and `"scan"`.
Per scan, in order:

1. a `warning` line for each of the run's warnings;
2. for each statement: a `statement` line, a `row` line per row, and a `summary` line;
3. or, when the query has errors, an `error` line for each error and a `warning` line for each of its warnings, and nothing else.

| Line | Fields, always present, in this order |
|---|---|
| `warning` | `kind`, `scan`, `severity` (`warning`), `code`, `location` (`file:line:col`, or a name), `message` |
| `statement` | `kind`, `scan`, `index` (from 0, per scan), `query` (the statement's canonical text), `columns`, `types`, `settings` (name → value), `configurations` (name → the assumptions of it in force) |
| `row` | `kind`, `scan`, `index`, `values` (in column order), `truth` (`TRUE` or `UNKNOWN`), `completeness` (`complete` or `partial`), `ambiguous`, `evidence` (as text prints it after `because`), `assumptions` (as text prints it after `assuming`) |
| `summary` | `kind`, `scan`, `index`, `rows`, `completeness`, `diagnostics` (each `{"severity", "code", "location", "message"}`) |
| `error` | `kind`, `scan` (`null` for a syntax error, found before any scan loads), `severity`, `code`, `location`, `message` |

**Values**: an entity is `{"id": "…", "text": "…"}`, where `text` is what text output prints and `id` is stable for that entity in that scan; the same entity has a different `id` in another scan, so join scans' outputs on `text`.
Strings and numbers are JSON strings and numbers; an enum constant is its name (`"INTERFACE"`); a `Bool` is `true` or `false`; a list is an array; an UNKNOWN value is `null`.
A truth statement (`exists`, a `flow` without `select`) has one column, `truth`, of type `Truth`, and one row whose value is `"TRUE"`, `"UNKNOWN"` or `"FALSE"`.

The `beans.query` run above, as jsonl:

```
$ bprobe --sources boot-4.2.classpath --query-file beans.query --output-format jsonl
{"kind":"statement","scan":"boot-4.2","index":0,"query":"from bean b\nwhere b.name == \"greetingController\"\nselect b, b.name, b.source","columns":["b","b.name","b.source"],"types":["Bean","String","Location"],"settings":{},"configurations":{}}
{"kind":"row","scan":"boot-4.2","index":0,"values":[{"id":"bean:10480fc70f7267ab","text":"greetingController"},"greetingController",{"id":"location:e04d423e7f59c84c","text":"fixture.web.GreetingController"}],"truth":"TRUE","completeness":"complete","ambiguous":false,"evidence":[],"assumptions":[]}
{"kind":"summary","scan":"boot-4.2","index":0,"rows":1,"completeness":"complete","diagnostics":[]}
{"kind":"statement","scan":"boot-4.2","index":1,"query":"exists bean b\nwhere b.name == \"greetingController\"","columns":["truth"],"types":["Truth"],"settings":{},"configurations":{}}
{"kind":"row","scan":"boot-4.2","index":1,"values":["TRUE"],"truth":"TRUE","completeness":"complete","ambiguous":false,"evidence":[],"assumptions":[]}
{"kind":"summary","scan":"boot-4.2","index":1,"rows":1,"completeness":"complete","diagnostics":[{"severity":"info","code":"STOPPED_AT_MATCH","location":"-","message":"exists stopped at its first TRUE row: the rows after it weren't read, so their completeness and diagnostics aren't in this result"}]}
```

A list, a `Bool` and an ambiguous row, with the settings the answer depends on:

```
$ bprobe --sources boot-4.2.classpath --query-file calls.query --output-format jsonl
{"kind":"statement","scan":"boot-4.2","index":0,"query":"from method m, m.calls c\nwhere m == fixture.proxies.OrderService#announce(..)\nselect c.target, targets(c), proxied(c)","columns":["c.target","targets(c)","proxied(c)"],"types":["Method","List<Method>","Bool"],"settings":{"scope":"App"},"configurations":{}}
{"kind":"row","scan":"boot-4.2","index":0,"values":[{"id":"method:21eb25a45e71d457","text":"fixture.proxies.Channel#send(java.lang.String)"},[{"id":"method:eb3485bb79f96bf6","text":"fixture.proxies.MailChannel#send(java.lang.String)"},{"id":"method:1b64fbf19dc94e91","text":"fixture.proxies.SmsChannel#send(java.lang.String)"}],false],"truth":"TRUE","completeness":"complete","ambiguous":true,"evidence":["AMBIGUOUS: 2 beans could be injected into OrderService.channel (mailChannel, smsChannel); which one serves the call depends on their conditions @ …", …],"assumptions":[]}
{"kind":"summary","scan":"boot-4.2","index":0,"rows":1,"completeness":"complete","diagnostics":[]}
```

A configuration from `--assume`:

```
$ bprobe --sources boot-4.2.classpath --query-file props.query --assume 'profiles("staging")' --output-format jsonl
{"kind":"statement","scan":"boot-4.2","index":0,"query":"from boot() c\nselect propertyValue(\"fixture.users-endpoint\"), propertyValue(\"fixture.feature\")","columns":["propertyValue(\"fixture.users-endpoint\")","propertyValue(\"fixture.feature\")"],"types":["String","String"],"settings":{},"configurations":{"<cli>":["profiles(\"staging\")"]}}
…
```

Errors, a syntax error (before any scan) and a type error (on a scan).
The errors also go to standard error, as in text:

```
$ echo 'with domain spring { from bean b where select b.nam }' | bprobe --sources boot-4.2.classpath --output-format jsonl
<stdin>:1:40: error RESERVED_WORD: Expected an expression, found the reserved word 'select'
  with domain spring { from bean b where select b.nam }
                                         ^^^^^^
{"kind":"error","scan":null,"severity":"error","code":"RESERVED_WORD","location":"<stdin>:1:40","message":"Expected an expression, found the reserved word 'select'"}
$ echo 'with domain spring { from bean b select b.nam }' | bprobe --sources boot-4.2.classpath --output-format jsonl
<stdin>:1:41: error NO_SUCH_ATTRIBUTE: Bean has no attribute nam; it has id, name, kind, class, type, factoryMethod, declaredBy, mode, source
  with domain spring { from bean b select b.nam }
                                          ^^^^^
{"kind":"error","scan":"boot-4.2","severity":"error","code":"NO_SUCH_ATTRIBUTE","location":"<stdin>:1:41","message":"Bean has no attribute nam; it has id, name, kind, class, type, factoryMethod, declaredBy, mode, source"}
```

## Exit codes

| Code | Meaning |
|---|---|
| 0 | It ran. |
| 1 | The query has parse or type errors. Each goes to standard error as `file:line:col: error CODE: message`, the line and a caret, and so does each warning; in jsonl each is also an `error` (or `warning`) line in the output. |
| 2 | A usage or I/O error: a bad flag, a missing source, an unreadable or non-UTF-8 query or `.classpath` file, an output file the run reads. One line on standard error: `bprobe: <what> (see bprobe --help)`. |
| 3 | An internal error in `bprobe` or the engine (a bug): `bprobe: internal error: …`, or `bprobe: internal error on scan <name>: …` while a scan's statements run, and a stack trace. |

A syntax error stops before any scan loads.
A type error stops at the first scan where it is found (some checks need the scan); the scans before it have printed their output.
The query file is named in messages as given on the command line (`q/main.query:1:1`); standard input is `<stdin>`.

```
$ bprobe --sources boot-4.2.classpath --query-file nope.query
bprobe: --query-file: no such file: nope.query (see bprobe --help)                     # exit 2
$ bprobe --sources boot-4.2.classpath --query-file latin.query
bprobe: latin.query is not UTF-8 text (see bprobe --help)                              # exit 2
$ bprobe --sources boot-4.2.classpath --query-file beans.query --output-file beans.query
bprobe: --output-file: beans.query is …/beans.query, which this run reads (see bprobe --help)   # exit 2
$ bprobe --sources boot-4.2.classpath                    # standard input is a terminal
bprobe: no query: give --query-file, or pipe the query to standard input (see bprobe --help)   # exit 2
$ bprobe --sources boot-4.2.classpath --query-file deep.query     # 200,000 nested parentheses
bprobe: internal error: java.lang.StackOverflowError
java.lang.StackOverflowError
	at dev.crain.bjteprobe.query.text.Parser.peek(Parser.java:1009)
…                                                                                      # exit 3
```

## JVM options

`$JAVA_HOME` picks the JVM (`$JAVA_HOME/bin/java`; else `java` on the `PATH`), which must be JDK 25.
`$BPROBE_OPTS` passes options to it:

```sh
$ BPROBE_OPTS='-Xmx2g' bprobe --sources app.jar --query-file q.query
```

`./gradlew build` (or `./gradlew :cli:bprobeAot`) also writes `cli/build/bprobe.aot`, an ahead-of-time cache that shortens the JVM's start.
The executable uses `<itself>.aot` when it exists and your options (`$BPROBE_OPTS`, `$JDK_JAVA_OPTIONS`, `$JAVA_TOOL_OPTIONS`, `$_JAVA_OPTIONS`) don't choose a class-data archive or read options from a file.
A cache that doesn't match the executable is ignored silently; the output is the same either way.
To keep it when you install `bprobe` elsewhere, copy both files together, keeping their modification times (`cp -p`).

## The TUI

```sh
$ bprobe --tui --sources boot-4.2.classpath shop-app.jar --query-file q/main.query --path lib
$ bprobe --tui --sources app.jar --with 'domain spring, flowDepth 32' --no-index
$ bprobe --tui                  # no scans and no file: Ctrl-L adds a scan, Ctrl-P opens a file
```

The flags are checked as for the one-shot command; a mistake is exit 2 before the screen opens.
Unlike the one-shot command, `--sources` may be left out, a source that can't be read is listed with its error ([Scans](#scans)), and a `--query-file` that doesn't exist opens as a new file ([The buffer is a `.query` file](#the-buffer-is-a-query-file)).
`--output-format` picks the starting format.
`--output-file` is not accepted with `--tui`, and the TUI needs a terminal on both standard input and standard output:

```
$ bprobe --sources boot-4.2.classpath --query-file beans.query --tui < /dev/null
bprobe: --tui needs a terminal: standard input and standard output must both be one (see bprobe --help)
$ bprobe --sources boot-4.2.classpath --query-file beans.query --output-file out.txt --tui
bprobe: --output-file is not used with --tui: the results show in the TUI (see bprobe --help)
```

### The screen

```
 bprobe │ controllers.query │ scan: boot-4.2 │ text │ F1 keys
─ scans (3) ────────────│─ editor: controllers.query · line 1, column 1 ────────────────────────
▶ boot-4.2              │import def named from "shared.query"
    ready               │with domain spring {
  boot-3.5              │def controllers() = from bean b where b.class has @RestController selec
    ready               │
  gone                  │from controllers() c select c.name
    error: --sources: no│
    such file or        │exists bean b where b.name == "greetingController"
    directory: gone.jar │
─ defs (2) ─────────────│from named("greetingController") b select b.name
  named(n: String)      │
    lib/shared.query:2  │from method m, m.calls c where m.owner.name == "fixture.web.GreetingCon
  controllers()         │─ results: F5 on boot-4.2 · exit 0 · 2 ms · #1 (1 of 4) · row 1/21 ────
    controllers.query:3 │ #1 21 rows │ #2 TRUE │ #3 1 row │ #4 2 rows
                        │from controllers() c … — 21 rows, complete
                        │#  │ c.name
                        │ 1 │ "anyMethodController"
                        │ 2 │ "bindingController"
                        │ 3 │ "catalogController"
                        │ 4 │ "conditionsController"
                        │ 5 │ "conventionController"
                        │ 6 │ "greetingApiController"
                        │ 7 │ "greetingController"
                        │ 8 │ "headController"
F5: exit 0 in 2 ms
```

- **The editor** (top right) holds the query file.
- **The results** (bottom right) show the last run as a table per statement (see [The results](#the-results)), or, after F4, exactly what the one-shot command prints for the same buffer, scans and format: standard output, then standard error under a `── standard error ──` line.
  The header says what ran, on which scans, the exit status the one-shot command would give and the time; then, in the table view, the statement shown and the cursor's row, or, in the raw view, the format and the line count.
- **The side list** (left): the scans, each `loading`, `indexing (n/m)`, `ready` or its error, with `▶` on the active one; then the definitions the buffer has or imports, each with its file and line.
- The title bar names the file (`*` when unsaved), the active scan, the format and the number of syntax errors.
  The bottom line is a question, the last message, or a summary of the keys.

Below 40x10 the screen says it is too small; the keys still work.

### Keys

As F1 lists them (a fallback after the slash, for terminals that don't send the first key; on a Mac keyboard an F key may need Fn):

| Key | Action |
|---|---|
| F5 / Ctrl-R | run the buffer on the active scan |
| Ctrl-E | run the statement at the cursor |
| Shift-F5 / Ctrl-G | run the buffer on every scan (also F17, which a Linux console sends for Shift-F5) |
| Esc / Ctrl-B | cancel the run in progress (the queue goes on); Esc first closes a view, the names browser or a completion that is open, or cancels a question |
| Ctrl-S | save (asks for a file when there is none) |
| Ctrl-P | open a `.query` file (asks first if the buffer is unsaved); a missing file, a directory or a file that isn't UTF-8 is refused and the buffer is unchanged |
| Ctrl-O | show the def or the name under the cursor, the def selected in the defs pane, or, in the results' table view, the cell under the cursor |
| F2 / Ctrl-N | switch the active scan |
| F3 / Ctrl-T | toggle the format: text or jsonl (the next run prints it) |
| F4 | toggle the results between the table view and the raw output |
| F6 / Ctrl-F | the names browser: what the installed domains export |
| Ctrl-Space | complete after `x.` (or browse the names matching the word at the cursor) |
| Tab / Shift-Tab | next or previous pane: editor, results, scans, defs |
| Ctrl-L | add a scan (a path, as `--sources` takes it) |
| F8 | drop the active scan, after a y/n question |
| F1 / Ctrl-K | the keys; any key closes them |
| Ctrl-Q / F10 | quit (twice with unsaved changes) |

The editor's keys are a text field's:

| Key | Action |
|---|---|
| Shift with an arrow, Home, End, PgUp or PgDn | select; Ctrl-Shift-Home and Ctrl-Shift-End select to the top and the bottom |
| Ctrl-A | select all |
| Ctrl-C / Ctrl-X | copy / cut the selection (see [The clipboard](#the-clipboard)) |
| Ctrl-V | paste what was copied or cut in this session |
| Backspace / Delete | delete the selection, or a character |
| Ctrl-Z / Ctrl-Y | undo / redo |
| Alt-Backspace / Ctrl-W | delete the word before the cursor; Alt-Delete, Ctrl-Delete and Alt-d the word after it |
| Ctrl-U | delete to the start of the line (nothing at its start) |
| Alt-Left / Alt-Right (also Ctrl, and Alt-b / Alt-f) | move by word; with Shift, select |
| Ctrl-Home / Ctrl-End | the top and the bottom |

Typing replaces the selection.
Typed characters undo a word at a time; a paste, a cut or a delete is one step.
Ctrl-C with nothing selected doesn't quit: it says so, and Ctrl-Q quits.
Ctrl-D drops nothing: it says that F8 drops the active scan and Delete the one selected in the scans pane.

macOS terminals send Option with an arrow as Alt-b and Alt-f (Terminal.app) or as Alt with the arrow (iTerm2), and Option-Delete as Alt-Backspace (with "Use Option as Meta key") or as Ctrl-W (iTerm2's "Natural text editing"); each of these works.
Cmd keys never reach a terminal program: Cmd-C and Cmd-V are the terminal's own copy and paste.

In the panes:

- **Results**, in the table view: arrows move the cursor by row and column, PgUp/PgDn by a page, Home/End to the first and last column, Ctrl-Home and Ctrl-End to the first and last row; `[` and `]` (or `p` and `n`, or a digit) choose the statement; Enter (or Ctrl-O) shows the cell whole; `c` (or Ctrl-C) copies the cell, `r` the row and `t` the table, as tab-separated values; `v` toggles the raw view.
  In the raw view: Up/Down and PgUp/PgDn scroll the lines, Left/Right scroll sideways by 8 columns, and Home/End go to the left and right edge; Ctrl-Home and Ctrl-End go to the top and bottom; `c` (or Ctrl-C) copies the whole output; `v` toggles the table view.
- **Scans**: Enter makes the selected scan active; Delete or `d` drops it, after a y/n question; Insert or `a` adds one.
- **Defs**: Enter, Space or Ctrl-O shows the selected def's text, from the buffer or the file it is imported from; Ctrl-C copies it.
- **A question** (a path, or y/n) takes Enter or y/n; Esc, Ctrl-C or Ctrl-Q cancel it; Ctrl-U clears the answer, and a paste or Ctrl-V (what was copied in this session) fills in its first line.
  In a path, Left/Right, Home/End, Backspace and Delete edit the answer; a y/n question ignores the other keys, so a key typed ahead isn't taken for an answer.
  Ctrl-B still cancels the run in progress while a question is open, and the question stays.
- **A view** (a def, a cell) scrolls with Up/Down, PgUp/PgDn and Home/End; `c` or Ctrl-C copies it; Esc, `q` or Enter close it, and Enter on a def in the buffer goes to it.
  Ctrl-B cancels the run in progress, and Ctrl-Q closes the view and quits as it does elsewhere.
- **The names browser** (F6): typing filters it, Backspace takes back a character, Ctrl-U clears the filter, and a paste adds its first line to the filter; Up/Down, PgUp/PgDn and Home/End choose a name; Enter inserts it at the cursor; Ctrl-C copies its line; Esc closes the browser.
  Ctrl-B cancels the run in progress, and Ctrl-Q closes the browser and quits as it does elsewhere.

The TUI turns the terminal's flow control off while it runs, so Ctrl-S and Ctrl-Q arrive; its extended input keys (`stty -iexten`), so Ctrl-V and, on macOS, Ctrl-O arrive rather than being taken by the terminal driver; and its signal keys (`stty -isig`), so Ctrl-Z undoes rather than suspending the TUI, and on macOS Ctrl-Y redoes rather than suspending it at its next read.
It restores the terminal on exit.

### The clipboard

Ctrl-C and Ctrl-X send the selection to the system clipboard, and keep it for Ctrl-V in the session:

- always as an OSC 52 escape sequence to the terminal, which sets the clipboard of the machine the terminal runs on, over ssh too, in terminals that allow it (among them iTerm2 with "Applications in terminal may access clipboard" on, kitty, WezTerm, Alacritty, foot and Windows Terminal; tmux passes it on with `set-clipboard on`; Terminal.app ignores it);
- and, when the session is local (no `SSH_CONNECTION`, `SSH_TTY` or `SSH_CLIENT`), through the platform's clipboard command if one is installed: `pbcopy` on macOS, `wl-copy` under Wayland, `xclip` or `xsel` under X.

The status line says what happened: `copied 5 characters: pbcopy, and OSC 52 to the terminal` when a clipboard command took it, or `copied 5 characters: OSC 52 to the terminal (if nothing arrives, the terminal doesn't allow OSC 52)`.
A text over about 75,000 bytes of UTF-8 (100,000 characters of base64) is too long for OSC 52 and is kept for Ctrl-V only, unless the clipboard command took it.

The TUI never reads the system clipboard: paste from it with the terminal's own paste (Cmd-V on macOS).
The TUI asks the terminal for bracketed paste, so a pasted text lands in the editor as text, line breaks and tabs included, as one undo step, whichever pane has the focus; nothing in it is taken for a key.

The TUI doesn't capture the mouse, so the terminal's own mouse selection and copy keep working everywhere on the screen (the results too).

### The results

A run shows as one table per statement, so a large result doesn't push the others out of view:

```
  controllers()         │─ results: F5 on boot-4.2 · exit 0 · 2 ms · #1 (1 of 4) · row 1/21 ────
    controllers.query:3 │ #1 21 rows │ #2 TRUE │ #3 1 row │ #4 2 rows
                        │from controllers() c … — 21 rows, complete
                        │#  │ c.name
                        │ 1 │ "anyMethodController"
                        │ 2 │ "bindingController"
                        │ 3 │ "catalogController"
```

- The first line has a tab per statement (per scan and statement when a run covers several scans), the current one highlighted; then the statement and the summary the text format writes after `--`; then the column names, from the statement's `select`.
- A cell reads as the text format writes it.
  A row's truth when it isn't TRUE, `[AMBIGUOUS]`, `[partial]` and what it assumes are its `note` column, shown when a row has one.
- A column is at most 40 cells wide, a longer cell ends in `…`, and the columns scroll sideways to the cursor (` │ …` says more follow).
- Warnings and what the run wrote to standard error are tabs of their own, so a run with errors shows them here too.
- Enter shows the cell whole, with the statement and the row's evidence (`because …`):

```
 bprobe │ controllers.query │ scan: boot-4.2 │ text │ F1 keys
─ cell ─────────────────────────────────────────────────────────────────────────────────────────
 targets(c), row 1 of 2, in
   from method m, m.calls c
   where m.owner.name == "fixture.web.GreetingController"
   select m.name, c.target, targets(c)

 [java.lang.Object#new()]

 because invokespecial (super, or a private method in old class files) runs the method
   itself, never through a proxy @ f.w.GreetingController#new:13
```

A rerun keeps the statement in view.
F4 (or `v` in the results pane) shows the raw output instead, text or jsonl as F3 chose, as the one-shot command prints it; the one-shot command's output is the same either way.

### Defs

The defs pane lists the defs the buffer has and imports.
Enter (or Ctrl-O, or Space) shows the selected def's text, with the comment lines just above it, from the buffer or from the file it is imported from:

```
 bprobe │ controllers.query │ scan: boot-4.2 │ text │ F1 keys
─ def named(n: String) · lib/shared.query:2 ────────────────────────────────────────────────────
 def named(n: String) = from bean b where b.name == n select b
```

Enter in that view goes to a def that is in the buffer.
In the editor, Ctrl-O on a def's name shows it the same way.

### Names and completion

F6 (or Ctrl-F) opens the names browser: everything the installed domains export, read from the schema the engine installed (`Schema.installed()`), so a domain on the class path shows up without the TUI naming it.
It lists the relations with their types, the functions with their signatures, the definitions domains export, each type with its attributes and navigations (`many`), and the settings and assumptions, each with the domains that register it.
Typing filters it (each word anywhere in the line, in any order); Enter inserts the name at the cursor; Ctrl-C copies the line; Esc closes it:

```
 bprobe │ controllers.query │ scan: boot-4.2 │ text │ F1 keys
─ names: 3 of 579 · filter: bean decl ──────────────────────────────────────────────────────────
 attribute  Bean.declaredBy: Type  · spring.beans, spring.security
 attribute  BeanRegistration.declaredBy: Type  · spring.beans
 attribute  ComponentScan.declaredOn: Type  · spring.beans
```

The schema has no descriptions for its names yet, so the browser shows types and signatures, without a line of documentation.

Typing a dot after a variable whose type can be told offers that type's members under the cursor; typing on narrows them, Up/Down choose, Enter or Tab inserts, Esc closes:

```
─ defs (2) ─────────────│from method m, m.calls c where m.owner.name == "fixture.web.GreetingCon
  named(n: String)      │}
    lib/shared.query:2  │from bean b where b.
  controllers()         │─ results: F5 on boo id: String              4 (4 of 4) · row 1/2 ─────
    controllers.query:3 │ #1 21 rows │ #2 TRU name: String
                        │from method m, m.cal kind: String            , under scope App
                        │# │ targets(c)       class: Type
                        │1 │ [java.lang.Objec type: String
                        │2 │ [fixture.web.Gre factoryMethod: String
                        │                     declaredBy: Type
                        │                     mode: String
                        │
```

The type of a variable is that of what binds it in the nearest `from` (or `,`) before the cursor: a relation, a function, a navigation from another variable (`m.calls c`), or a def that selects one variable; a dotted name (`b.declaredBy.`) follows the attributes from there.
Nothing is offered in a string or a comment, or when the type can't be told.
Ctrl-Space offers the members at the cursor, or, elsewhere, opens the browser on the word at the cursor.
Ctrl-O on a name that isn't a def opens the browser on it too.

### The buffer is a `.query` file

- `--query-file` opens it.
  If it doesn't exist, the buffer is empty and named after it (`new file new.query: Ctrl-S writes it`).
- Ctrl-S writes it back as UTF-8, keeping its line endings, final line break and byte order mark as they were.
  Saving over another existing file asks first; a file a scan reads is never overwritten.
- The buffer runs under its file's name, so problems read `q/main.query:5:11: error …` as the one-shot command's do; a buffer with no file is `<stdin>`.
  Imports resolve from the file's directory, then each `--path`.
- Nothing lives only in the session: a file saved here gives the same output with the one-shot command.

### Scans

- Every `--sources` scan loads at start, in order; the first is active.
- A source that can't be read is listed with its error, and the others load.
  Running on it is exit 2 with that error, as the one-shot command would give; so is Shift-F5 while the list holds it.
- Ctrl-L adds a scan; a second scan with the same name is refused.
  F8 (then y) drops the active scan at once and frees its memory once no statement uses it.
  A queued run that reaches a dropped scan stops with exit 2, `the scan <name> was dropped`; a finished run's results header adds `scan dropped since`.

### Background indexing

Unless `--no-index` is given, each scan, once loaded, builds its call-site index in the background (showing `indexing (n/m)`, then `ready`), so the first statement that follows calls (`targets(c)`, `m.callers`, `flow`) doesn't pay for it.
Up to five scans index at once; further ones wait (`indexing (0/?)`).
A statement run meanwhile doesn't wait for the index: it takes the scan after the current unit and builds what it needs itself, and the index resumes after it.
Its header then reads `running; the index (n/m) waits for it`.
Answers are the same with and without the index.
A scan whose index failed reads `ready (index failed: …)`; with `--with` or `--assume` flags whose own index can't be built, `ready (no index for --with/--assume: …)`, and the statements report what is wrong with the flags.

### Running and cancelling

F5, Ctrl-E and Shift-F5 run off the screen's thread, so the TUI stays usable.
Runs queue and run in the order asked (`F5: the buffer on boot-4.2, queued after 1`); none replaces another.

Each statement the TUI runs obeys its `timeout` (60 seconds unless the buffer's `with timeout`, `--with` or `--timeout` says otherwise): past it, the statement's results are the rows it had, partial, with the `TIMEOUT` warning, and the queue carries on.
Background indexing and warming have no timeout.

**Esc** (or **Ctrl-B**) cancels the run in progress, usually within milliseconds: the running statement stops, and the statements and scans after it in that run don't start.
The results show what the one-shot command would have printed up to it (here the raw view, F4), and say where it stopped; the queue then carries on:

```
─ results: F5 on boot-4.2 · text · cancelled after 5.7 s · 7 lines ──────────────────────────────────
from bean b
where b.name == "greetingController"
select b.name
-- 1 row, complete: b.name
"greetingController"
── standard error ──
bprobe: cancelled after 5.7 s, in statement 2 of 2 on boot-4.2 (the results above are the first statement's on boot-4.2)
```

The next statement answers as if nothing had been cancelled.
Quitting while a statement runs cancels it and drops the queue.
In the one-shot command, Ctrl-C simply ends the process.

### The statement at the cursor (Ctrl-E)

Ctrl-E runs one statement: the one the cursor is in, or, between statements, the last one that starts before the cursor (the first, when the cursor is before every statement).
In a `def` or an `assumptions` declaration there is none, and it says so.
The statement runs with what it depends on (the imports, the definitions it uses, the configurations it switches on, and the `with` blocks around it), and nothing else; its errors are reported at the buffer's line and column.

An error in anything it depends on stops it; errors elsewhere in the buffer don't.
Those are shown under it, as `bprobe: the buffer has 1 error that the statement at the cursor doesn't depend on, which don't stop it:`, with their line and column.
So you can run a finished statement while the next one is half written.
