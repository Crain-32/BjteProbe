package dev.crain.bjteprobe.codequery;

import dev.crain.bjteprobe.code.ClassEntry;
import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.input.Origin;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.FactAccess;
import dev.crain.bjteprobe.query.schema.SettingDef;
import dev.crain.bjteprobe.query.text.Printer;
import dev.crain.bjteprobe.query.tree.Expr;
import dev.crain.bjteprobe.query.tree.Statement;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Which classes the code relations ({@code type}, {@code method}, {@code field}) list: the value of the {@code scope}
 * setting, a condition over the classpath's classes, as {@code select * from <classes> where <condition>} would
 * choose them. ({@code flow} analyses the application's code whatever the scope; its endpoints may be listed under
 * any.)
 *
 * <ul>
 *   <li>{@code App}, the default: the application's own classes.</li>
 *   <li>{@code All}: every class on the classpath, application and libraries (not the JDK).</li>
 *   <li>A string ending in {@code .*}: a package and its subpackages; any other string: a module, a jar named by its
 *       source's name ({@code acme-web-6.2.1.jar} for a jar given on its own, {@code
 *       BOOT-INF/lib/acme-web-6.2.1.jar} for one inside an executable jar, {@code WEB-INF/lib/acme-web-6.2.1.jar}
 *       inside a war) or by its artifact name ({@code acme-web}). A library inside an archive isn't matched by its bare
 *       file name.</li>
 *   <li>A word another module predefines ({@link #define}): {@code Items}, say, the classes a domain's framework
 *       makes objects of.</li>
 *   <li>Conditions composed: {@code a and b} (both), {@code a or b} (either), and a list {@code [App, "com.acme.*"]},
 *       the union of its items (App, words, packages and modules). {@code and} binds tighter than {@code or};
 *       parentheses group.</li>
 * </ul>
 */
public record CodeScope(Condition condition) {
    /** A condition on a class. */
    public sealed interface Condition permits App, All, Package, Module, Named, And, Or {
    }

    /** The application's own classes. */
    public record App() implements Condition {
    }

    /** Every class on the classpath, application and libraries, not the JDK. */
    public record All() implements Condition {
    }

    /** A package and its subpackages; {@code prefix} without the {@code .*}. */
    public record Package(String prefix) implements Condition {
    }

    /** A jar, by its source's name (for a jar inside an archive, its path there) or its artifact name. */
    public record Module(String name) implements Condition {
    }

    /** A condition another module predefines ({@link #define}), by its word. */
    public record Named(String word) implements Condition {
    }

    /** Classes every condition in {@code all} holds for. */
    public record And(List<Condition> all) implements Condition {
        public And {
            all = List.copyOf(all);
        }
    }

    /** A union: written as a list when its items are App, words, packages and modules, else with {@code or}. */
    public record Or(List<Condition> any) implements Condition {
        public Or {
            any = List.copyOf(any);
        }
    }

    /** The classes a predefined condition holds for, read from the facts in the scan's current version context. */
    @FunctionalInterface
    public interface Members {
        Set<TypeName> classes(FactAccess facts);
    }

    private static final Map<String, Members> PREDEFINED = new ConcurrentHashMap<>();

    public static final CodeScope APP = new CodeScope(new App());
    public static final CodeScope ALL = new CodeScope(new All());

    public static final EntityType<CodeScope> TYPE = EntityType.of("Scope", CodeScope.class, CodeScope::render);

    /** {@code with scope All { ... }}; Java sets it with {@code Settings.inheritAndOverride().with(CodeScope.SETTING, ...)}. */
    public static final SettingDef<CodeScope> SETTING = SettingDef.of("scope", TYPE, APP, CodeScope::read, CodeScope::write);

    /**
     * Predefines the condition {@code word} (capitalised, as {@code App} is): the classes {@code members} gives. For a
     * module whose knowledge the scope needs, such as which classes a framework makes objects of; call it from a static
     * initialiser its schema provider runs, before queries are checked, and register the word under the module's
     * domain ({@code Schema.Area#word}), so a query can write it only where that domain is in scope.
     */
    public static CodeScope define(String word, Members members) {
        if (word.isEmpty() || !Character.isUpperCase(word.charAt(0)) || word.equals("App") || word.equals("All")
                || PREDEFINED.putIfAbsent(word, members) != null) {
            throw new IllegalStateException("Can't predefine the scope " + word);
        }
        return new CodeScope(new Named(word));
    }

    /** A list scope: the application's classes when {@code app}, plus these packages (with subpackages) and modules. */
    public static CodeScope of(boolean app, List<String> packages, List<String> modules) {
        List<Condition> items = new ArrayList<>();
        if (app) {
            items.add(new App());
        }
        packages.forEach(prefix -> items.add(new Package(prefix)));
        modules.forEach(module -> items.add(new Module(module)));
        return new CodeScope(union(items));
    }

    /** Classes this scope and {@code other} both hold for. */
    public CodeScope and(CodeScope other) {
        List<Condition> all = new ArrayList<>();
        for (Condition condition : List.of(condition, other.condition)) {
            if (condition instanceof And and) {
                all.addAll(and.all());
            } else {
                all.add(condition);
            }
        }
        return new CodeScope(new And(all));
    }

    /** Classes this scope or {@code other} holds for. */
    public CodeScope or(CodeScope other) {
        List<Condition> any = new ArrayList<>();
        for (Condition condition : List.of(condition, other.condition)) {
            if (condition instanceof Or or) {
                any.addAll(or.any());
            } else {
                any.add(condition);
            }
        }
        return new CodeScope(union(any));
    }

    /** Whether the class is in scope; for a scope with no predefined conditions. */
    public boolean includes(ClassEntry entry) {
        return includes(condition, entry, Map.of());
    }

    /** The classes in scope, by name; for a scope with no predefined conditions. */
    public List<TypeName> types(CodeIndex index) {
        return types(index, null);
    }

    /**
     * The classes in scope, by name, reading what a predefined condition needs through {@code facts}. {@code App}
     * reads only the application's classes; the rest list the classpath.
     */
    public List<TypeName> types(CodeIndex index, FactAccess facts) {
        if (equals(APP)) {
            return index.applicationTypes().stream().map(TypeInfo::name).toList();
        }
        Map<String, Set<String>> named = new HashMap<>();
        for (String word : words(condition, new TreeSet<>())) {
            if (facts == null) {
                throw new IllegalStateException("The scope " + render() + " reads facts");
            }
            Set<String> names = new TreeSet<>();
            PREDEFINED.get(word).classes(facts).forEach(type -> names.add(type.binaryName()));
            named.put(word, names);
        }
        return index.classes().stream().filter(entry -> includes(condition, entry, named)).map(ClassEntry::name).toList();
    }

    /** Packages and modules this scope names that the classpath has no class in, for a diagnostic. */
    public List<String> unmatched(CodeIndex index) {
        List<String> unmatched = new ArrayList<>();
        for (Condition leaf : leaves(condition, new ArrayList<>())) {
            switch (leaf) {
                case Package(String prefix) when index.classes().stream().noneMatch(entry -> entry.name().binaryName().startsWith(prefix + ".")) ->
                        unmatched.add(prefix + ".*");
                case Module(String module) when index.classes().stream().noneMatch(entry -> module(entry, module)) -> unmatched.add(module);
                default -> {
                }
            }
        }
        return unmatched;
    }

    /**
     * As a {@code with} block writes it: {@code App}, {@code All}, {@code [App, "com.acme.*", "acme-web"]},
     * {@code Items and App}.
     */
    public String render() {
        return Printer.print(write());
    }

    @Override
    public String toString() {
        return render();
    }

    private static boolean includes(Condition condition, ClassEntry entry, Map<String, Set<String>> named) {
        return switch (condition) {
            case App ignored -> entry.origin() == Origin.APPLICATION;
            case All ignored -> true;
            case Package(String prefix) -> entry.name().binaryName().startsWith(prefix + ".");
            case Module(String module) -> module(entry, module);
            case Named(String word) -> {
                Set<String> members = named.get(word);
                if (members == null) {
                    throw new IllegalStateException("The scope " + word + " reads facts; list its classes with types(index, facts)");
                }
                yield members.contains(entry.name().binaryName());
            }
            case And(List<Condition> all) -> all.stream().allMatch(item -> includes(item, entry, named));
            case Or(List<Condition> any) -> any.stream().anyMatch(item -> includes(item, entry, named));
        };
    }

    private static boolean module(ClassEntry entry, String module) {
        return module.equals(entry.source()) || entry.artifact().filter(module::equals).isPresent();
    }

    private static Set<String> words(Condition condition, Set<String> into) {
        leaves(condition, new ArrayList<>()).stream().filter(Named.class::isInstance).map(leaf -> ((Named) leaf).word()).forEach(into::add);
        return into;
    }

    private static List<Condition> leaves(Condition condition, List<Condition> into) {
        switch (condition) {
            case And(List<Condition> all) -> all.forEach(item -> leaves(item, into));
            case Or(List<Condition> any) -> any.forEach(item -> leaves(item, into));
            default -> into.add(condition);
        }
        return into;
    }

    /**
     * A union of {@code items}: one item is itself; one that a list can hold (App, words, packages, modules) is
     * ordered App first, then words, packages and modules, each in the order written.
     */
    private static Condition union(List<Condition> items) {
        if (items.isEmpty()) {
            throw new IllegalArgumentException("A scope lists at least one package or module, or App");
        }
        if (items.size() == 1) {
            return items.getFirst();
        }
        if (items.stream().allMatch(CodeScope::listable)) {
            List<Condition> sorted = new ArrayList<>(items);
            sorted.sort(Comparator.comparingInt(CodeScope::rank));
            return new Or(sorted);
        }
        return new Or(items);
    }

    private static boolean listable(Condition condition) {
        return condition instanceof App || condition instanceof Named || condition instanceof Package || condition instanceof Module;
    }

    private static int rank(Condition condition) {
        return switch (condition) {
            case App ignored -> 0;
            case Named ignored -> 1;
            case Package ignored -> 2;
            case Module ignored -> 3;
            default -> 4;
        };
    }

    // Reading and writing what a with block says

    /**
     * The tree a {@code with} block writes for this scope. A package or module alone is written as a list of one
     * ({@code ["acme-web"]}), and so is a union of what a list can hold.
     */
    Statement.SettingValue write() {
        return switch (condition) {
            case Package ignored -> new Statement.Items(List.of(write(condition)));
            case Module ignored -> new Statement.Items(List.of(write(condition)));
            default -> write(condition);
        };
    }

    private static Statement.SettingValue write(Condition condition) {
        return switch (condition) {
            case App ignored -> new Statement.Word("App");
            case All ignored -> new Statement.Word("All");
            case Package(String prefix) -> new Expr.Str(prefix + ".*");
            case Module(String module) -> new Expr.Str(module);
            case Named(String word) -> new Statement.Word(word);
            case And(List<Condition> all) -> combine(Expr.Op.AND, all);
            case Or(List<Condition> any) when any.stream().allMatch(CodeScope::listable) ->
                    new Statement.Items(any.stream().map(CodeScope::write).toList());
            case Or(List<Condition> any) -> combine(Expr.Op.OR, any);
        };
    }

    private static Statement.SettingValue combine(Expr.Op op, List<Condition> items) {
        Statement.SettingValue out = write(items.getFirst());
        for (Condition item : items.subList(1, items.size())) {
            out = new Statement.Combine(op, out, write(item));
        }
        return out;
    }

    static CodeScope read(Statement.SettingValue written) {
        return new CodeScope(condition(written, false));
    }

    private static Condition condition(Statement.SettingValue written, boolean inList) {
        return switch (written) {
            case Statement.Word word when word.word().equals("App") -> new App();
            case Statement.Word word when word.word().equals("All") && !inList -> new All();
            case Statement.Word word when PREDEFINED.containsKey(word.word()) -> new Named(word.word());
            case Expr.Str text when text.value().endsWith(".*") && text.value().length() > 2 ->
                    new Package(text.value().substring(0, text.value().length() - 2));
            case Expr.Str text when !text.value().isBlank() && !text.value().endsWith(".*") -> new Module(text.value());
            case Statement.Items items when !inList -> union(items.items().stream().map(item -> condition(item, true)).toList());
            case Statement.Combine combine when !inList -> {
                Condition left = condition(combine.left(), false);
                Condition right = condition(combine.right(), false);
                CodeScope both = new CodeScope(left);
                yield (combine.op() == Expr.Op.AND ? both.and(new CodeScope(right)) : both.or(new CodeScope(right))).condition();
            }
            default -> throw new IllegalArgumentException(inList
                    ? "A scope list holds App, " + words() + "packages (\"com.acme.*\") and modules (\"spring-web\"), not " + Printer.print(written)
                    : "scope is App, All, " + words() + "a package (\"com.acme.*\"), a module (\"spring-web\"), a list of them, or conditions "
                            + "composed with and and or, such as App and [\"com.acme.*\", \"spring-web\"]; not " + Printer.print(written));
        };
    }

    private static String words() {
        return new TreeSet<>(PREDEFINED.keySet()).stream().map(word -> word + ", ").reduce("", String::concat);
    }
}
