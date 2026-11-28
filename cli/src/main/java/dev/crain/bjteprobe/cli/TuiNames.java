package dev.crain.bjteprobe.cli;

import dev.crain.bjteprobe.query.dsl.Def;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.Family;
import dev.crain.bjteprobe.query.schema.FunctionDef;
import dev.crain.bjteprobe.query.schema.ListType;
import dev.crain.bjteprobe.query.schema.MultiAttr;
import dev.crain.bjteprobe.query.schema.QType;
import dev.crain.bjteprobe.query.schema.RelationDef;
import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.query.schema.Variant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * What the installed domains export, read from a {@link Schema}: relations, functions and the definitions domains
 * export, types with their attributes and navigations, settings and assumptions, each with its type and where it is
 * registered. The names browser (F6) lists them; completion after {@code x.} offers a type's members. Nothing here is
 * a fixed list: a domain added to the class path shows up.
 */
final class TuiNames {
    /**
     * One name: what kind it is, what it reads as ({@code Bean.declaredBy: Type}), where it is registered, and what to
     * insert.
     */
    record Entry(String kind, String shown, String where, String insert) {
        /** The line the browser shows. */
        String line() {
            return String.format(Locale.ROOT, "%-10s %s", kind, shown) + (where.isEmpty() ? "" : "  · " + where);
        }
    }

    /**
     * A member of a type, for completion: its name, its type as written, and the variant or family it is on (or empty).
     */
    record Member(String name, String type, String on) {
        String line() {
            return name + ": " + type + (on.isEmpty() ? "" : "  (" + on + ")");
        }
    }

    private static final Set<String> KEYWORDS = Set.of("from", "where", "select", "exists", "and", "or", "not", "order",
            "group", "by", "as",
            "with", "def", "import", "assuming", "flow", "true", "false", "in", "has", "desc", "asc");

    private final Schema schema;
    private final List<Entry> entries;

    TuiNames(Schema schema) {
        this.schema = schema;
        this.entries = List.copyOf(collect(schema));
    }

    List<Entry> entries() {
        return entries;
    }

    /**
     * The entries whose line holds every word of {@code filter}, ignoring case; a word with a dot ({@code bean.decl})
     * matches the {@code Type.attribute} form too.
     */
    List<Entry> matching(String filter) {
        List<String> words = List.of(filter.toLowerCase(Locale.ROOT).strip().split("\\s+"));
        return entries.stream().filter(entry -> {
            String line = entry.line().toLowerCase(Locale.ROOT);
            return words.stream().allMatch(line::contains);
        }).toList();
    }

    private static List<Entry> collect(Schema schema) {
        List<Entry> relations = new ArrayList<>();
        List<Entry> functions = new ArrayList<>();
        for (Schema.Name name : schema.names()) {
            String where = name.where();
            switch (name.def()) {
                case RelationDef<?> relation -> relations.add(new Entry("relation", name.name() + ": " + relation.type()
                        .name(), where, name.name()));
                case FunctionDef function -> functions.add(new Entry("function", function.signature(), where,
                        name.name()));
                case Def def -> functions.add(new Entry("definition", TuiDefs.signature(def.definition()), where,
                        name.name()));
                default -> {
                }
            }
        }
        List<Entry> types = new ArrayList<>();
        for (QType<?> type : schema.types()) {
            String where = schema.domainsOf(type).stream().map(domain -> domain.path())
                    .collect(Collectors.joining(", "));
            switch (type) {
                case EntityType<?> entity -> {
                    List<Member> members = members(entity);
                    types.add(new Entry("type", entity.name() + " (" + members.size()
                            + (members.size() == 1 ? " attribute)" : " attributes)"), where,
                            entity.name()));
                    for (Member member : members) {
                        types.add(new Entry("attribute", entity.name() + "." + member.line(), where, member.name()));
                    }
                }
                case dev.crain.bjteprobe.query.schema.EnumType<?> enumType
                        -> types.add(new Entry("type", enumType.name() + ": one of "
                        + String.join(", ", enumType.names()), where, enumType.name()));
                default -> types.add(new Entry("type", type.name(), where, type.name()));
            }
        }
        List<Entry> settings = new ArrayList<>();
        schema.settings().forEach(setting -> settings.add(new Entry("setting", setting.name() + ": " + setting.type()
                .name()
                + (setting.isFlag() ? " (a flag)" : " (default " + setting.defaultValue() + ")"), "", setting.name())));
        schema.assumptions().forEach(assumption -> settings.add(new Entry("assumption", assumption.name()
                + assumption.argumentType().map(type -> "(" + type.name() + "...)").orElse("()"), "",
                assumption.name())));
        List<Entry> all = new ArrayList<>();
        Comparator<Entry> byName = Comparator.comparing(Entry::shown, String.CASE_INSENSITIVE_ORDER);
        relations.sort(byName);
        functions.sort(byName);
        all.addAll(relations);
        all.addAll(functions);
        all.addAll(types);
        all.addAll(settings);
        return all;
    }

