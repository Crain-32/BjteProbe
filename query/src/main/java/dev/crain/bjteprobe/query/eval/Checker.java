package dev.crain.bjteprobe.query.eval;

import dev.crain.bjteprobe.core.Assumption;
import dev.crain.bjteprobe.core.Scan;
import dev.crain.bjteprobe.core.Symbol.TypeSym;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.AssumptionDef;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.AttrSym;
import dev.crain.bjteprobe.query.schema.Builtins;
import dev.crain.bjteprobe.query.schema.Domain;
import dev.crain.bjteprobe.query.schema.Domains;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.EnumType;
import dev.crain.bjteprobe.query.schema.Family;
import dev.crain.bjteprobe.query.schema.FlowDef;
import dev.crain.bjteprobe.query.schema.FunctionDef;
import dev.crain.bjteprobe.query.schema.ListType;
import dev.crain.bjteprobe.query.schema.Matcher;
import dev.crain.bjteprobe.query.schema.MemberRef;
import dev.crain.bjteprobe.query.schema.MultiAttr;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.schema.QType;
import dev.crain.bjteprobe.query.schema.RelationDef;
import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.query.schema.SettingDef;
import dev.crain.bjteprobe.query.schema.SymbolTable;
import dev.crain.bjteprobe.query.schema.UnionType;
import dev.crain.bjteprobe.query.schema.Variant;
import dev.crain.bjteprobe.query.syntax.Problem;
import dev.crain.bjteprobe.query.syntax.Problems;
import dev.crain.bjteprobe.query.syntax.SourceText;
import dev.crain.bjteprobe.query.syntax.Span;
import dev.crain.bjteprobe.query.text.Library;
import dev.crain.bjteprobe.query.text.Parsed;
import dev.crain.bjteprobe.query.text.Parser;
import dev.crain.bjteprobe.query.text.Printer;
import dev.crain.bjteprobe.query.tree.Document;
import dev.crain.bjteprobe.query.tree.Expr;
import dev.crain.bjteprobe.query.tree.Import;
import dev.crain.bjteprobe.query.tree.Node;
import dev.crain.bjteprobe.query.tree.QueryNode;
import dev.crain.bjteprobe.query.tree.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Resolves and types a document against a schema, before anything runs. It reports every problem it can find,
 * standing in {@link Plan.Invalid} for what failed so that one mistake isn't reported again downstream.
 *
 * <p>Definitions are visible to the statements after them. Recursion is not supported yet: a definition can't
 * call itself or a later one.
 *
 * <p>Names resolve from the built-ins and the domains in scope, which {@code with domain} blocks bring in around a
 * statement or definition (a definition's body sees the domains where it is declared, not where it is called). A
 * name outside them is an error that says which domain to bring in, and one that two domains in scope register is
 * an error that says how to qualify it.
 */
public final class Checker {
    /** The attribute the shorthand {@code a.text} reads through: {@code a.value.text}, the single element (JLS 9.7.3). */
    private static final String VALUE = "value";
    /** The variable a bare {@code flow} statement binds its rows to, and its one column: a keyword, so no query's name. */
    private static final String FLOW = "flow";

    private final Schema schema;
    private final Map<Node, Span> spans;
    private final Optional<Scan> scan;
    /** Where problems are reported: the document's, or a throwaway one while checking {@link #quietly}. */
    private Problems problems = new Problems();
    private final Map<String, List<TypeSym>> imported = new HashMap<>();
    private final Map<String, Plan.Definition> definitions = new LinkedHashMap<>();
    /** The assumption configurations declared so far ({@code assumptions noTx = ...}), by name. */
    private final Map<String, Statement.Assumptions> configurations = new LinkedHashMap<>();
    /** The configurations a {@code with} has switched on, for {@code UNUSED_ASSUMPTIONS}. */
    private final Set<String> switched = new HashSet<>();
    /** The configurations already linted against the scan, so one switched on twice warns once. */
    private final Set<String> linted = new HashSet<>();
    private final List<Plan.Statement> statements = new ArrayList<>();
    /**
     * The expression that may read an attribute whose members' types differ, as an argument of a parameter that
     * accepts several types; any other such read is {@code MIXED_TYPES}.
     */
    private Expr mixedAllowed;
    /** Qualifiers written with dots only whose names fit no symbol id, for the message that reports them. */
    private final Set<Expr.Qualified> unresolvedQualifiers = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
    /** The flows a {@code from} binds directly ({@code from (flow ...) f}): where their waypoints' names bind, beside the variable. */
    private final Set<QueryNode.Flow> boundFlows = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
    private String defining;
    /** The domains the enclosing {@code with domain} blocks bring in. */
    private Domains domains = Domains.NONE;
    /** Every domain in scope, for a Java DSL document, whose handles write a name qualified where two domains share it. */
    private boolean everyDomain;
    /** Whether resolutions are recorded in {@link #used} and {@link #resolved}: not while checking a domain's definition. */
    private boolean recording = true;
    private final SortedSet<Domain> used = new TreeSet<>();
    /**
     * The domains the statement or definition being checked names, with those of the definitions it calls: a
     * statement runs with them in scope ({@link #withDomainsInScope}), so a spring definition called from a statement
     * with no {@code with domain} still runs the spring domain's {@code ignoreDeadCode} contributor.
     */
    private SortedSet<Domain> touched = new TreeSet<>();
    /** Domains that read a navigation the query makes their own way ({@link #implied}), noted while names are resolved. */
    private final SortedSet<Domain> implying = new TreeSet<>();
    private final Map<Node, Domain> resolved = new IdentityHashMap<>();
    /** The definitions domains export, checked once each, where first called. */
    private final Map<Object, Plan.Definition> domainDefinitions = new IdentityHashMap<>();
    private final Library library;
    /**
     * The files being imported, innermost last (the file this checker checks, unless it checks the top document), to
     * find a cycle by the library's id for each and name it as each import wrote it.
     */
    private final List<Imported> importing;

    /** A file being imported: the library's id for it, and the name its import wrote. */
    private record Imported(String id, String written) {
    }

    /** What checking found: the statements to run (only meaningful without errors) and the problems. */
    public record Checked(List<Plan.Statement> statements, Map<String, Plan.Definition> definitions, List<Problem> problems) {
        public Checked {
            statements = List.copyOf(statements);
            definitions = Map.copyOf(definitions);
            problems = List.copyOf(problems);
        }

        public boolean hasErrors() {
            return problems.stream().anyMatch(Problem::isError);
        }
    }

    private Checker(Schema schema, Map<Node, Span> spans, Optional<Scan> scan, Library library, List<Imported> importing) {
        this.schema = schema;
        // By identity, and open to the nodes the checker rewrites (a dotted qualifier read at a longer symbol id).
        this.spans = new IdentityHashMap<>(spans);
        this.scan = scan;
        this.library = library;
        this.importing = List.copyOf(importing);
    }

    /**
     * @param spans where each node was parsed from, by identity (empty for a Java DSL document)
     * @param scan  when given, lets the checker warn about literal class names the scan doesn't have
     */
    public static Checked check(Document document, Map<Node, Span> spans, Schema schema, Optional<Scan> scan) {
        return check(document, spans, schema, scan, Library.NONE);
    }

    /** As {@link #check(Document, Map, Schema, Optional)}, reading the files {@code import def} names from {@code library}. */
    public static Checked check(Document document, Map<Node, Span> spans, Schema schema, Optional<Scan> scan, Library library) {
        return check(document, spans, schema, scan, library, List.of());
    }

    private static Checked check(Document document, Map<Node, Span> spans, Schema schema, Optional<Scan> scan, Library library,
            List<Imported> importing) {
        Checker checker = new Checker(schema, spans, scan, library, importing);
        document.imports().forEach(checker::importDeclaration);
        checker.statements(document.statements(), Map.of(), List.of());
        checker.unused();
        return new Checked(checker.statements, checker.definitions, checker.problems.list());
    }

    /**
     * Where a document's names come from, read with every domain in scope: the domains they are in, and the domain of
     * each relation, function or definition node that names one. For the Java DSL, whose handles say which domain a
     * name is from (writing it qualified where two domains share it), and whose document a {@code with domain} block
     * then wraps.
     */
    public record Resolution(SortedSet<Domain> domains, Map<Node, Domain> names) {
    }

    /** The {@link Resolution} of {@code document}; problems are left for {@link #check} to report. */
    public static Resolution resolve(Document document, Schema schema) {
        Checker checker = new Checker(schema, Map.of(), Optional.empty(), Library.NONE, List.of());
        checker.everyDomain = true;
        document.imports().forEach(checker::importDeclaration);
        checker.statements(document.statements(), Map.of(), List.of());
        // A domain that reads a navigation its own way counts as used where its namespace is: the plain print's
        // `with domain spring` brings it in, so the verbose print's list of areas must too, or the two read differently.
        Set<String> bundles = new HashSet<>();
        checker.used.forEach(domain -> bundles.add(domain.bundle()));
        checker.implying.stream().filter(domain -> bundles.contains(domain.bundle())).forEach(checker.used::add);
        return new Resolution(java.util.Collections.unmodifiableSortedSet(checker.used),
                java.util.Collections.unmodifiableMap(checker.resolved));
    }

    // Domains

    /** Whether {@code domain} is in scope here. */
    private boolean inScope(Domain domain) {
        return everyDomain || domains.includes(domain);
    }

    /** Notes that {@code at} names something of {@code domain}, for {@link #resolve}. */
    private void use(Optional<Domain> domain, Node at) {
        domain.ifPresent(touched::add);
        if (recording && domain.isPresent()) {
            used.add(domain.get());
            if (at != null) {
                resolved.put(at, domain.get());
            }
        }
    }

    /** Whether something of {@code domain} (empty: built in) may be used here; if so, notes it. */
    private boolean visible(Optional<Domain> domain, Node at) {
        if (domain.isPresent() && !inScope(domain.get())) {
            return false;
        }
        use(domain, at);
        return true;
    }

    /** How a message says where something is and how to bring it in: {@code is in domain spring (spring.beans): add 'with domain spring'}. */
    private static String bringIn(java.util.Collection<Domain> where) {
        SortedSet<String> bundles = new TreeSet<>();
        where.forEach(domain -> bundles.add(domain.bundle()));
        String areas = where.stream().map(Domain::path).distinct().sorted().collect(Collectors.joining(", "));
        String named = String.join(", ", bundles);
        return "is in domain" + (where.size() > 1 ? "s " : " ") + named + (areas.equals(named) ? "" : " (" + areas + ")")
                + ": add 'with domain " + (bundles.size() == 1 ? named : "[" + named + "]") + "'";
    }

    /** {@code name} as each domain of {@code names} qualifies it, for a message that says to choose. */
    private static String qualifiedChoices(String name, List<Schema.Name> names) {
        List<Domain> areas = names.stream().flatMap(entry -> entry.domain().stream()).toList();
        return areas.stream().map(domain -> domain.qualifier(areas) + "." + name).collect(Collectors.joining(" or "));
    }

    /** The unqualified part of a name as written: {@code covers} of {@code web.covers}. */
    private static String simple(String written) {
        return written.substring(written.lastIndexOf('.') + 1);
    }

    /**
     * A relation, function or definition named {@code written}, as {@code what} ({@code relation}, {@code function or
     * definition}) wants it, reporting why there is none; empty then.
     */
    private Optional<Schema.Name> lookup(String written, String code, String what, Node at) {
        switch (schema.lookup(written, this::inScope)) {
            case Schema.Found found -> {
                use(found.name().domain(), at);
                return Optional.of(found.name());
            }
            case Schema.Ambiguous ambiguous -> error("AMBIGUOUS_NAME", simple(written) + " is in domains "
                    + ambiguous.names().stream().map(Schema.Name::where).collect(Collectors.joining(" and ")) + ", both in scope: qualify it, "
                    + qualifiedChoices(simple(written), ambiguous.names()), at);
            case Schema.OutOfScope outside -> error(code, "There is no " + what + " named " + written + " here: " + simple(written) + " "
                    + bringIn(outside.names().stream().flatMap(entry -> entry.domain().stream()).toList()), at);
            case Schema.Missing ignored -> {
                int dot = written.lastIndexOf('.');
                String qualifier = dot < 0 ? "" : written.substring(0, dot);
                List<Schema.Name> elsewhere = schema.registrations(simple(written));
                error(code, "There is no " + what + " named " + written + (dot < 0 || elsewhere.isEmpty() ? ""
                        : "; " + qualifier + " names no domain that registers " + simple(written) + ", which is in "
                        + elsewhere.stream().map(Schema.Name::where).collect(Collectors.joining(", "))), at);
            }
        }
        return Optional.empty();
    }

    /** The domains a {@code with} block's {@code domain} setting brings in, checked against the schema's. */
    private Domains withDomains(Statement.With with) {
        Optional<Statement.Setting> setting = with.settings().stream().filter(item -> item.name().equals(Schema.DOMAIN.name())).findFirst();
        if (setting.isEmpty()) {
            return Domains.NONE;
        }
        if (setting.get().value() instanceof Statement.Bare) {
            error("SETTING_VALUE", bare(Schema.DOMAIN, "with domain spring { ... }"), setting.get());
            return Domains.NONE;
        }
        Domains written;
        try {
            written = Schema.DOMAIN.read(setting.get().value());
        } catch (IllegalArgumentException rejected) {
            error("SETTING_VALUE", rejected.getMessage(), setting.get().value());
            return Domains.NONE;
        }
        List<String> known = new ArrayList<>();
        for (String domain : written.written()) {
            if (schema.isDomain(domain)) {
                known.add(domain);
            } else {
                SortedSet<String> names = new TreeSet<>();
                schema.domains().forEach(area -> {
                    names.add(area.bundle());
                    names.add(area.path());
                });
                error("SETTING_VALUE", "There is no domain " + domain + (names.isEmpty() ? "; no provider registers any"
                        : "; the domains are " + String.join(", ", names)), setting.get().value());
            }
        }
        return new Domains(known);
    }

    // Imports and statements

    private void importDeclaration(Import item) {
        if (item.kind() == Import.Kind.DEFINITIONS) {
            importDefinitions(item);
            return;
        }
        SymbolTable symbols = schema.symbols();
        List<TypeSym> found = new ArrayList<>();
        switch (item.kind()) {
            case ONE -> symbols.byId(item.path()).ifPresentOrElse(found::add,
                    () -> error("UNKNOWN_SYMBOL", "No vocabulary symbol has the id " + item.path(), item));
            case ALL -> {
                found.addAll(symbols.inPackage(item.path()));
                if (found.isEmpty()) {
                    error("UNKNOWN_SYMBOL", "No vocabulary symbols are in " + item.path(), item);
                }
            }
            case SOME -> item.members().forEach(member -> symbols.byId(item.path() + "." + member).ifPresentOrElse(found::add,
                    () -> error("UNKNOWN_SYMBOL", "No vocabulary symbol has the id " + item.path() + "." + member, item)));
        }
        for (TypeSym symbol : found) {
            List<TypeSym> same = imported.computeIfAbsent(SymbolTable.simpleName(symbol.id()), name -> new ArrayList<>());
            if (!same.contains(symbol)) {
                same.add(symbol);
            }
        }
    }

    /**
     * {@code import def a, b from "file.query"}: the file's definitions {@code a} and {@code b}, checked in that file
     * (with the domains around them there), become this document's. Only by name: a file's definitions are never
     * bundled into a domain.
     */
    private void importDefinitions(Import item) {
        String file = item.path();
        // Resolved as the file writing the import sees it (the library's id for it; none for the top document), and a
        // cycle found by the id it resolves to. Messages and the imported text's name keep the import as written, as
        // the file says it.
        Optional<String> importer = importing.isEmpty() ? Optional.empty() : Optional.of(importing.getLast().id());
        Optional<Library.Source> read = library.read(file, importer);
        if (read.isEmpty()) {
            error("UNKNOWN_FILE", library == Library.NONE ? "Nothing here reads query files, so no definition can be imported from " + file
                    : "There is no query file " + file, item);
            return;
        }
        String id = read.get().id();
        if (importing.stream().anyMatch(imported -> imported.id().equals(id))) {
            error("IMPORT_CYCLE", file + " imports itself, through " + String.join(" > ", importing.stream().map(Imported::written).toList()), item);
            return;
        }
        SourceText source = new SourceText(file, read.get().text());
        Parsed parsed = Parser.parse(source);
        List<Problem> errors = new ArrayList<>(parsed.problems());
        Checked checked = null;
        if (!parsed.hasErrors()) {
            List<Imported> inner = new ArrayList<>(importing);
            inner.add(new Imported(id, file));
            checked = check(parsed.document(), parsed.spans(), schema, scan, library, inner);
            errors = checked.problems().stream().filter(Problem::isError).toList();
        }
        if (!errors.isEmpty()) {
            error("IMPORTED_ERRORS", file + " has errors, so nothing is imported from it; the first is "
                    + errors.getFirst().render(source).lines().findFirst().orElse(""), item);
            return;
        }
        for (String name : item.members()) {
            Plan.Definition definition = checked.definitions().get(name);
            if (definition == null) {
                error("UNKNOWN_DEFINITION", file + " has no definition named " + name
                        + (checked.definitions().isEmpty() ? "" : "; it has " + String.join(", ", new TreeSet<>(checked.definitions().keySet()))), item);
            } else if (definitions.containsKey(name)) {
                error("DUPLICATE_DEFINITION", name + " is already imported", item);
            } else if (!nameTaken(name, item)) {
                definitions.put(name, definition);
            }
        }
    }

    /**
     * {@code list}'s statements, under the settings of the blocks around them and the assumptions their
     * {@code assumptions} settings switch on ({@code assumed}, checked where each block is).
     */
    private void statements(List<Statement> list, Map<String, Object> settings, List<Made> assumed) {
        for (Statement statement : list) {
            switch (statement) {
                case Statement.Definition definition -> definition(definition);
                case Statement.Run run -> {
                    List<Made> inForce = stated(assumed, assumptions(run.query().assuming(), null));
                    touched = new TreeSet<>();
                    Plan.Query checked = query(run.query(), new Scope(null), true);
                    statements.add(new Plan.Statement(Printer.print(run.query()), checked,
                            inForce.stream().map(Made::assumption).toList(), configured(inForce), withDomainsInScope(settings)));
                }
                case Statement.With with -> {
                    // A block's domains apply to its other settings too (with domain spring, scope Beans), and add to the ones around it.
                    Domains outer = domains;
                    domains = outer.plus(withDomains(with));
                    try {
                        statements(with.body(), settings(with, settings), switchedOn(with, assumed));
                    } finally {
                        domains = outer;
                    }
                }
                case Statement.Assumptions declared -> {
                    if (configurations.containsKey(declared.name())) {
                        error("DUPLICATE_ASSUMPTIONS", "The assumption configuration " + declared.name() + " is already declared", declared);
                    } else {
                        configurations.put(declared.name(), declared);
                    }
                }
            }
        }
    }

    /**
     * One intent of an assumption as checked ({@link AssumptionDef#intents}): its key, which two in force may not share,
     * what it says, and the configuration it came from ({@code null}: the statement's own {@code assuming}).
     */
    private record Made(String key, Assumption assumption, String configuration, int switchedOn, int position) {
    }

    /** How many times a {@code with} has switched a configuration on so far: orders the header's configurations. */
    private int switchings;

    /**
     * What a statement assumes: the assumptions its blocks switch on, then its own {@code assuming}, which overrides one of
     * theirs with the same key. The nearest wins, as a nested block's {@code scope} replaces the outer one's, one key
     * per intent.
     */
    private static List<Made> stated(List<Made> block, List<Made> own) {
        Map<String, Made> all = new LinkedHashMap<>();
        block.forEach(made -> all.put(made.key(), made));
        own.forEach(made -> all.put(made.key(), made));
        return List.copyOf(all.values());
    }

    /**
     * The configurations whose assumptions are in force for a statement, for its result's header, which names the
     * assumptions in force: each in the order its block switched it on, with what of it is still in force. One the
     * statement's own {@code assuming}, or a nearer configuration, has wholly replaced is left out: nothing of it
     * holds.
     */
    private static List<Plan.Configured> configured(List<Made> inForce) {
        Map<String, List<Assumption>> by = new LinkedHashMap<>();
        inForce.stream().filter(made -> made.configuration() != null)
                .sorted(java.util.Comparator.comparingInt(Made::switchedOn).thenComparingInt(Made::position))
                .forEach(made -> by.computeIfAbsent(made.configuration(), name -> new ArrayList<>()).add(made.assumption()));
        return by.entrySet().stream().map(entry -> new Plan.Configured(entry.getKey(), entry.getValue())).toList();
    }

    /** {@code UNUSED_ASSUMPTIONS}: a configuration declared and never switched on, so never checked nor used. */
    private void unused() {
        configurations.values().stream().filter(declared -> !switched.contains(declared.name())).forEach(declared -> warning("UNUSED_ASSUMPTIONS",
                "The assumption configuration " + declared.name() + " is declared but no 'with' switches it on, so it is never "
                        + "checked or used: with assumptions " + declared.name() + " { ... }", declared));
    }

    /**
     * The assumptions in force inside {@code with}: those around it, then those of the configurations its
     * {@code assumptions} setting names, in turn, checked here, with the block's domains (as {@code with domain spring,
     * scope Beans} reads {@code Beans}). Each overrides one before it with the same key, as a nested block's does, so
     * {@code with assumptions [a, b]} means {@code with assumptions a { with assumptions b { ... } }}. Two of one
     * configuration with one key are {@code DUPLICATE_ASSUMPTION}.
     */
    private List<Made> switchedOn(Statement.With with, List<Made> outer) {
        Optional<Statement.Setting> setting = with.settings().stream().filter(item -> item.name().equals(Schema.ASSUMPTIONS)).findFirst();
        if (setting.isEmpty()) {
            return outer;
        }
        List<Statement.SettingValue> names = switch (setting.get().value()) {
            case Statement.Word word -> List.of(word);
            case Statement.Items items -> items.items();
            default -> null;
        };
        if (names == null || names.stream().anyMatch(name -> !(name instanceof Statement.Word))) {
            error("SETTING_VALUE", "assumptions names assumption configurations, one or a list: assumptions noTx, or assumptions [noTx, prod]",
                    setting.get().value());
            return outer;
        }
        Map<String, Made> all = new LinkedHashMap<>();
        outer.forEach(made -> all.put(made.key(), made));
        for (Statement.SettingValue name : names) {
            String configuration = ((Statement.Word) name).word();
            Statement.Assumptions declared = configurations.get(configuration);
            if (declared == null) {
                error("UNKNOWN_ASSUMPTIONS", "There is no assumption configuration named " + configuration + (configurations.isEmpty()
                        ? "; declare one before the block: assumptions " + configuration + " = ..."
                        : "; the configurations are " + String.join(", ", configurations.keySet())), name);
                continue;
            }
            switched.add(configuration);
            switchings++;
            assumptions(declared.assumptions(), configuration).forEach(made -> all.put(made.key(), made));
        }
        return List.copyOf(all.values());
    }

    /**
     * The settings a statement runs under, with the domains it has in scope and those it names, itself or through the
     * definitions it calls ({@link #touched}): read at evaluation only by
     * {@link dev.crain.bjteprobe.query.schema.FunctionContext#domains()}, which doesn't record it as a setting read,
     * so no header changes (the {@code ignoreDeadCode} contributors run only for the domains in scope).
     */
    private Map<String, Object> withDomainsInScope(Map<String, Object> settings) {
        Domains running = domains.plus(new Domains(touched.stream().map(Domain::path).toList()));
        if (running.isEmpty()) {
            return settings;
        }
        Map<String, Object> all = new TreeMap<>(settings);
        all.put(Schema.DOMAIN.name(), running);
        return all;
    }

    private Map<String, Object> settings(Statement.With with, Map<String, Object> outer) {
        // assumptions is read by switchedOn, as the block's statements' assumptions, not as a setting they run under.
        Map<String, Object> settings = new TreeMap<>(outer);
        Set<String> named = new HashSet<>();
        for (Statement.Setting setting : with.settings()) {
            if (!named.add(setting.name())) {
                error("DUPLICATE_SETTING", setting.name() + " is set twice in one 'with'", setting);
                continue;
            }
            if (setting.name().equals(Schema.DOMAIN.name()) || setting.name().equals(Schema.ASSUMPTIONS)) {
                continue; // read by withDomains or switchedOn, when the type checker reads names, not when the statement runs
            }
            Optional<SettingDef<?>> def = schema.setting(setting.name());
            if (def.isEmpty()) {
                error("UNKNOWN_SETTING", "There is no setting named " + setting.name(), setting);
                continue;
            }
            Optional<Domain> home = schema.domainOf(def.get());
            if (!visible(home, null)) {
                error("UNKNOWN_SETTING", "There is no setting named " + setting.name() + " here: " + setting.name() + " " + bringIn(home.stream().toList()),
                        setting);
                continue;
            }
            if (setting.value() instanceof Statement.Bare && !def.get().isFlag()) {
                error("SETTING_VALUE", bare(def.get(), "with " + setting.name() + " " + def.get().render(def.get().defaultValue()) + " { ... }"), setting);
                continue;
            }
            if (!wordsVisible(def.get(), setting.value())) {
                continue;
            }
            if (def.get().isLiteral()) {
                String written = switch (setting.value()) {
                    case Expr.Literal literal -> literal(literal).type() == def.get().type() ? null : article(literal(literal).type());
                    case Statement.Word ignored -> "a word";
                    case Statement.Items ignored -> "a list";
                    case Statement.Combine ignored -> "a combination";
                    case Statement.Bare ignored -> null; // a flag's: checked above
                };
                if (written != null) {
                    error("TYPE_MISMATCH", setting.name() + " is " + article(def.get().type()) + ", not " + written, setting.value());
                    continue;
                }
            }
            try {
                settings.put(setting.name(), def.get().read(setting.value()));
            } catch (IllegalArgumentException rejected) {
                error("SETTING_VALUE", rejected.getMessage(), setting.value());
            }
        }
        return settings;
    }

    /**
     * Whether each word of a setting's value that a domain predefines ({@code Beans} for {@code scope}) is in scope;
     * reports those that aren't.
     */
    private boolean wordsVisible(SettingDef<?> setting, Statement.SettingValue value) {
        return switch (value) {
            case Statement.Word word -> {
                Optional<Domain> home = schema.domainOf(setting, word.word());
                if (visible(home, null)) {
                    yield true;
                }
                error("SETTING_VALUE", word.word() + " " + bringIn(home.stream().toList()), word);
                yield false;
            }
            case Statement.Items items -> items.items().stream().map(item -> wordsVisible(setting, item)).reduce(true, Boolean::logicalAnd);
            case Statement.Combine combine -> wordsVisible(setting, combine.left()) & wordsVisible(setting, combine.right());
            case Expr.Literal ignored -> true;
            case Statement.Bare ignored -> true;
        };
    }

    /**
     * Why a bare setting that isn't a flag is wrong: only a {@code Bool} setting, such as {@code ignoreDeadCode}, is
     * switched on by its name alone.
     */
    private static String bare(SettingDef<?> setting, String example) {
        return setting.name() + " needs a value, " + article(setting.type()) + ": " + example + ". Only a Bool setting, such as ignoreDeadCode, "
                + "is written bare, which switches it on";
    }

    /**
     * Whether a document's definition may not be named {@code name}: the built-in aggregate's, a built-in function's,
     * or a relation's, function's or definition's in a domain in scope (or built in). Reports it.
     */
    private boolean nameTaken(String name, Node at) {
        if (name.equals(Schema.COUNT)) {
            error("NAME_TAKEN", name + " is the built-in aggregate", at);
            return true;
        }
        if (Builtins.Function.named(name).isPresent()) {
            error("NAME_TAKEN", name + " is a built-in function", at);
            return true;
        }
        List<Schema.Name> taken = schema.registrations(name).stream()
                .filter(entry -> entry.domain().isEmpty() || inScope(entry.domain().get())).toList();
        if (!taken.isEmpty()) {
            Schema.Name first = taken.getFirst();
            error("NAME_TAKEN", name + " is already a " + first.kind() + (first.domain().isEmpty() ? "" : " of domain " + first.where()), at);
            return true;
        }
        return false;
    }

    private void definition(Statement.Definition definition) {
        String name = definition.name();
        if (definitions.containsKey(name)) {
            error("DUPLICATE_DEFINITION", name + " is already defined", definition);
        } else {
            nameTaken(name, definition);
        }
        Plan.Definition checked = definitionPlan(definition);
        definitions.putIfAbsent(name, checked);
    }

    /** A definition's parameters and body, checked where it is declared. */
    private Plan.Definition definitionPlan(Statement.Definition definition) {
        String name = definition.name();
        SortedSet<Domain> outerTouched = touched;
        touched = new TreeSet<>();
        List<FunctionDef.ParamDef> params = new ArrayList<>();
        Scope scope = new Scope(null);
        for (Statement.Param param : definition.params()) {
            QType<?> type = schema.type(param.type()).orElse(null);
            if (type == null) {
                error("UNKNOWN_TYPE", "There is no type named " + param.type(), param);
                type = Prim.ERROR;
            } else if (!schema.domainsOf(type).isEmpty() && schema.domainsOf(type).stream().noneMatch(this::inScope)) {
                error("UNKNOWN_TYPE", "There is no type named " + param.type() + " here: " + param.type() + " " + bringIn(schema.domainsOf(type)), param);
                type = Prim.ERROR;
            } else {
                schema.domainsOf(type).stream().filter(this::inScope).findFirst().ifPresent(domain -> use(Optional.of(domain), null));
            }
            if (!scope.declare(param.name(), type)) {
                error("DUPLICATE_VARIABLE", param.name() + " is already a parameter", param);
            }
            params.add(new FunctionDef.ParamDef(param.name(), type));
        }
        if (!definition.body().assuming().isEmpty()) {
            error("ASSUMING_IN_DEFINITION", "A definition can't assume anything; write 'assuming' on the statement that calls it",
                    definition.body().assuming().getFirst());
        }
        String outer = defining;
        defining = name;
        Plan.Query body;
        try {
            body = query(definition.body(), scope, false);
        } finally {
            defining = outer;
        }
        if (body instanceof Plan.Select select && select.columns().size() != 1) {
            error("DEFINITION_COLUMNS", "A definition selects one column, so its rows can be bound to a variable; this one selects "
                    + select.columns().size(), definition.body());
        }
        SortedSet<Domain> named = touched;
        touched = outerTouched;
        return new Plan.Definition(name, params, body, named);
    }

    /**
     * A definition a domain exports, checked once, where it is first called. Its body was built with the Java DSL,
     * whose handles qualify a name two domains share, so it is read with every domain in scope.
     */
    private Plan.Definition domainDefinition(Schema.Name name) {
        Plan.Definition known = domainDefinitions.get(name.def());
        if (known != null) {
            return known;
        }
        Domains outerDomains = domains;
        boolean outerEvery = everyDomain;
        boolean outerRecording = recording;
        everyDomain = true;
        recording = false;
        try {
            Plan.Definition checked = definitionPlan(((dev.crain.bjteprobe.query.dsl.Def) name.def()).definition());
            domainDefinitions.put(name.def(), checked);
            return checked;
        } finally {
            domains = outerDomains;
            everyDomain = outerEvery;
            recording = outerRecording;
        }
    }

    /**
     * The intents of {@code assumes}, stated together (one statement's {@code assuming}, or one configuration named
     * {@code configuration}): two with one key are {@code DUPLICATE_ASSUMPTION}. With the scan, each assumption's kind may
     * warn about it ({@link AssumptionDef#lint}).
     */
    private List<Made> assumptions(List<QueryNode.Assume> assumes, String configuration) {
        List<Made> assumptions = new ArrayList<>();
        Set<String> names = new HashSet<>();
        boolean lint = configuration == null || linted.add(configuration);
        for (QueryNode.Assume assume : assumes) {
            String name = assume instanceof QueryNode.AssumeCall call ? call.name() : Schema.CONFIG_CLOSED;
            List<Expr> args = assume instanceof QueryNode.AssumeCall call ? call.args() : List.of();
            Optional<AssumptionDef> def = schema.assumption(name);
            if (def.isEmpty()) {
                error("UNKNOWN_ASSUMPTION", "There is no assumption named " + name, assume);
                continue;
            }
            Optional<Domain> home = schema.domainOf(def.get());
            if (!visible(home, null)) {
                error("UNKNOWN_ASSUMPTION", "There is no assumption named " + name + " here: " + name + " " + bringIn(home.stream().toList()), assume);
                continue;
            }
            Optional<QType<?>> type = def.get().argumentType();
            if (type.isEmpty() != args.isEmpty()) {
                error("ASSUMPTION_ARGUMENTS", type.isEmpty() ? name + " takes no arguments" : name + " needs at least one " + type.get().name(), assume);
                continue;
            }
            List<Object> values = new ArrayList<>();
            for (Expr arg : args) {
                if (!(arg instanceof Expr.Literal literalArg)) {
                    error("ASSUMPTION_ARGUMENTS", "An assumption's arguments are literals, known before anything runs", arg);
                    continue;
                }
                Literal literal = literal(literalArg);
                if (literal.type() != type.orElseThrow()) {
                    error("TYPE_MISMATCH", name + " takes " + type.get().name() + " arguments, not " + literal.type().name(), arg);
                    continue;
                }
                values.add(literal.value());
            }
            if (values.size() != args.size()) {
                continue;
            }
            Assumption made;
            try {
                made = def.get().make(values);
            } catch (IllegalArgumentException rejected) {
                error("ASSUMPTION_ARGUMENTS", rejected.getMessage(), assume);
                continue;
            }
            for (AssumptionDef.Intent intent : def.get().intents(made)) {
                if (!names.add(intent.key())) {
                    error("DUPLICATE_ASSUMPTION", intent.key() + " is assumed twice", assume);
                    continue;
                }
                assumptions.add(new Made(intent.key(), intent.assumption(), configuration, configuration == null ? 0 : switchings, assumptions.size()));
            }
            if (scan.isPresent() && lint) {
                def.get().lint(made, scan.get()).forEach(found -> warning(found.code(), found.message(), assume));
            }
        }
        return assumptions;
    }

    // Queries

    private Plan.Query query(QueryNode node, Scope outer, boolean topLevel) {
        if (!topLevel && !node.assuming().isEmpty() && defining == null) {
            error("ASSUMING_NOT_TOP_LEVEL", "'assuming' applies to a whole statement; move it to the end of the outer query",
                    node.assuming().getFirst());
        }
        if (!(node instanceof QueryNode.Comprehension comprehension)) {
            Plan.Source rows = flow((QueryNode.Flow) node, outer);
            return new Plan.Select(List.of(new Plan.Binding(FLOW, rows)), Optional.empty(), List.of(new Plan.Variable(FLOW, rows.element())),
                    List.of(FLOW));
        }
        Scope scope = new Scope(outer);
        List<Plan.Binding> bindings = new ArrayList<>();
        Set<String> earlier = new HashSet<>();
        for (QueryNode.Binding binding : comprehension.from().bindings()) {
            Optional<QueryNode.Flow> flow = binding.source() instanceof QueryNode.Subquery(QueryNode.Flow bound) ? Optional.of(bound) : Optional.empty();
            flow.ifPresent(boundFlows::add);
            Plan.Source source = bindingSource(binding.source(), comprehension.from().where(), earlier, scope);
            if (!scope.declare(binding.name(), source.element())) {
                error("DUPLICATE_VARIABLE", binding.name() + " is already a variable of this query", binding);
            }
            if (flow.isPresent() && !(source instanceof Plan.Invalid)) {
                waypointNames(flow.get(), new Plan.Variable(binding.name(), source.element()), scope);
            }
            bindings.add(new Plan.Binding(binding.name(), source));
            earlier.add(binding.name());
        }
        Optional<Plan.Value> where = comprehension.from().where().map(condition -> bool(condition, scope, "A where clause"));
        // Every row the where clause keeps has the symbols it narrowed its variables to.
        Scope narrowed = where.map(condition -> scope.narrow(narrowing(condition), variants(condition))).orElse(scope);
        return switch (comprehension) {
            case QueryNode.Exists ignored -> new Plan.Exists(bindings, where);
            case QueryNode.Select select -> select(select, bindings, where, narrowed);
        };
    }

    /**
     * A binding's source, where the where clause's narrowing of the bindings before it ({@code earlier}) counts, as
     * Java's narrowing where it binds a variable does: every row the where clause keeps has it, so
     * {@code from method m, m.annotation a, a.value* role where a == @Secured} reads {@code a.value} narrowed. A source
     * that checks without the narrowing is read without it. One that needs it is read under it, and only where the
     * narrowing isn't FALSE ({@link Plan.Guarded}): a row it excludes is dropped by the where clause anyway, so reading
     * its source there could only add diagnostics, or make the result partial, for nothing.
     */
    private Plan.Source bindingSource(QueryNode.Source written, Optional<Expr> where, Set<String> earlier, Scope scope) {
        if (where.isEmpty() || earlier.isEmpty() || written instanceof QueryNode.Relation) {
            return source(written, scope);
        }
        Optional<Plan.Value> guard = narrowingPart(where.get(), earlier).flatMap(part -> narrowingOnly(quietly(() -> value(part, scope))));
        if (guard.isEmpty() || !failsQuietly(() -> source(written, scope))) {
            return source(written, scope);
        }
        return new Plan.Guarded(guard.get(), source(written, scope.narrow(narrowing(guard.get()), variants(guard.get()))));
    }

    /**
     * The part of a where clause that may narrow the variables {@code earlier} names: its comparisons of one with an
     * annotation ({@code a == @X}, {@code a === @X}) or of one's attribute with a string ({@code s.grammar == "g"}),
     * through {@code and} (either side's, or both) and {@code or} (only where both sides have one). Wherever the where
     * clause isn't FALSE, neither is this.
     */
    private static Optional<Expr> narrowingPart(Expr where, Set<String> earlier) {
        if (!(where instanceof Expr.Binary binary)) {
            return Optional.empty();
        }
        return switch (binary.op()) {
            case AND, OR -> {
                Optional<Expr> left = narrowingPart(binary.left(), earlier);
                Optional<Expr> right = narrowingPart(binary.right(), earlier);
                if (left.isPresent() && right.isPresent()) {
                    yield Optional.of(new Expr.Binary(binary.op(), left.get(), right.get()));
                }
                yield binary.op() == Expr.Op.AND ? left.or(() -> right) : Optional.empty();
            }
            case EQ, IDENTICAL -> narrowingAtom(binary.left(), binary.right(), earlier) || narrowingAtom(binary.right(), binary.left(), earlier)
                    ? Optional.of(binary) : Optional.empty();
            default -> Optional.empty();
        };
    }

    private static boolean narrowingAtom(Expr side, Expr other, Set<String> earlier) {
        return side instanceof Expr.Name name && earlier.contains(name.name()) && other instanceof Expr.AnnotationRef
                || side instanceof Expr.Get get && get.target() instanceof Expr.Name target && earlier.contains(target.name()) && other instanceof Expr.Str;
    }

    /** Only what narrows in {@code value}, as {@link #narrowing(Plan.Value)} and {@link #variants} read it: the guard. */
    private static Optional<Plan.Value> narrowingOnly(Plan.Value value) {
        return switch (value) {
            case Plan.And and -> {
                Optional<Plan.Value> left = narrowingOnly(and.left());
                Optional<Plan.Value> right = narrowingOnly(and.right());
                yield left.isPresent() && right.isPresent() ? Optional.of(new Plan.And(left.get(), right.get())) : left.or(() -> right);
            }
            case Plan.Or or -> {
                Optional<Plan.Value> left = narrowingOnly(or.left());
                Optional<Plan.Value> right = narrowingOnly(or.right());
                yield left.isPresent() && right.isPresent() ? Optional.of(new Plan.Or(left.get(), right.get())) : Optional.empty();
            }
            default -> narrowing(value).isEmpty() && variants(value).isEmpty() ? Optional.empty() : Optional.of(value);
        };
    }

    /** {@code check}, reporting nothing and recording no names: for a part checked again for real. */
    private <T> T quietly(java.util.function.Supplier<T> check) {
        Problems outerProblems = problems;
        boolean outerRecording = recording;
        problems = new Problems();
        recording = false;
        try {
            return check.get();
        } finally {
            problems = outerProblems;
            recording = outerRecording;
        }
    }

    /** Whether {@code check} finds an error, checked {@link #quietly}. */
    private boolean failsQuietly(java.util.function.Supplier<?> check) {
        return quietly(() -> {
            check.get();
            return problems.hasErrors();
        });
    }

    /**
     * A select's columns and keys, in the scope the where clause narrows. Grouped (by {@code groupedBy}, or by a
     * {@code count()} column), each column and {@code orderedBy} key is a {@code groupedBy} key, written as it is
     * there, or {@code count()}.
     */
    private Plan.Select select(QueryNode.Select select, List<Plan.Binding> bindings, Optional<Plan.Value> where, Scope narrowed) {
        List<String> names = select.columns().stream().map(Printer::print).toList();
        // The spreads the columns and keys write, each once, inner ones first: a variable each, bound after the where.
        List<Expr.Spread> written = new ArrayList<>();
        java.util.stream.Stream.of(select.columns(), select.groupedBy(), select.orderedBy()).flatMap(List::stream)
                .forEach(expr -> spreads(expr, written));
        Scope scope = new Scope(narrowed);
        List<Plan.Binding> spreads = new ArrayList<>();
        for (Expr.Spread spread : written) {
            Plan.Source elements = elements(spread, scope);
            scope.spread(spread, elements.element());
            spreads.add(new Plan.Binding(Printer.print(spread), elements));
        }
        if (select.groupedBy().isEmpty() && select.columns().stream().noneMatch(Checker::isCount)) {
            return new Plan.Select(bindings, where, List.of(), select.columns().stream().map(column -> value(column, scope)).toList(), names,
                    select.orderedBy().stream().map(key -> order(key, leaf -> value(leaf, scope))).toList(), spreads);
        }
        List<Plan.Value> keys = select.groupedBy().stream().map(key -> value(key, scope)).toList();
        return new Plan.Select(bindings, where, keys,
                select.columns().stream().map(column -> groupValue(column, select.groupedBy(), keys, "column")).toList(), names,
                select.orderedBy().stream().map(key -> order(key, leaf -> groupValue(leaf, select.groupedBy(), keys, "orderedBy key"))).toList(),
                spreads);
    }

    /** The spreads {@code expr} writes, added to {@code out} once each, a spread after those inside it. */
    private static void spreads(Expr expr, List<Expr.Spread> out) {
        switch (expr) {
            case Expr.Spread spread -> {
                spreads(spread.target(), out);
                if (!out.contains(spread)) {
                    out.add(spread);
                }
            }
            case Expr.Get get -> spreads(get.target(), out);
            case Expr.Qualified qualified -> spreads(qualified.target(), out);
            case Expr.GrammarQualified qualified -> spreads(qualified.target(), out);
            case Expr.Index index -> spreads(index.target(), out);
            case Expr.Call call -> call.args().forEach(arg -> spreads(arg, out));
            case Expr.OrUnknown call -> spreads(call.call(), out);
            case Expr.Binary binary -> {
                spreads(binary.left(), out);
                spreads(binary.right(), out);
            }
            case Expr.Not not -> spreads(not.operand(), out);
            case Expr.Merge merge -> {
                spreads(merge.left(), out);
                spreads(merge.right(), out);
            }
            default -> {
            }
        }
    }

    /**
     * {@code m.tags*}: the elements of a list, a row each, of the list's element type. The list is read where the spread
     * is: as a binding's source, in the scope {@link #bindingSource} gives it, where the where clause's narrowing of the
     * bindings before it counts.
     */
    private Plan.Source elements(Expr.Spread spread, Scope scope) {
        Plan.Value list = value(spread.target(), scope);
        if (list.type() == Prim.ERROR) {
            return new Plan.Invalid();
        }
        if (!(list.type() instanceof ListType<?> type)) {
            error("TYPE_MISMATCH", Printer.print(spread) + " is a row per element of a list, and " + Printer.print(spread.target()) + " is "
                    + article(list.type()), spread);
            return new Plan.Invalid();
        }
        return new Plan.Elements(list, type.element());
    }

    /** An {@code orderedBy} key: its values ({@code leaf} checks each), merged with {@code and}, keys of one type. */
    private Plan.Order order(Expr key, java.util.function.Function<Expr, Plan.Value> leaf) {
        if (!(key instanceof Expr.Merge merge)) {
            return new Plan.Key(leaf.apply(key));
        }
        Plan.Order left = order(merge.left(), leaf);
        Plan.Order right = order(merge.right(), leaf);
        QType<?> leftType = mergedType(left);
        QType<?> rightType = mergedType(right);
        if (leftType != Prim.ERROR && rightType != Prim.ERROR && !leftType.equals(rightType)) {
            error("TYPE_MISMATCH", "'and' merges two keys into one order, so they have one type; " + Printer.print(merge.left()) + " is "
                    + article(leftType) + " and " + Printer.print(merge.right()) + " " + article(rightType), merge);
        }
        return new Plan.Merge(left, right);
    }

    /** The type of the values a merge orders by. */
    private static QType<?> mergedType(Plan.Order order) {
        return switch (order) {
            case Plan.Key key -> key.value().type();
            case Plan.Merge merge -> mergedType(merge.left());
        };
    }

    private Plan.Value groupValue(Expr expr, List<Expr> written, List<Plan.Value> keys, String what) {
        if (isCount(expr)) {
            return new Plan.Count();
        }
        int index = written.indexOf(expr);
        if (index >= 0) {
            return new Plan.GroupKey(index, keys.get(index).type());
        }
        error("NOT_GROUPED", "In a grouped select, each " + what + " is a groupedBy key, written as it is there, or count(); "
                + Printer.print(expr) + " is neither" + (written.isEmpty() ? "; to group by it, write 'groupedBy " + Printer.print(expr) + "'" : ""),
                expr);
        return new Plan.Invalid();
    }

    /** {@code count()}, the one aggregate. */
    private static boolean isCount(Expr expr) {
        return expr instanceof Expr.Call call && call.function().equals(Schema.COUNT) && call.args().isEmpty();
    }

    /**
     * A flow's rows: its subject a field or a class, its endpoints method references or rows of the schema's method
     * type, and a pinned parameter that fits an int.
     */
    private Plan.Source flow(QueryNode.Flow flow, Scope scope) {
        Optional<FlowDef<?>> def = schema.flow();
        if (def.isEmpty()) {
            error("NO_FLOW", "No schema says what 'flow' means; the spring module's does", flow);
            return new Plan.Invalid();
        }
        Optional<Domain> home = schema.domainOf(def.get());
        if (!visible(home, null)) {
            error("NO_FLOW", "'flow' " + bringIn(home.stream().toList()), flow);
            return new Plan.Invalid();
        }
        Plan.Value subject = value(flow.subject(), scope);
        boolean valid = subject.type() != Prim.ERROR;
        if (valid && subject.type() != Builtins.FIELD_REF && subject.type() != Builtins.TYPE_REF) {
            error("FLOW_SUBJECT", "A flow follows a field (B#foo) or every field of a class (B), not " + article(subject.type()), flow.subject());
            valid = false;
        }
        Optional<Plan.Endpoint> source = flow.source().map(endpoint -> endpoint(endpoint, def.get(), "source", scope));
        List<QueryNode.Waypoint> waypoints = flow.through().map(QueryNode.Waypoints::leaves).orElse(List.of());
        List<Plan.Endpoint> through = waypoints.stream().map(waypoint -> endpoint(waypoint.endpoint(), def.get(), "waypoint", scope)).toList();
        FlowDef.Shape shape = flow.through().map(written -> shape(written, new int[1])).orElse(FlowDef.Shape.inOrder(0));
        for (QueryNode.Waypoint waypoint : waypoints) {
            if (waypoint.name().isEmpty()) {
                continue;
            }
            if (!boundFlows.contains(flow)) {
                error("WAYPOINT_NAME_UNBOUND", "A waypoint's name binds beside the flow's variable: bind the flow, from (flow ...) f, and select "
                        + waypoint.name().get() + " there", waypoint);
                valid = false;
            } else if (def.get().waypoints().isEmpty()) {
                error("WAYPOINT_NAME_UNBOUND", "This schema's flow rows don't say which call crossed each waypoint, so a waypoint can't be named",
                        waypoint);
                valid = false;
            }
        }
        Optional<Plan.Endpoint> sink = flow.sink().map(endpoint -> endpoint(endpoint, def.get(), "sink", scope));
        Optional<Integer> param = Optional.empty();
        if (flow.param().isPresent()) {
            if (flow.param().get() > Integer.MAX_VALUE) {
                error("FLOW_PARAM", "A method has fewer than " + flow.param().get() + " parameters", flow);
                valid = false;
            } else {
                param = Optional.of(flow.param().get().intValue());
            }
        }
        // A sink of parameters already says which parameters, and that values enter them.
        if (sink.orElse(null) instanceof Plan.ParameterRows && (flow.param().isPresent() || flow.returns())) {
            error("FLOW_PARAM", "A sink of parameters says which parameters the values reach; it takes no " + (flow.returns() ? "return" : "param"),
                    flow);
            valid = false;
        }
        if (!valid || source.filter(Checker::invalid).isPresent() || sink.filter(Checker::invalid).isPresent()
                || through.stream().anyMatch(Checker::invalid)) {
            return new Plan.Invalid();
        }
        return new Plan.FlowRows(def.get(), subject, source, through, shape, sink, param, flow.returns());
    }

    /** How written waypoints combine, numbering them left to right from {@code next[0]}. */
    private static FlowDef.Shape shape(QueryNode.Waypoints written, int[] next) {
        return switch (written) {
            case QueryNode.Waypoint ignored -> new FlowDef.Leaf(next[0]++);
            case QueryNode.InOrder inOrder -> new FlowDef.InOrder(inOrder.parts().stream().map(part -> shape(part, next)).toList());
            case QueryNode.AnyOf anyOf -> new FlowDef.AnyOf(anyOf.parts().stream().map(part -> shape(part, next)).toList());
        };
    }

    /**
     * A bound flow's named waypoints ({@code through e as n}), each a name beside the flow's variable for the call its
     * row crossed there: {@code f.waypoints[i]}, as the schema's flow says, UNKNOWN on a row whose route took another
     * alternative.
     */
    private void waypointNames(QueryNode.Flow flow, Plan.Variable row, Scope scope) {
        Optional<FlowDef<?>> def = schema.flow();
        if (def.isEmpty() || def.get().waypoints().isEmpty() || flow.through().isEmpty()) {
            return;
        }
        Attr<?, ?> attribute = def.get().waypoints().get();
        QType<?> element = ((ListType<?>) attribute.type()).element();
        List<QueryNode.Waypoint> waypoints = flow.through().get().leaves();
        for (int i = 0; i < waypoints.size(); i++) {
            Optional<String> name = waypoints.get(i).name();
            if (name.isPresent() && !scope.alias(name.get(), new Plan.Element(new Plan.Get(row, attribute), i, element,
                    Optional.of("the route crossed no call at waypoint " + name.get() + ": it took another alternative")))) {
                error("DUPLICATE_VARIABLE", name.get() + " is already a variable of this query", waypoints.get(i));
            }
        }
    }

    private Plan.Endpoint endpoint(QueryNode.Endpoint endpoint, FlowDef<?> flow, String role, Scope scope) {
        return switch (endpoint) {
            case Expr.MethodRef method -> new Plan.MethodReference(value(method, scope));
            case QueryNode.Invoke invoke -> methodRows(source(invoke, scope), flow, role, invoke);
            case QueryNode.Subquery subquery -> methodRows(source(subquery, scope), flow, role, subquery);
        };
    }

    /**
     * A definition's or subquery's rows: methods, or the schema's parameters, when it has a type for them: for a source
     * values entering their methods, for a sink values reaching them as calls' arguments.
     */
    private Plan.Endpoint methodRows(Plan.Source rows, FlowDef<?> flow, String role, Node at) {
        if (rows.element() == Prim.ERROR || rows.element() == flow.methods()) {
            return new Plan.MethodRows(rows);
        }
        boolean waypoint = role.equals("waypoint");
        if (!waypoint && flow.parameters().filter(type -> type == rows.element()).isPresent()) {
            return new Plan.ParameterRows(rows);
        }
        if (waypoint && flow.calls().filter(type -> type == rows.element()).isPresent()) {
            return new Plan.CallRows(rows);
        }
        String expected = flow.methods().name() + (waypoint ? flow.calls() : flow.parameters()).map(type -> " or " + type.name()).orElse("");
        error("TYPE_MISMATCH", "A flow's " + role + " is " + expected + " values, not " + rows.element().name() + " values", at);
        return new Plan.MethodRows(new Plan.Invalid());
    }

    private static boolean invalid(Plan.Endpoint endpoint) {
        return switch (endpoint) {
            case Plan.MethodReference reference -> reference.method().type() == Prim.ERROR;
            case Plan.MethodRows rows -> rows.methods() instanceof Plan.Invalid;
            case Plan.ParameterRows rows -> rows.parameters() instanceof Plan.Invalid;
            case Plan.CallRows rows -> rows.calls() instanceof Plan.Invalid;
        };
    }

    private Plan.Source source(QueryNode.Source source, Scope scope) {
        return switch (source) {
            case QueryNode.Relation relation -> relation(relation.name(), relation);
            case QueryNode.Invoke invoke -> {
                Plan.Definition definition = definitions.get(invoke.function());
                if (definition != null) {
                    touched.addAll(definition.domains());
                }
                if (definition == null) {
                    Optional<Schema.Name> found = invoke.function().equals(defining) ? Optional.empty()
                            : lookup(invoke.function(), "UNKNOWN_FUNCTION", "function or definition", invoke);
                    if (found.isPresent() && found.get().def() instanceof dev.crain.bjteprobe.query.dsl.Def) {
                        definition = domainDefinition(found.get());
                        touched.addAll(definition.domains());
                    } else if (found.isPresent()) {
                        error(found.get().def() instanceof RelationDef<?> ? "UNKNOWN_FUNCTION" : "NOT_ROWS", found.get().def() instanceof RelationDef<?>
                                ? invoke.function() + " is a relation, not a function or definition; bind it: from " + invoke.function() + " x"
                                : invoke.function() + " returns a value, not rows", invoke);
                        yield new Plan.Invalid();
                    } else {
                        if (invoke.function().equals(defining)) {
                            unknownFunction(invoke.function(), invoke, null);
                        }
                        yield new Plan.Invalid();
                    }
                }
                if (!(definition.body() instanceof Plan.Select select) || select.columns().size() != 1) {
                    error("NOT_ROWS", invoke.function() + " doesn't return rows" + (definition.body() instanceof Plan.Exists
                            ? "; its answer is a truth value, so use it in a where clause" : ""), invoke);
                    yield new Plan.Invalid();
                }
                yield new Plan.DefRows(definition, arguments(invoke.function(), definition.params(), invoke.args(), scope, invoke));
            }
            case QueryNode.Subquery subquery -> {
                Plan.Query query = query(subquery.query(), scope, false);
                if (query instanceof Plan.Select select && select.columns().size() == 1) {
                    yield new Plan.Nested(select);
                }
                error("SUBQUERY_COLUMNS", "A subquery bound to a variable selects exactly one column", subquery);
                yield new Plan.Invalid();
            }
            case QueryNode.Navigate navigate -> navigate(navigate, scope);
            case Expr.Spread spread -> elements(spread, scope);
        };
    }

    /** The relation {@code written} ({@code bean}, or qualified by its domain: {@code beans.bean}), at {@code at}. */
    private Plan.Source relation(String written, Node at) {
        boolean isRelation = schema.lookup(written, this::inScope) instanceof Schema.Found found && found.name().def() instanceof RelationDef<?>;
        if (!isRelation && definitions.containsKey(written)) {
            error("NOT_A_RELATION", written + " is a definition; call it: " + written + "(...)", at);
            return new Plan.Invalid();
        }
        Optional<Schema.Name> found = lookup(written, "UNKNOWN_RELATION", "relation", at);
        if (found.isEmpty()) {
            return new Plan.Invalid();
        }
        if (found.get().def() instanceof RelationDef<?> relation) {
            return new Plan.RelationScan(relation);
        }
        error("NOT_A_RELATION", written + " is a " + found.get().kind() + "; call it: " + written + "(...)", at);
        return new Plan.Invalid();
    }

    /**
     * The dotted text of a name and the names read from it ({@code spring.web.endpoint}) when its first part is no
     * variable here: a relation qualified by its domain, or a type name.
     */
    private static Optional<String> dottedName(Expr expr, Scope scope) {
        return switch (expr) {
            case Expr.Name name -> scope.lookup(name.name()).isPresent() ? Optional.empty() : Optional.of(name.name());
            case Expr.Get get -> dottedName(get.target(), scope).map(target -> target + "." + get.attribute());
            default -> Optional.empty();
        };
    }

    /** {@code m.annotation}: a multi-valued attribute of an earlier variable's value, whose rows the new variable ranges over. */
    private Plan.Source navigate(QueryNode.Navigate navigate, Scope scope) {
        // web.endpoint: a relation its domain qualifies, when the first part is no variable and some domain registers it.
        Optional<String> qualified = dottedName(navigate.target(), scope).map(target -> target + "." + navigate.attribute());
        if (qualified.isPresent() && !(schema.lookup(qualified.get(), domain -> true) instanceof Schema.Missing)) {
            return relation(qualified.get(), navigate);
        }
        Plan.Value target = value(navigate.target(), scope);
        if (target.type() == Prim.ERROR) {
            return new Plan.Invalid();
        }
        String written = Printer.print(navigate.target()) + "." + navigate.attribute();
        if (!(target.type() instanceof EntityType<?> entity)) {
            error("NO_SUCH_ATTRIBUTE", target.type().name() + " values have no attributes, so " + written + " has no rows", navigate);
            return new Plan.Invalid();
        }
        Optional<? extends MultiAttr<?, ?>> many = entity.many(navigate.attribute());
        if (many.isPresent()) {
            Optional<Domain> home = schema.domainOf(many.get());
            if (!visible(home, navigate)) {
                error("NO_SUCH_ATTRIBUTE", entity.name() + "'s " + navigate.attribute() + " " + bringIn(home.stream().toList()), navigate);
                return new Plan.Invalid();
            }
            return new Plan.Navigate(target, implied(many.get()));
        }
        if (entity.attribute(navigate.attribute()).isPresent()) {
            error("NOT_ROWS", written + " is one value, not rows; read it in where or select, or bind a multi-valued attribute"
                    + manyAttributes(entity), navigate);
        } else {
            error("NO_SUCH_ATTRIBUTE", entity.name() + " has no multi-valued attribute " + navigate.attribute() + manyAttributes(entity), navigate);
        }
        return new Plan.Invalid();
    }

    /**
     * What a navigation means here: a domain in scope that reads it its own way ({@code m.callers} under
     * {@code with domain spring} follows {@code targets(c)}), else the attribute itself. Only a domain the query brings
     * in counts: not when names are read with every domain in scope (resolving a Java DSL query, checking a domain's
     * definition), so a definition reads the same graph wherever it is called.
     */
    private MultiAttr<?, ?> implied(MultiAttr<?, ?> attribute) {
        if (everyDomain) {
            if (recording) {
                implying.addAll(schema.implied(attribute).keySet());
            }
            return attribute;
        }
        for (Map.Entry<Domain, MultiAttr<?, ?>> entry : schema.implied(attribute).entrySet()) {
            if (domains.includes(entry.getKey())) {
                return entry.getValue();
            }
        }
        return attribute;
    }

    /** The multi-valued attributes of {@code entity} a query here may bind, for a message: those of domains out of scope aren't. */
    private String manyAttributes(EntityType<?> entity) {
        List<String> names = entity.manyAttributes().stream().filter(many -> schema.domainOf(many).map(this::inScope).orElse(true))
                .map(MultiAttr::name).toList();
        return names.isEmpty() ? "; " + entity.name() + " has none" : "; " + entity.name() + " has " + String.join(", ", names);
    }

    // Values

    private Plan.Value bool(Expr expr, Scope scope, String what) {
        Plan.Value value = value(expr, scope);
        expect(value, Prim.BOOL, what, expr);
        return value;
    }

    private Plan.Value value(Expr expr, Scope scope) {
        return switch (expr) {
            case Expr.Literal literal -> {
                Literal checked = literal(literal);
                yield new Plan.Literal(checked.value(), checked.type());
            }
            case Expr.Name name -> name(name, scope);
            case Expr.AnnotationRef annotation -> annotation(annotation.name(), annotation);
            case Expr.Get get -> {
                Optional<Expr> qualified = longestQualifier(get);
                if (qualified.isPresent()) {
                    yield value(qualified.get(), scope);
                }
                Optional<String> typeName = typeName(get, scope);
                if (typeName.isPresent()) {
                    yield typeSymbol(typeName.get(), get).<Plan.Value>map(symbol -> new Plan.Literal(symbol, Builtins.TYPE_REF))
                            .orElseGet(Plan.Invalid::new);
                }
                Plan.Value target = value(get.target(), scope);
                if (target.type() == Prim.ERROR) {
                    yield new Plan.Invalid();
                }
                if (!(target.type() instanceof EntityType<?> entity)) {
                    error("NO_SUCH_ATTRIBUTE", target.type().name() + " values have no attributes", get);
                    yield new Plan.Invalid();
                }
                Optional<? extends Attr<?, ?>> attribute = entity.attribute(get.attribute());
                if (attribute.isPresent()) {
                    yield new Plan.Get(target, attribute.get());
                }
                if (entity.many(get.attribute()).isPresent()) {
                    error("NOT_A_VALUE", Printer.print(get) + " is rows, not one value; bind them in the from clause: from ..., "
                            + Printer.print(get) + " x", get);
                    yield new Plan.Invalid();
                }
                if (entity.discriminator().isPresent() && target instanceof Plan.Variable variable) {
                    Optional<Plan.Value> read = variantAttribute(variable, entity, get, scope);
                    if (read.isPresent()) {
                        yield read.get();
                    }
                }
                Optional<Matcher<?, ?>> narrowing = schema.narrowing(entity);
                if (narrowing.isPresent() && target instanceof Plan.Variable variable
                        && (scope.narrowing(variable.name()).isPresent() || !schema.owners(get.attribute()).isEmpty())) {
                    yield symbolAttribute(variable, narrowing.get(), get, scope);
                }
                error("NO_SUCH_ATTRIBUTE", entity.name() + " has no attribute " + get.attribute() + "; it has "
                        + entity.attributes().stream().map(Attr::name).collect(Collectors.joining(", ")), get);
                yield new Plan.Invalid();
            }
            case Expr.Qualified qualified -> qualified(qualified, scope);
            case Expr.GrammarQualified qualified -> variantQualified(qualified, scope);
            case Expr.Call call -> call(call, scope);
            case Expr.OrUnknown call -> {
                Plan.Value value = call(call.call(), scope);
                yield value.type() == Prim.ERROR ? value : new Plan.OrUnknown(value);
            }
            case Expr.Not not -> new Plan.Not(bool(not.operand(), scope, "The operand of 'not'"));
            case Expr.Binary binary -> binary(binary, scope);
            case Expr.Index index -> {
                Plan.Value target = value(index.target(), scope);
                if (target.type() == Prim.ERROR) {
                    yield new Plan.Invalid();
                }
                if (!(target.type() instanceof ListType<?> list)) {
                    error("TYPE_MISMATCH", Printer.print(index) + " selects from a list, and " + Printer.print(index.target()) + " is "
                            + article(target.type()), index);
                    yield new Plan.Invalid();
                }
                yield switch (index.selector()) {
                    case Expr.At at -> new Plan.Element(target, at.index(), list.element());
                    case Expr.Slice slice -> new Plan.Slice(target, slice.from(), slice.to(), list);
                };
            }
            case Expr.Merge merge -> notAValue("and", merge);
            case Expr.Spread spread -> scope.spread(spread).<Plan.Value>map(type -> new Plan.Variable(Printer.print(spread), type)).orElseGet(() -> {
                error("MISPLACED_SPREAD", Printer.print(spread) + " is a row per element of " + Printer.print(spread.target()) + ": a spread is a "
                        + "column or a groupedBy or orderedBy key of a select, or a binding's source; to filter the elements, bind them: from ..., "
                        + Printer.print(spread) + " x", spread);
                return new Plan.Invalid();
            });
            case Expr.MethodRef method -> typeSymbol(method.type(), method).<Plan.Value>map(owner -> new Plan.Literal(
                    new MemberRef.Method(owner, method.name().equals("new") ? MemberRef.CONSTRUCTOR : method.name(), method.params()),
                    Builtins.METHOD_REF)).orElseGet(Plan.Invalid::new);
            case Expr.FieldRef field -> typeSymbol(field.type(), field).<Plan.Value>map(owner -> new Plan.Literal(
                    new MemberRef.Field(owner, field.name()), Builtins.FIELD_REF)).orElseGet(Plan.Invalid::new);
        };
    }

    /**
     * {@code a.value}: a typed attribute of the symbol {@code a} is, which only a where clause can say. {@code a} must
     * be narrowed here, to symbols that each have the attribute; its type is the union of theirs.
     */
    private Plan.Value symbolAttribute(Plan.Variable variable, Matcher<?, ?> matcher, Expr.Get get, Scope scope) {
        String name = get.attribute();
        Optional<List<TypeSym>> narrowed = scope.narrowing(variable.name());
        if (narrowed.isEmpty()) {
            String a = variable.name();
            List<TypeSym> owners = schema.owners(name);
            String several = owners.size() < 2 ? ""
                    : "; for several, write '" + a + " == " + written(owners.get(0)) + " or " + a + " == " + written(owners.get(1)) + "'";
            error("NEEDS_NARROWING", a + "." + name + " needs to know which annotation " + a + " is: narrow " + a + " first, with '" + a
                    + " == " + written(owners.getFirst()) + " and ...' in the where clause (" + name + " is an attribute of "
                    + owners.stream().map(this::written).collect(Collectors.joining(", ")) + several + ")", get);
            return new Plan.Invalid();
        }
        if (narrowed.get().isEmpty()) {
            error("NO_SUCH_ATTRIBUTE", "No row can be every annotation " + variable.name() + " is compared with here, so "
                    + variable.name() + " has no attribute " + name, get);
            return new Plan.Invalid();
        }
        Optional<Plan.Value> shorthand = shorthand(variable, matcher, name, narrowed.get());
        if (shorthand.isPresent()) {
            return shorthand.get();
        }
        List<AttrSym<?>> attributes = new ArrayList<>();
        List<TypeSym> lacking = new ArrayList<>();
        for (TypeSym symbol : narrowed.get()) {
            schema.attribute(symbol, name).ifPresentOrElse(attributes::add, () -> lacking.add(symbol));
        }
        String a = variable.name();
        if (!lacking.isEmpty()) {
            String may = narrowed.get().size() == 1 ? a + " is " + written(narrowed.get().getFirst())
                    : a + " may be " + narrowed.get().stream().map(this::written).collect(Collectors.joining(" or "));
            String why = lacking.stream().map(this::written).collect(Collectors.joining(" and ")) + (lacking.size() == 1 ? " has" : " have")
                    + " no attribute " + name + ", and " + may + " here (" + lacking.stream().map(symbol -> written(symbol) + " has "
                            + describeAttributes(symbol)).collect(Collectors.joining("; ")) + ")";
            if (attributes.isEmpty()) {
                boolean shorthands = narrowed.get().size() > 1 && narrowed.get().stream().allMatch(symbol -> schema.attribute(symbol, VALUE)
                        .filter(value -> value.type() instanceof EntityType<?> type && type.attribute(name).isPresent()).isPresent());
                error("NO_SUCH_ATTRIBUTE", why + (shorthands ? "; " + a + "." + name + " is short for " + a + "." + VALUE + "." + name
                        + " only where " + a + " is narrowed to one annotation" : ""), get);
            } else {
                // Not aligned: some members of the union declare it. A later where conjunct narrows the rows; a qualifier the value.
                TypeSym owner = attributes.getFirst().owner();
                error("NEEDS_NARROWING", a + "." + name + " needs " + a + " narrowed further: " + why + "; add 'and " + a + " == " + written(owner)
                        + "' to the where clause, or read it on " + written(owner) + "'s rows only, with no value on the others: "
                        + qualifiedRead(a, owner, name), get);
            }
            return new Plan.Invalid();
        }
        QType<?> type = UnionType.of(attributes.stream().<QType<?>>map(AttrSym::type).toList());
        if (type instanceof UnionType && get != mixedAllowed) {
            String types = attributes.stream().map(attribute -> article(attribute.type()) + " on " + written(attribute.owner()))
                    .collect(Collectors.joining(" and "));
            error("MIXED_TYPES", a + "." + name + " is " + types + ", so its values would mix types: read one annotation's ("
                    + qualifiedRead(a, attributes.getFirst().owner(), name) + "), narrow " + a + " further, or convert it: str(" + a + "."
                    + name + "), type(" + a + "." + name + ")", get);
            return new Plan.Invalid();
        }
        return new Plan.SymbolGet(variable, matcher, attributes, type);
    }

    /**
     * {@code a.@PreAuthorize.value}: the typed attribute of the annotation named, which the where clause must narrow
     * {@code a} to (alone, or in a union). A row that is another annotation of the union has no value (the eager
     * reading): the plan reads only this annotation's attribute, so it is the plan of {@code a.value} where
     * {@code a} is narrowed to this annotation alone.
     */
    private Plan.Value qualified(Expr.Qualified qualified, Scope scope) {
        Plan.Value target = value(qualified.target(), scope);
        Plan.Value annotation = schema.symbols().lookup(qualified.annotation(), imported) instanceof SymbolTable.Missing
                && qualified.annotation().indexOf('.') < 0
                ? unknownQualifier(qualified)
                : annotation(qualified.annotation(), qualified);
        if (target.type() == Prim.ERROR || !(annotation instanceof Plan.Literal literal)) {
            return new Plan.Invalid();
        }
        TypeSym symbol = (TypeSym) literal.value();
        String written = Printer.print(qualified);
        Optional<Matcher<?, ?>> matcher = schema.narrowing(target.type());
        if (matcher.isEmpty() || !(target instanceof Plan.Variable variable)) {
            error("NO_SUCH_ATTRIBUTE", written + " reads an annotation's attribute, which only a variable over annotation rows has; "
                    + Printer.print(qualified.target()) + " is " + article(target.type()), qualified);
            return new Plan.Invalid();
        }
        Optional<AttrSym<?>> attribute = schema.attribute(symbol, qualified.attribute());
        if (attribute.isEmpty()) {
            error("NO_SUCH_ATTRIBUTE", written(symbol) + " has no attribute " + qualified.attribute() + " (it has " + describeAttributes(symbol) + ")",
                    qualified);
            return new Plan.Invalid();
        }
        Optional<List<TypeSym>> narrowed = scope.narrowing(variable.name());
        if (narrowed.isEmpty() || !narrowed.get().contains(symbol)) {
            String a = variable.name();
            error("NEEDS_NARROWING", written + " reads " + written(symbol) + "'s " + qualified.attribute() + ", so the where clause must narrow "
                    + a + " to " + written(symbol) + ": write '" + a + " == " + written(symbol) + " and ...'"
                    + narrowed.map(symbols -> symbols.isEmpty() ? "; here no row can be every annotation " + a + " is compared with"
                            : "; here " + a + " is " + symbols.stream().map(this::written).collect(Collectors.joining(" or "))).orElse(""), qualified);
            return new Plan.Invalid();
        }
        return new Plan.SymbolGet(variable, matcher.get(), List.of(attribute.get()), attribute.get().type());
    }

    /**
     * {@code s.matcherKind}: an attribute of the variant {@code s} is (the grammar whose trace step it is), which only a
     * where clause can say ({@code s.grammar == "httpSecurity"}). Narrowed to several ({@code or}), the attribute is
     * aligned when each declares it, itself or through a family they share, with one type; each row reads its own
     * variant's. Empty when {@code s} isn't narrowed and no variant declares it: the type has no such attribute at all.
     */
    private Optional<Plan.Value> variantAttribute(Plan.Variable variable, EntityType<?> entity, Expr.Get get, Scope scope) {
        String name = get.attribute();
        String s = variable.name();
        Attr<?, String> discriminator = entity.discriminator().orElseThrow();
        String by = discriminator.name();
        Optional<List<Variant<?>>> narrowed = scope.variants(s);
        if (narrowed.isEmpty()) {
            List<Variant<?>> declaring = entity.variants().stream().<Variant<?>>map(variant -> variant)
                    .filter(variant -> variant.attribute(name).isPresent()).toList();
            if (declaring.isEmpty()) {
                return Optional.empty();
            }
            Variant<?> first = declaring.getFirst();
            String several = declaring.size() < 2 ? ""
                    : "; for several, write '" + discriminated(s, discriminator, declaring.get(0)) + " or "
                            + discriminated(s, discriminator, declaring.get(1)) + "'";
            error("NEEDS_NARROWING", s + "." + name + " needs to know which " + by + " " + s + " is: narrow " + s + " first, with '"
                    + discriminated(s, discriminator, first) + " and ...' in the where clause, or read it on " + first + "'s rows only, with no "
                    + "value on the others: " + variantRead(s, first, name) + " (" + name + " is an attribute of "
                    + declaring.stream().map(Variant::name).collect(Collectors.joining(", ")) + several + ")", get);
            return Optional.of(new Plan.Invalid());
        }
        if (narrowed.get().isEmpty()) {
            error("NO_SUCH_ATTRIBUTE", "No row can be every " + by + " " + s + " is compared with here, so " + s + " has no attribute " + name, get);
            return Optional.of(new Plan.Invalid());
        }
        Map<String, Attr<?, ?>> found = new LinkedHashMap<>();
        List<Variant<?>> lacking = new ArrayList<>();
        for (Variant<?> variant : narrowed.get()) {
            variant.attribute(name).ifPresentOrElse(attribute -> found.put(variant.name(), attribute), () -> lacking.add(variant));
        }
        if (!lacking.isEmpty()) {
            String may = narrowed.get().size() == 1 ? s + " is " + narrowed.get().getFirst()
                    : s + " may be " + narrowed.get().stream().map(Variant::name).collect(Collectors.joining(" or "));
            String why = lacking.stream().map(Variant::name).collect(Collectors.joining(" and ")) + (lacking.size() == 1 ? " has" : " have")
                    + " no attribute " + name + ", and " + may + " here (" + lacking.stream().map(variant -> variant + " has "
                            + describeAttributes(variant)).collect(Collectors.joining("; ")) + ")";
            if (found.isEmpty()) {
                error("NO_SUCH_ATTRIBUTE", why, get);
            } else {
                // Not aligned: some members of the union declare it. A later where conjunct narrows the rows; a qualifier the value.
                Variant<?> owner = narrowed.get().stream().filter(variant -> found.containsKey(variant.name())).findFirst().orElseThrow();
                error("NEEDS_NARROWING", s + "." + name + " needs " + s + " narrowed further: " + why + "; add 'and "
                        + discriminated(s, discriminator, owner) + "' to the where clause, or read it on " + owner + "'s rows only, with no value "
                        + "on the others: " + variantRead(s, owner, name), get);
            }
            return Optional.of(new Plan.Invalid());
        }
        for (Variant<?> variant : narrowed.get()) {
            if (!visibleAttribute(variant, name, get)) {
                return Optional.of(new Plan.Invalid());
            }
        }
        QType<?> type = UnionType.of(found.values().stream().<QType<?>>map(Attr::type).toList());
        if (type instanceof UnionType && get != mixedAllowed) {
            String types = found.entrySet().stream().map(entry -> article(entry.getValue().type()) + " on " + entry.getKey())
                    .collect(Collectors.joining(" and "));
            error("MIXED_TYPES", s + "." + name + " is " + types + ", so its values would mix types: read one " + by + "'s ("
                    + variantRead(s, narrowed.get().getFirst(), name) + "), narrow " + s + " further, or convert it: str(" + s + "." + name
                    + "), type(" + s + "." + name + ")", get);
            return Optional.of(new Plan.Invalid());
        }
        return Optional.of(new Plan.VariantGet(variable, discriminator, found, type));
    }

    /**
     * {@code s.*httpSecurity.matcherKind}: the attribute of the variant named, at the point of use. The value narrows
     * and the rows stay: a row of another variant has no value. It needs no where clause, which may narrow {@code s}
     * to several variants, one of them this.
     */
    private Plan.Value variantQualified(Expr.GrammarQualified qualified, Scope scope) {
        Plan.Value target = value(qualified.target(), scope);
        if (target.type() == Prim.ERROR) {
            return new Plan.Invalid();
        }
        String written = Printer.print(qualified);
        if (!(target.type() instanceof EntityType<?> entity) || entity.discriminator().isEmpty() || !(target instanceof Plan.Variable variable)) {
            error("NO_SUCH_ATTRIBUTE", written + " reads an attribute of a variant named " + qualified.grammar() + ", and only a variable over "
                    + "an entity type with variants has those; " + Printer.print(qualified.target()) + " is " + article(target.type()), qualified);
            return new Plan.Invalid();
        }
        Attr<?, String> discriminator = entity.discriminator().orElseThrow();
        Optional<Variant<?>> variant = entity.variant(qualified.grammar()).map(found -> found);
        if (variant.isEmpty()) {
            error("UNKNOWN_VARIANT", "No " + discriminator.name() + " is named " + qualified.grammar() + "; " + variantNames(entity), qualified);
            return new Plan.Invalid();
        }
        Optional<Attr<?, ?>> attribute = variant.get().attribute(qualified.attribute());
        if (attribute.isEmpty()) {
            error("NO_SUCH_ATTRIBUTE", variant.get() + " has no attribute " + qualified.attribute() + " (it has " + describeAttributes(variant.get()) + ")",
                    qualified);
            return new Plan.Invalid();
        }
        if (!visibleAttribute(variant.get(), qualified.attribute(), qualified)) {
            return new Plan.Invalid();
        }
        String s = variable.name();
        Optional<List<Variant<?>>> narrowed = scope.variants(s);
        if (narrowed.isPresent() && !narrowed.get().contains(variant.get())) {
            error("NO_SUCH_ATTRIBUTE", written + " has no value on any row: " + (narrowed.get().isEmpty()
                    ? "no row can be every " + discriminator.name() + " " + s + " is compared with here"
                    : "here " + s + " is " + narrowed.get().stream().map(Variant::name).collect(Collectors.joining(" or ")) + ", not " + variant.get()),
                    qualified);
            return new Plan.Invalid();
        }
        return new Plan.VariantGet(variable, discriminator, Map.of(variant.get().name(), attribute.get()), attribute.get().type());
    }

    /**
     * Whether {@code variant}'s attribute {@code name} may be read here: the variant, and the family that declares the
     * attribute if one does, are each built in or of a domain in scope, as a navigation is. Reports it if not.
     */
    private boolean visibleAttribute(Variant<?> variant, String name, Node at) {
        List<Object> givers = new ArrayList<>(List.of(variant));
        if (variant.own(name).isEmpty()) {
            variant.families().stream().filter(family -> family.attribute(name).isPresent()).findFirst().ifPresent(givers::add);
        }
        for (Object giver : givers) {
            Optional<Domain> home = schema.domainOf(giver);
            if (!visible(home, at)) {
                String owner = giver instanceof Family<?> family ? "the family " + family.name() : giver.toString();
                error("NO_SUCH_ATTRIBUTE", owner + "'s " + name + " " + bringIn(home.stream().toList()), at);
                return false;
            }
        }
        return true;
    }

    /** {@code s.grammar == "httpSecurity"}, as text writes the narrowing to {@code variant}. */
    private static String discriminated(String variable, Attr<?, String> discriminator, Variant<?> variant) {
        return variable + "." + discriminator.name() + " == " + Printer.print((Expr) new Expr.Str(variant.name()));
    }

    /** {@code s.*httpSecurity.matcherKind}, as text writes it. */
    private static String variantRead(String variable, Variant<?> variant, String attribute) {
        return Printer.print(new Expr.GrammarQualified(new Expr.Name(variable), variant.name(), attribute));
    }

    private static String describeAttributes(Variant<?> variant) {
        List<String> names = variant.attributeNames();
        return names.isEmpty() ? "no attributes of its own" : String.join(", ", names);
    }

    /** {@code the grammars are "httpSecurity", "httpClient"}. */
    private static String variantNames(EntityType<?> entity) {
        return "the " + entity.discriminator().orElseThrow().name() + "s are " + entity.variants().stream()
                .map(variant -> Printer.print((Expr) new Expr.Str(variant.name()))).collect(Collectors.joining(", "));
    }

    /**
     * A comparison of a discriminator with a string literal ({@code s.grammar == "http-security"}) whose string names no
     * variant: no row could ever match, so it is a mistake (a misspelt or renamed grammar).
     */
    private void checkVariantLiteral(Plan.Value left, Plan.Value right, Node at) {
        for (Plan.Value[] sides : List.of(new Plan.Value[] {left, right}, new Plan.Value[] {right, left})) {
            if (sides[0] instanceof Plan.Get get && get.target().type() instanceof EntityType<?> entity
                    && entity.discriminator().filter(attribute -> attribute == get.attribute()).isPresent()
                    && sides[1] instanceof Plan.Literal literal && literal.value() instanceof String value && entity.variant(value).isEmpty()) {
                error("UNKNOWN_VARIANT", "No " + get.attribute().name() + " is named " + Printer.print((Expr) new Expr.Str(value)) + ", so no row has it; "
                        + variantNames(entity), at);
            }
        }
    }

    /** An ordering {@code and} anywhere but in {@code orderedBy}. */
    private Plan.Value notAValue(String combinator, Expr at) {
        error("NOT_A_VALUE", "'" + combinator + "' combines orderedBy keys; " + Printer.print(at) + " is no value", at);
        return new Plan.Invalid();
    }

    /**
     * A qualifier's simple name that names no symbol. Followed by more names, it may start an id no symbol has, or a
     * binary name, which needs its ':'.
     */
    private Plan.Value unknownQualifier(Expr.Qualified qualified) {
        String target = Printer.print(qualified.target());
        error("UNKNOWN_ANNOTATION", unresolvedQualifiers.contains(qualified)
                ? "No vocabulary symbol is named " + qualified.annotation() + ", and no symbol id starts with the names after it; after a "
                        + "fully qualified id or a binary name, ':' marks where the attribute starts (" + target + ".@com.acme.Audited:value)"
                : "No vocabulary symbol is named " + qualified.annotation() + "; for one of the application's own annotations, write its "
                        + "binary name, then ':' and the attribute (" + target + ".@com.acme." + qualified.annotation() + ":" + qualified.attribute() + ")",
                qualified);
        return new Plan.Invalid();
    }

    /**
     * {@code a.@web.bind.annotation.RequestMapping.value}, written with dots only, parses as {@code a.@web.bind}
     * followed by attributes. When the first name is no symbol's simple name, this reads it as the qualifier at the
     * longest symbol id its names start with ({@code a.@web.bind.annotation.RequestMapping:value}), the attributes
     * after it read from that; empty when the expression is no such chain, or no id fits.
     */
    private Optional<Expr> longestQualifier(Expr.Get get) {
        List<Expr.Get> gets = new ArrayList<>();
        Expr node = get;
        while (node instanceof Expr.Get inner) {
            gets.addFirst(inner);
            node = inner.target();
        }
        if (!(node instanceof Expr.Qualified qualified) || qualified.annotation().indexOf('.') >= 0
                || !(schema.symbols().lookup(qualified.annotation(), imported) instanceof SymbolTable.Missing)) {
            return Optional.empty();
        }
        List<String> names = new ArrayList<>(List.of(qualified.annotation(), qualified.attribute()));
        gets.forEach(inner -> names.add(inner.attribute()));
        for (int last = names.size() - 2; last >= 1; last--) {
            String id = String.join(".", names.subList(0, last + 1));
            if (schema.symbols().byId(id).isEmpty()) {
                continue;
            }
            // The attribute is the name after the id: written as the last of the id's parts' successor, so its node's span.
            Expr read = new Expr.Qualified(qualified.target(), id, names.get(last + 1));
            spans.put(read, spans.getOrDefault(gets.get(last - 1), Span.NONE));
            for (int part = last + 2; part < names.size(); part++) {
                read = new Expr.Get(read, names.get(part));
                spans.put(read, spans.getOrDefault(gets.get(part - 2), Span.NONE));
            }
            return Optional.of(read);
        }
        unresolvedQualifiers.add(qualified);
        return Optional.empty();
    }

    private String describeAttributes(TypeSym symbol) {
        List<AttrSym<?>> attributes = schema.attributes(symbol);
        return attributes.isEmpty() ? "no typed attributes" : attributes.stream().map(AttrSym::name).collect(Collectors.joining(", "));
    }

    /**
     * {@code a.text}, where {@code a} is narrowed to one annotation that has no typed attribute {@code text} but a
     * {@code value} whose type has one: {@code a.value.text}, which drops the ceremony around value (text only).
     * A row's own attributes come first ({@code a.source} is the row's), then the annotation's typed ones. Whether the
     * annotation has one attribute, which the shorthand needs, is the scan's to say, so it is checked as the query runs.
     */
    private Optional<Plan.Value> shorthand(Plan.Variable variable, Matcher<?, ?> matcher, String name, List<TypeSym> narrowed) {
        if (narrowed.size() != 1 || schema.attribute(narrowed.getFirst(), name).isPresent()) {
            return Optional.empty();
        }
        Optional<AttrSym<?>> value = schema.attribute(narrowed.getFirst(), VALUE);
        if (value.isEmpty() || !(value.get().type() instanceof EntityType<?> type) || type.attribute(name).isEmpty()) {
            return Optional.empty();
        }
        Plan.SymbolGet read = new Plan.SymbolGet(variable, matcher, List.of(value.get()), value.get().type());
        return Optional.of(new Plan.Shorthand(read, type.attribute(name).get(), variable.name() + "." + name,
                variable.name() + "." + VALUE + "." + name));
    }

    /** {@code a.@PreAuthorize.value}, as text writes it. */
    private String qualifiedRead(String variable, TypeSym symbol, String attribute) {
        return Printer.print(new Expr.Qualified(new Expr.Name(variable), schema.symbols().shortestName(symbol), attribute));
    }

    /** An annotation symbol as text writes it: {@code @PreAuthorize}, or its id where the simple name is ambiguous. */
    private String written(TypeSym symbol) {
        return "@" + schema.symbols().shortestName(symbol);
    }

    /**
     * What holds for variables wherever {@code value} is TRUE: each variable a narrowing matcher compared with a
     * symbol ({@code a == @X} or {@code a === @X}) is one of the symbols listed. {@code and} keeps what either side
     * says (both, when they both narrow a variable); {@code or} only what both sides narrow, to either side's
     * symbols: the disjoint union {@code @X | @Y}. Nothing else narrows.
     */
    private static Map<String, List<TypeSym>> narrowing(Plan.Value value) {
        return narrowing(value, atom -> atom instanceof Plan.Match match && !match.negated() && match.matcher().narrows()
                && match.value() instanceof Plan.Variable variable && match.symbol() instanceof Plan.Literal literal
                && literal.value() instanceof TypeSym symbol ? Map.of(variable.name(), List.of(symbol)) : Map.of());
    }

    /**
     * What holds for variables wherever {@code value} is TRUE, as {@link #narrowing(Plan.Value)} for symbols: each
     * variable whose discriminator is compared with a string literal ({@code s.grammar == "httpSecurity"}) is one of
     * the variants listed, combined by {@code and} and {@code or} alike. A string that names no variant narrows to none.
     */
    private static Map<String, List<Variant<?>>> variants(Plan.Value value) {
        return narrowing(value, atom -> {
            if (atom instanceof Plan.Equals equals && !equals.negated()) {
                for (Plan.Value[] sides : List.of(new Plan.Value[] {equals.left(), equals.right()}, new Plan.Value[] {equals.right(), equals.left()})) {
                    if (sides[0] instanceof Plan.Get get && get.target() instanceof Plan.Variable variable
                            && variable.type() instanceof EntityType<?> entity
                            && entity.discriminator().filter(attribute -> attribute == get.attribute()).isPresent()
                            && sides[1] instanceof Plan.Literal literal && literal.value() instanceof String name) {
                        return Map.of(variable.name(), entity.variant(name).<List<Variant<?>>>map(List::of).orElse(List.of()));
                    }
                }
            }
            return Map.of();
        });
    }

    /**
     * Narrowing by {@code atom}, through {@code and} (what either side says; both, where both narrow a variable) and
     * {@code or} (only what both sides narrow, to either side's members: the disjoint union).
     */
    private static <X> Map<String, List<X>> narrowing(Plan.Value value, java.util.function.Function<Plan.Value, Map<String, List<X>>> atom) {
        return switch (value) {
            case Plan.And and -> {
                Map<String, List<X>> both = new LinkedHashMap<>(narrowing(and.left(), atom));
                narrowing(and.right(), atom).forEach((name, members) -> both.merge(name, members,
                        (left, right) -> left.stream().filter(right::contains).toList()));
                yield both;
            }
            case Plan.Or or -> {
                Map<String, List<X>> left = narrowing(or.left(), atom);
                Map<String, List<X>> right = narrowing(or.right(), atom);
                Map<String, List<X>> either = new LinkedHashMap<>();
                left.forEach((name, members) -> {
                    if (right.containsKey(name)) {
                        List<X> union = new ArrayList<>(members);
                        right.get(name).stream().filter(member -> !union.contains(member)).forEach(union::add);
                        either.put(name, union);
                    }
                });
                yield either;
            }
            default -> atom.apply(value);
        };
    }

    /** A variable, or else a type symbol ({@code Repository}); a relation's name gets a hint to bind it. */
    private Plan.Value name(Expr.Name name, Scope scope) {
        Optional<Plan.Value> alias = scope.alias(name.name());
        if (alias.isPresent()) {
            return alias.get();
        }
        Optional<QType<?>> variable = scope.lookup(name.name());
        if (variable.isPresent()) {
            return new Plan.Variable(name.name(), variable.get());
        }
        if (!isRelationName(name.name()) && !(schema.symbols().lookup(name.name(), imported) instanceof SymbolTable.Missing)) {
            return typeSymbol(name.name(), name).<Plan.Value>map(symbol -> new Plan.Literal(symbol, Builtins.TYPE_REF)).orElseGet(Plan.Invalid::new);
        }
        String hint = isRelationName(name.name())
                ? "; " + name.name() + " is a relation, so bind it in a from clause: from " + name.name() + " x"
                : scope.names().isEmpty() ? "" : "; the variables here are " + String.join(", ", scope.names());
        String what = startsUpperCase(name.name()) ? "There is no variable or vocabulary type named " : "There is no variable named ";
        error("UNKNOWN_NAME", what + name.name() + hint, name);
        return new Plan.Invalid();
    }

    /**
     * {@code com.acme.Audited} written bare: a chain of attribute reads on a name that is no variable or relation,
     * ending in a capitalised part (a class name). Anything else ({@code b.name}, or {@code j.name} for a mistyped
     * variable) is read as attributes.
     */
    private Optional<String> typeName(Expr.Get get, Scope scope) {
        StringBuilder text = new StringBuilder(get.attribute());
        Expr target = get.target();
        while (target instanceof Expr.Get inner) {
            text.insert(0, inner.attribute() + ".");
            target = inner.target();
        }
        if (!(target instanceof Expr.Name root) || scope.lookup(root.name()).isPresent() || isRelationName(root.name())
                || !startsUpperCase(get.attribute())) {
            return Optional.empty();
        }
        return Optional.of(root.name() + "." + text);
    }

    /** Whether any domain, in scope or not, or the built-ins register a relation named {@code name}: for reading a bare name. */
    private boolean isRelationName(String name) {
        return schema.registrations(name).stream().anyMatch(entry -> entry.def() instanceof RelationDef<?>);
    }

    private static boolean startsUpperCase(String name) {
        return !name.isEmpty() && Character.isUpperCase(name.charAt(0));
    }

    /**
     * A type name as written in a bare name, a member reference or a dotted name: a vocabulary symbol by simple
     * name (imports first) or id, or else, when dotted, a literal binary class name.
     */
    private Optional<TypeSym> typeSymbol(String written, Node at) {
        return switch (schema.symbols().lookup(written, imported)) {
            case SymbolTable.Found found -> {
                if (found.literal() && scan.isPresent() && scan.get().vocabulary().present(found.symbol()) == Tri.FALSE) {
                    warning("LITERAL_CLASS_ABSENT", written + " is no vocabulary symbol, and the scan has no class " + written, at);
                }
                yield Optional.of(found.symbol());
            }
            case SymbolTable.Ambiguous ambiguous -> {
                error("AMBIGUOUS_NAME", written + " could be any of " + ambiguous.candidates().stream().map(TypeSym::id)
                        .collect(Collectors.joining(", ")) + "; import one, or write its id", at);
                yield Optional.empty();
            }
            case SymbolTable.Missing ignored -> {
                error("UNKNOWN_NAME", "No vocabulary type is named " + written
                        + "; for one of the application's own types, write its binary name (com.acme." + written + ")", at);
                yield Optional.empty();
            }
        };
    }

    /** {@code @Name}, written at {@code annotation}: an annotation symbol. */
    private Plan.Value annotation(String name, Node annotation) {
        return switch (schema.symbols().lookup(name, imported)) {
            case SymbolTable.Found found -> {
                if (found.literal() && scan.isPresent() && scan.get().vocabulary().present(found.symbol()) == Tri.FALSE) {
                    warning("LITERAL_CLASS_ABSENT", "@" + name + " is no vocabulary symbol, and the scan has no class " + name, annotation);
                }
                yield new Plan.Literal(found.symbol(), Builtins.ANNOTATION);
            }
            case SymbolTable.Ambiguous ambiguous -> {
                error("AMBIGUOUS_NAME", "@" + name + " could be any of " + ambiguous.candidates().stream().map(TypeSym::id)
                        .collect(Collectors.joining(", ")) + "; import one, or write its id", annotation);
                yield new Plan.Invalid();
            }
            case SymbolTable.Missing ignored -> {
                error("UNKNOWN_ANNOTATION", "No vocabulary symbol is named " + name
                        + "; for one of the application's own annotations, write its binary name (@com.acme." + name + ")", annotation);
                yield new Plan.Invalid();
            }
        };
    }

    private Plan.Value call(Expr.Call call, Scope scope) {
        if (call.function().equals(Schema.COUNT)) {
            error(call.args().isEmpty() ? "MISPLACED_COUNT" : "ARGUMENT_COUNT", call.args().isEmpty()
                    ? "count() is a column of a select, or an orderedBy key of a grouped one; it counts a group's TRUE rows"
                    : "count takes no arguments: it counts a group's TRUE rows; to count distinct values, group by them", call);
            return new Plan.Invalid();
        }
        int dot = call.function().indexOf('.');
        if (dot > 0 && scope.lookup(call.function().substring(0, dot)).isPresent()) {
            return attributeCall(call);
        }
        Optional<Builtins.Function> builtin = Builtins.Function.named(call.function());
        if (builtin.isPresent()) {
            return builtin(builtin.get(), call, scope);
        }
        Plan.Definition definition = definitions.get(call.function());
        if (definition != null) {
            touched.addAll(definition.domains());
            if (definition.body() instanceof Plan.Exists) {
                return new Plan.DefTruth(definition, arguments(call.function(), definition.params(), call.args(), scope, call));
            }
            error("NOT_A_VALUE", call.function() + " returns rows; bind them in a from clause: from " + call.function() + "(...) x", call);
            return new Plan.Invalid();
        }
        if (call.function().equals(defining)) {
            unknownFunction(call.function(), call, null);
            return new Plan.Invalid();
        }
        Optional<Schema.Name> found = lookup(call.function(), "UNKNOWN_FUNCTION", "function or definition", call);
        if (found.isEmpty()) {
            return new Plan.Invalid();
        }
        switch (found.get().def()) {
            case FunctionDef function -> {
                return new Plan.Call(function, arguments(call.function(), function.params(), call.args(), scope, call));
            }
            case dev.crain.bjteprobe.query.dsl.Def ignored -> {
                Plan.Definition exported = domainDefinition(found.get());
                touched.addAll(exported.domains());
                if (exported.body() instanceof Plan.Exists) {
                    return new Plan.DefTruth(exported, arguments(call.function(), exported.params(), call.args(), scope, call));
                }
                error("NOT_A_VALUE", call.function() + " returns rows; bind them in a from clause: from " + call.function() + "(...) x", call);
                return new Plan.Invalid();
            }
            default -> {
                error("UNKNOWN_FUNCTION", call.function() + " is a relation, not a function or definition; bind it: from " + call.function() + " x",
                        call);
                return new Plan.Invalid();
            }
        }
    }

    /**
     * A built-in function's call. {@code type(x)} and {@code str(x)} take any type, a union of several too: they are how
     * a query reads an attribute whose members' types differ. The string tests take two {@code String}s; a list given
     * to {@code contains} gets a hint to write {@code in}, and a literal pattern given to {@code matches} must be a Java
     * regular expression ({@code INVALID_REGEX} otherwise), found before anything runs.
     */
    private Plan.Value builtin(Builtins.Function function, Expr.Call call, Scope scope) {
        List<String> params = function.params();
        if (call.args().size() != params.size()) {
            String signature = params.stream().map(param -> param + ": " + (function.anyType() || function == Builtins.Function.EXISTS ? "any type"
                    : function == Builtins.Function.SIZE ? "a list" : Prim.STRING.name()))
                    .collect(Collectors.joining(", ", " (", ")"));
            error("ARGUMENT_COUNT", call.function() + " takes " + params.size() + " argument" + (params.size() == 1 ? "" : "s") + signature + ", not "
                    + call.args().size(), call);
            return new Plan.Invalid();
        }
        if (function.anyType() || function == Builtins.Function.EXISTS) {
            Plan.Value arg = mixedAllowed(call.args().getFirst(), scope);
            return arg.type() == Prim.ERROR ? new Plan.Invalid() : new Plan.Builtin(function, List.of(arg));
        }
        if (function == Builtins.Function.SIZE) {
            Plan.Value arg = value(call.args().getFirst(), scope);
            if (arg.type() == Prim.ERROR) {
                return new Plan.Invalid();
            }
            if (!(arg.type() instanceof ListType<?>)) {
                error("TYPE_MISMATCH", "Argument list of size must be a list, not " + article(arg.type()), call.args().getFirst());
                return new Plan.Invalid();
            }
            return new Plan.Builtin(function, List.of(arg));
        }
        List<Plan.Value> args = call.args().stream().map(arg -> value(arg, scope)).toList();
        boolean valid = true;
        for (int i = 0; i < args.size(); i++) {
            QType<?> type = args.get(i).type();
            if (type == Prim.ERROR) {
                valid = false;
            } else if (!UnionType.accepts(Prim.STRING, type)) {
                String hint = function == Builtins.Function.CONTAINS && i == 0 && type instanceof ListType<?>
                        ? "; to ask whether a list holds a value, write '" + Printer.print(call.args().get(1)) + " in " + Printer.print(call.args().get(0)) + "'"
                        : "";
                error("TYPE_MISMATCH", "Argument " + params.get(i) + " of " + call.function() + " must be a String, not " + article(type) + hint,
                        call.args().get(i));
                valid = false;
            }
        }
        if (valid && function == Builtins.Function.MATCHES && args.get(1) instanceof Plan.Literal literal && literal.value() instanceof String regex) {
            try {
                java.util.regex.Pattern.compile(regex);
            } catch (java.util.regex.PatternSyntaxException invalid) {
                error("INVALID_REGEX", Printer.print(call.args().get(1)) + " isn't a Java regular expression: " + invalid.getDescription() + " near index "
                        + invalid.getIndex(), call.args().get(1));
                valid = false;
            }
        }
        return valid ? new Plan.Builtin(function, args) : new Plan.Invalid();
    }

    /**
     * {@code a.value(...)} where {@code a} is a variable: an attribute with arguments, which nothing is.
     * {@code a.value(@X)}, which reads like a qualified attribute, is no exception: the same error, with no hint.
     */
    private Plan.Value attributeCall(Expr.Call call) {
        int dot = call.function().lastIndexOf('.');
        String target = call.function().substring(0, dot);
        String attribute = call.function().substring(dot + 1);
        error("EXPECTED_ATTRIBUTE", "An attribute takes no arguments; " + attribute + "(...) after " + target + ", a variable, is neither an "
                + "attribute nor a function call (write f(x) for one, or web.f(x) for one of domain web)", call);
        return new Plan.Invalid();
    }

    private Plan.Value binary(Expr.Binary binary, Scope scope) {
        return switch (binary.op()) {
            case AND -> {
                // The right operand runs only where the left isn't FALSE, so it sees what the left narrows.
                Plan.Value left = bool(binary.left(), scope, "An operand of 'and'");
                yield new Plan.And(left, bool(binary.right(), scope.narrow(narrowing(left), variants(left)), "An operand of 'and'"));
            }
            case OR -> new Plan.Or(bool(binary.left(), scope, "An operand of 'or'"), bool(binary.right(), scope, "An operand of 'or'"));
            case EQ, NE, IDENTICAL, NOT_IDENTICAL -> equality(binary, scope);
            case IN -> membership(binary, scope);
            case LT, GT -> {
                // Two Ints, or two values of one type with a partial order (EntityType.ordered).
                Plan.Value left = value(binary.left(), scope);
                Plan.Value right = value(binary.right(), scope);
                for (Plan.Value side : List.of(left, right)) {
                    if (side.type() != Prim.ERROR && side.type() != Prim.INT && side.type().order().isEmpty()) {
                        error("TYPE_MISMATCH", "'" + binary.op().text() + "' compares two Ints, or two values of a type with an order, not "
                                + article(side.type()), side == left ? binary.left() : binary.right());
                        yield new Plan.Less(new Plan.Invalid(), new Plan.Invalid());
                    }
                }
                if (left.type() != Prim.ERROR && right.type() != Prim.ERROR && left.type() != right.type()) {
                    error("TYPE_MISMATCH", "'" + binary.op().text() + "' compares two values of one type, not " + article(left.type()) + " and "
                            + article(right.type()), binary);
                    yield new Plan.Less(new Plan.Invalid(), new Plan.Invalid());
                }
                // a > b is b < a.
                yield binary.op() == Expr.Op.LT ? new Plan.Less(left, right) : new Plan.Less(right, left);
            }
            case HAS -> {
                // An operator of the language whose meaning a domain supplies: the function of that name in scope.
                String name = binary.op().text();
                Optional<FunctionDef> function = switch (schema.lookup(name, this::inScope)) {
                    case Schema.Found found when found.name().def() instanceof FunctionDef def -> {
                        use(found.name().domain(), binary);
                        yield Optional.of(def);
                    }
                    case Schema.Ambiguous ambiguous -> {
                        error("AMBIGUOUS_NAME", "'" + name + "' calls the function " + name + ", which domains "
                                + ambiguous.names().stream().map(Schema.Name::where).collect(Collectors.joining(" and ")) + " both register; call the one "
                                + "you mean: " + qualifiedChoices(name, ambiguous.names()).replace(" or ", "(a, b) or ") + "(a, b)", binary);
                        yield Optional.empty();
                    }
                    case Schema.OutOfScope outside -> {
                        error("UNKNOWN_FUNCTION", "'" + name + "' needs a function named " + name + " here, and none is in scope: " + name + " "
                                + bringIn(outside.names().stream().flatMap(entry -> entry.domain().stream()).toList()), binary);
                        yield Optional.empty();
                    }
                    default -> {
                        error("UNKNOWN_FUNCTION", "'" + name + "' needs a function named " + name + ", and no schema provides one", binary);
                        yield Optional.empty();
                    }
                };
                if (function.isEmpty()) {
                    yield new Plan.Invalid();
                }
                yield new Plan.Call(function.get(), arguments(name, function.get().params(), List.of(binary.left(), binary.right()), scope, binary));
            }
        };
    }

    /**
     * Between two values of one type, {@code ==} and {@code ===} are both equality. Between an entity and a symbol a
     * schema matcher relates (a type and a type symbol), {@code ==} matches the branch and {@code ===} the node.
     */
    private Plan.Value equality(Expr.Binary binary, Scope scope) {
        Plan.Value left = value(binary.left(), scope);
        Plan.Value right = value(binary.right(), scope);
        boolean negated = binary.op().isNegated();
        checkVariantLiteral(left, right, binary);
        if (left.type() instanceof EnumType<?> constants && right instanceof Plan.Literal literal && literal.value() instanceof String name) {
            right = constant(constants, name, binary.right());
        } else if (right.type() instanceof EnumType<?> constants && left instanceof Plan.Literal literal && literal.value() instanceof String name) {
            left = constant(constants, name, binary.left());
        }
        if (left.type() == Prim.ERROR || right.type() == Prim.ERROR || UnionType.accepts(left.type(), right.type())
                || UnionType.accepts(right.type(), left.type())) {
            return new Plan.Equals(left, right, negated);
        }
        Matcher.Reach reach = binary.op().isNode() ? Matcher.Reach.NODE : Matcher.Reach.BRANCH;
        Optional<Matcher<?, ?>> matcher = schema.matcher(left.type(), right.type());
        if (matcher.isPresent()) {
            return new Plan.Match(matcher.get(), left, right, reach, negated);
        }
        matcher = schema.matcher(right.type(), left.type());
        if (matcher.isPresent()) {
            return new Plan.Match(matcher.get(), right, left, reach, negated);
        }
        String hint = left.type() == Builtins.ANNOTATION || right.type() == Builtins.ANNOTATION
                ? "; to ask whether a type carries an annotation, write 'has'"
                : left.type() == Builtins.TYPE_REF && schema.matcher(right.type(), Builtins.ANNOTATION).isPresent()
                        || right.type() == Builtins.TYPE_REF && schema.matcher(left.type(), Builtins.ANNOTATION).isPresent()
                        ? "; an annotation is written with @, as in @" + Printer.print(left.type() == Builtins.TYPE_REF ? binary.left() : binary.right())
                        : "";
        error("TYPE_MISMATCH", "Can't compare " + article(left.type()) + " with " + article(right.type()) + hint, binary);
        return new Plan.Equals(new Plan.Invalid(), new Plan.Invalid(), negated);
    }

    /**
     * {@code value in list} (or {@code list *= value}): a list, and a value its elements may equal, as {@code ==}
     * between values compares them (a union and a member of it; a string literal names an enum element's constant).
     */
    private Plan.Value membership(Expr.Binary binary, Scope scope) {
        Plan.Value value = value(binary.left(), scope);
        Plan.Value list = value(binary.right(), scope);
        Plan.Value invalid = new Plan.In(new Plan.Invalid(), new Plan.Invalid());
        if (value.type() == Prim.ERROR || list.type() == Prim.ERROR) {
            return invalid;
        }
        if (!(list.type() instanceof ListType<?> listType)) {
            error("TYPE_MISMATCH", "'in' (or '*=') asks whether a list holds a value, and " + Printer.print(binary.right()) + " is "
                    + article(list.type()) + ", not a list", binary.right());
            return invalid;
        }
        QType<?> element = listType.element();
        if (element instanceof EnumType<?> constants && value instanceof Plan.Literal literal && literal.value() instanceof String name) {
            value = constant(constants, name, binary.left());
            if (value.type() == Prim.ERROR) {
                return invalid;
            }
        }
        if (!UnionType.accepts(element, value.type()) && !UnionType.accepts(value.type(), element)) {
            error("TYPE_MISMATCH", "'in' (or '*=') compares a value with a list's elements, of one type; " + Printer.print(binary.left()) + " is "
                    + article(value.type()) + " and " + Printer.print(binary.right()) + " " + article(listType), binary);
            return invalid;
        }
        return new Plan.In(value, list);
    }

    /** {@code "ANT"} compared with a {@code MatcherKind}: the constant it names. */
    private Plan.Value constant(EnumType<?> constants, String name, Node at) {
        return constants.constant(name).<Plan.Value>map(constant -> new Plan.Literal(constant, constants)).orElseGet(() -> {
            error("UNKNOWN_CONSTANT", Printer.print((Expr) new Expr.Str(name)) + " is no " + constants.name() + "; a " + constants.name() + " is one of "
                    + constants.names().stream().map(each -> Printer.print((Expr) new Expr.Str(each))).collect(Collectors.joining(", ")), at);
            return new Plan.Invalid();
        });
    }

    private List<Plan.Value> arguments(String function, List<FunctionDef.ParamDef> params, List<Expr> args, Scope scope, Node at) {
        // A parameter that accepts several types may take an attribute whose members' types differ; the check below says whether it fits.
        List<Plan.Value> values = new ArrayList<>();
        for (int i = 0; i < args.size(); i++) {
            values.add(i < params.size() && params.get(i).type() instanceof UnionType ? mixedAllowed(args.get(i), scope) : value(args.get(i), scope));
        }
        if (values.size() != params.size()) {
            error("ARGUMENT_COUNT", function + " takes " + params.size() + " argument" + (params.size() == 1 ? "" : "s")
                    + params.stream().map(param -> param.name() + ": " + param.type().name()).collect(Collectors.joining(", ", " (", ")"))
                    + ", not " + values.size(), at);
            return values;
        }
        for (int i = 0; i < params.size(); i++) {
            // A string literal given to an enum-typed parameter is the constant it names, as a comparison reads one:
            // matching("ANT").
            if (params.get(i).type() instanceof EnumType<?> constants && values.get(i) instanceof Plan.Literal literal
                    && literal.value() instanceof String name) {
                values.set(i, constant(constants, name, args.get(i)));
            }
            expect(values.get(i), params.get(i).type(), "Argument " + params.get(i).name() + " of " + function, args.get(i));
        }
        return values;
    }

    /** {@code expr}, which may be an attribute whose members' types differ (a union): what a parameter of any type accepts. */
    private Plan.Value mixedAllowed(Expr expr, Scope scope) {
        Expr outer = mixedAllowed;
        mixedAllowed = expr;
        try {
            return value(expr, scope);
        } finally {
            mixedAllowed = outer;
        }
    }

    private void unknownFunction(String name, Node at, String hint) {
        if (name.equals(defining)) {
            error("RECURSION_NOT_SUPPORTED", name + " calls itself; recursive definitions are not supported yet", at);
        } else if (hint != null) {
            error("NOT_ROWS", hint, at);
        } else {
            error("UNKNOWN_FUNCTION", "There is no function or definition named " + name, at);
        }
    }

    private void expect(Plan.Value value, QType<?> type, String what, Node at) {
        if (value.type() != Prim.ERROR && type != Prim.ERROR && !UnionType.accepts(type, value.type())) {
            error("TYPE_MISMATCH", what + " must be " + article(type) + ", not " + article(value.type()), at);
        }
    }

    private record Literal(Object value, QType<?> type) {
    }

    private static Literal literal(Expr.Literal literal) {
        return switch (literal) {
            case Expr.Str str -> new Literal(str.value(), Prim.STRING);
            case Expr.Int number -> new Literal(number.value(), Prim.INT);
            case Expr.Bool bool -> new Literal(Tri.of(bool.value()), Prim.BOOL);
        };
    }

    private static String article(QType<?> type) {
        return ("AEIOU".indexOf(type.name().charAt(0)) >= 0 ? "an " : "a ") + type.name();
    }

    private void error(String code, String message, Node at) {
        problems.error(code, message, spans.getOrDefault(at, Span.NONE));
    }

    private void warning(String code, String message, Node at) {
        problems.warning(code, message, spans.getOrDefault(at, Span.NONE));
    }

    /**
     * Variables in scope: a query's bindings, inside the scopes of the queries around it. A scope may also say what
     * a where clause narrowed variables to, for what follows the narrowing ({@link #narrow}).
     */
    private static final class Scope {
        private final Scope parent;
        private final Map<String, QType<?>> variables = new LinkedHashMap<>();
        private final Map<String, List<TypeSym>> narrowed;
        private final Map<String, List<Variant<?>>> variants;
        /** A select's spreads, each a variable named as text writes it, typed by its elements. */
        private final Map<Expr.Spread, QType<?>> spreads = new HashMap<>();

        Scope(Scope parent) {
            this(parent, Map.of(), Map.of());
        }

        private Scope(Scope parent, Map<String, List<TypeSym>> narrowed, Map<String, List<Variant<?>>> variants) {
            this.parent = parent;
            this.narrowed = Map.copyOf(narrowed);
            this.variants = Map.copyOf(variants);
        }

        /** Names standing for a value, not a binding's row: a flow's named waypoints. */
        private final Map<String, Plan.Value> aliases = new HashMap<>();

        boolean declare(String name, QType<?> type) {
            return variables.putIfAbsent(name, type) == null;
        }

        /** Declares {@code name} as standing for {@code value}; false where it is already a variable here. */
        boolean alias(String name, Plan.Value value) {
            if (!declare(name, value.type())) {
                return false;
            }
            aliases.put(name, value);
            return true;
        }

        /** What a name stands for, where the nearest declaration of it is an alias. */
        Optional<Plan.Value> alias(String name) {
            for (Scope scope = this; scope != null; scope = scope.parent) {
                if (scope.variables.containsKey(name)) {
                    return Optional.ofNullable(scope.aliases.get(name));
                }
            }
            return Optional.empty();
        }

        /**
         * This scope, with these variables narrowed to the symbols listed, and to the ones they are narrowed to here
         * already ({@code (a == @X or a == @Y) and (a == @X and ...)}); declares nothing.
         */
        Scope narrow(Map<String, List<TypeSym>> narrowing, Map<String, List<Variant<?>>> variantNarrowing) {
            if (narrowing.isEmpty() && variantNarrowing.isEmpty()) {
                return this;
            }
            Map<String, List<TypeSym>> both = new LinkedHashMap<>();
            narrowing.forEach((name, symbols) -> both.put(name, narrowing(name)
                    .map(outer -> outer.stream().filter(symbols::contains).toList()).orElse(symbols)));
            Map<String, List<Variant<?>>> bothVariants = new LinkedHashMap<>();
            variantNarrowing.forEach((name, members) -> bothVariants.put(name, variants(name)
                    .map(outer -> outer.stream().filter(members::contains).toList()).orElse(members)));
            return new Scope(this, both, bothVariants);
        }

        /** The symbols a variable is narrowed to here, if any: the nearest narrowing, unless an inner query rebinds the name. */
        Optional<List<TypeSym>> narrowing(String name) {
            return nearest(name, scope -> scope.narrowed);
        }

        /** The variants a variable is narrowed to here, if any, as {@link #narrowing(String)}. */
        Optional<List<Variant<?>>> variants(String name) {
            return nearest(name, scope -> scope.variants);
        }

        private <X> Optional<List<X>> nearest(String name, java.util.function.Function<Scope, Map<String, List<X>>> narrowings) {
            for (Scope scope = this; scope != null; scope = scope.parent) {
                List<X> members = narrowings.apply(scope).get(name);
                if (members != null) {
                    return Optional.of(members);
                }
                if (scope.variables.containsKey(name)) {
                    return Optional.empty();
                }
            }
            return Optional.empty();
        }

        void spread(Expr.Spread spread, QType<?> element) {
            spreads.put(spread, element);
        }

        /** The type of a spread's elements, where a select's columns and keys may read it. */
        Optional<QType<?>> spread(Expr.Spread spread) {
            for (Scope scope = this; scope != null; scope = scope.parent) {
                QType<?> type = scope.spreads.get(spread);
                if (type != null) {
                    return Optional.of(type);
                }
            }
            return Optional.empty();
        }

        Optional<QType<?>> lookup(String name) {
            for (Scope scope = this; scope != null; scope = scope.parent) {
                QType<?> type = scope.variables.get(name);
                if (type != null) {
                    return Optional.of(type);
                }
            }
            return Optional.empty();
        }

        List<String> names() {
            List<String> names = new ArrayList<>();
            for (Scope scope = this; scope != null; scope = scope.parent) {
                names.addAll(scope.variables.keySet());
            }
            return names;
        }
    }
}