    /**
     * The members a query can write after a value of {@code type} and a dot: its attributes and navigations, then the
     * attributes its variants and families add (which a row of that variant has).
     */
    static List<Member> members(QType<?> type) {
        if (!(type instanceof EntityType<?> entity)) {
            return List.of();
        }
        Map<String, Member> members = new LinkedHashMap<>();
        for (Attr<?, ?> attribute : entity.attributes()) {
            members.putIfAbsent(attribute.name(), new Member(attribute.name(), attribute.type().name(), ""));
        }
        for (MultiAttr<?, ?> many : entity.manyAttributes()) {
            members.putIfAbsent(many.name(), new Member(many.name(), "many " + many.element().name(), ""));
        }
        for (Variant<?> variant : entity.variants()) {
            for (Attr<?, ?> attribute : variant.ownAttributes()) {
                members.putIfAbsent(attribute.name(), new Member(attribute.name(), attribute.type().name(), "on "
                        + variant.name()));
            }
        }
        for (Family<?> family : entity.families()) {
            for (Attr<?, ?> attribute : family.ownAttributes()) {
                members.putIfAbsent(attribute.name(),
                        new Member(attribute.name(), attribute.type().name(), "on " + family.name()));
            }
        }
        return List.copyOf(members.values());
    }

    // ---- completion ----

    /**
     * What completion offers at a cursor: the members of {@code type} whose names start with {@code prefix}, at {@code
     * start}.
     */
    record Offer(QType<?> type, String prefix, int start, List<Member> members) {
    }

    private static final Pattern CHAIN = Pattern.compile("([A-Za-z_]\\w*(?:\\.[A-Za-z_]\\w*)*)\\.([A-Za-z_]\\w*)?$");
    private static final Pattern BINDING = Pattern.compile(
            "(?:\\bfrom\\b|,)\\s*([A-Za-z_][\\w.]*)\\s*(\\((?:[^()]|\\([^()]*\\))*\\))?\\s+([A-Za-z_]\\w*)");

    /**
     * What to offer when the cursor is at {@code cursor} in {@code text}, right after {@code x.} or {@code x.y.pre}:
     * the members of the type of {@code x.y}, when it can be told. The type of a variable is the type of what binds it
      * (the nearest {@code from} or {@code ,} binding before the cursor: a relation, a function, a navigation from
      * another
     * variable, or a def that selects one variable); a dotted name follows attributes from there. Empty when the type
     * can't be told, or the cursor is in a string or a comment.
     */
    Optional<Offer> offer(String text, int cursor) {
        String before = text.substring(0, Math.max(0, Math.min(cursor, text.length())));
        int lineStart = before.lastIndexOf('\n') + 1;
        String line = before.substring(lineStart);
        if (line.chars().filter(c -> c == '"').count() % 2 == 1 || line.contains("//")) {
            return Optional.empty();
        }
        Matcher chain = CHAIN.matcher(line);
        if (!chain.find()) {
            return Optional.empty();
        }
        String prefix = chain.group(2) == null ? "" : chain.group(2);
        int start = cursor - prefix.length();
        if (chain.start() > 0 && Character.isDigit(line.charAt(chain.start()))) {
            return Optional.empty();
        }
        Optional<QType<?>> type = typeOf(chain.group(1),
                before.substring(0, before.length() - (line.length() - chain.start())), text, 0);
        return type.map(found -> new Offer(found, prefix, start, members(found).stream()
                .filter(member -> member.name().startsWith(prefix)).toList()))
                .filter(offer -> !members(offer.type()).isEmpty());
    }

    /**
     * The type of {@code dotted} ({@code b}, {@code b.declaredBy}) as written after {@code before}, in {@code text}.
     */
    private Optional<QType<?>> typeOf(String dotted, String before, String text, int depth) {
        String[] parts = dotted.split("\\.");
        Optional<QType<?>> type = variable(parts[0], before, text, depth);
        for (int i = 1; i < parts.length && type.isPresent(); i++) {
            type = member(type.get(), parts[i]);
        }
        return type;
    }

    /** The type a value of {@code type} has after {@code .name}: an attribute's type, or a navigation's element. */
    private static Optional<QType<?>> member(QType<?> type, String name) {
        if (!(type instanceof EntityType<?> entity)) {
            return Optional.empty();
        }
        Optional<QType<?>> found = entity.attribute(name).map(attribute -> attribute.type());
        if (found.isEmpty()) {
            found = entity.many(name).map(many -> many.element());
        }
        if (found.isEmpty()) {
            for (Variant<?> variant : entity.variants()) {
                Optional<? extends Attr<?, ?>> own = variant.own(name);
                if (own.isPresent()) {
                    found = Optional.of(own.get().type());
                    break;
                }
            }
        }
        if (found.isEmpty()) {
            for (Family<?> family : entity.families()) {
                Optional<? extends Attr<?, ?>> own = family.attribute(name);
                if (own.isPresent()) {
                    found = Optional.of(own.get().type());
                    break;
                }
            }
        }
        return found.map(TuiNames::element);
    }

    private static QType<?> element(QType<?> type) {
        return type instanceof ListType<?> list ? list.element() : type;
    }

    /** The type of variable {@code name}: what its nearest binding in {@code before} binds it to. */
    private Optional<QType<?>> variable(String name, String before, String text, int depth) {
        if (depth > 3 || KEYWORDS.contains(name)) {
            return Optional.empty();
        }
        Matcher binding = BINDING.matcher(before);
        String source = null;
        int at = -1;
        while (binding.find()) {
            if (binding.group(3).equals(name) && !KEYWORDS.contains(binding.group(1))) {
                source = binding.group(1);
                at = binding.start();
            }
        }
        if (source == null) {
            return Optional.empty();
        }
        if (source.contains(".")) {
            int dot = source.lastIndexOf('.');
            String target = source.substring(0, dot);
            Optional<QType<?>> owner = typeOf(target, before.substring(0, at), text, depth + 1);
            String attribute = source.substring(dot + 1);
            return owner.flatMap(found -> member(found, attribute));
        }
        String sourceName = source;
        for (Schema.Name registered : schema.registrations(sourceName)) {
            if (registered.def() instanceof RelationDef<?> relation) {
                return Optional.of(relation.type());
            }
            if (registered.def() instanceof FunctionDef function) {
                return Optional.of(element(function.result()));
            }
        }
        // A def in the text: the type of the one variable it selects.
        Matcher def = Pattern.compile("\\bdef\\s+" + Pattern.quote(sourceName)
                + "\\s*\\([^)]*\\)\\s*=\\s*(from\\b[\\s\\S]*?)\\bselect\\s+([A-Za-z_]\\w*)\\s*(?:$|\\n|})")
                .matcher(text);
        if (def.find()) {
            return variable(def.group(2), def.group(1), text, depth + 1);
        }
        return Optional.empty();
    }

    /** Tests and the browser: the entry for {@code kind} and {@code shown}, if there is one. */
    Optional<Entry> entry(String kind, String shownPrefix) {
        return entries.stream().filter(entry -> entry.kind().equals(kind) && entry.shown().startsWith(shownPrefix))
                .findFirst();
    }
}
