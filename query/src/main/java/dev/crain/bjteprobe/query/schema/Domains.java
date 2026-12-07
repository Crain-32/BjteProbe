package dev.crain.bjteprobe.query.schema;

import dev.crain.bjteprobe.query.text.Printer;
import dev.crain.bjteprobe.query.tree.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeSet;

/**
 * The value of the {@code domain} setting: the domains a {@code with} block brings in, as written. One is written
 * bare ({@code with domain spring}), several as a list ({@code with domain [spring, messaging]}), each a namespace
 * ({@code spring}) or one area of it ({@code spring.beans}). Unlike the other settings, a nested block adds to the
 * domains around it rather than replacing them, and the setting is read when a query is checked, not when it runs.
 *
 * @param written the domains, sorted, each once
 */
public record Domains(List<String> written) {
    public static final Domains NONE = new Domains(List.of());
    /** The setting's type, for {@link SettingDef}; no query writes it. */
    public static final EntityType<Domains> TYPE = EntityType.of("Domains", Domains.class, domains -> Printer.print(domains.write()));

    public Domains {
        TreeSet<String> all = new TreeSet<>(written);
        all.forEach(Domain::new);
        // A namespace includes its areas: [spring, spring.beans] is spring.
        List<String> each = List.copyOf(all);
        all.removeIf(path -> each.stream().anyMatch(other -> path.startsWith(other + ".")));
        written = List.copyOf(all);
    }

    /** {@code with domain spring}, {@code with domain [spring, messaging]}. */
    public static Domains of(String... written) {
        return new Domains(Arrays.asList(written));
    }

    /** Whether these bring {@code domain} in: one of them is its path, or a namespace above it. */
    public boolean includes(Domain domain) {
        return written.stream().anyMatch(domain::within);
    }

    /** These and {@code more}: what a nested block brings in. */
    public Domains plus(Domains more) {
        List<String> all = new ArrayList<>(written);
        all.addAll(more.written);
        return new Domains(all);
    }

    public boolean isEmpty() {
        return written.isEmpty();
    }

    /** As a {@code with} block writes it: one bare, several as a list. */
    public Statement.SettingValue write() {
        if (written.size() == 1) {
            return new Statement.Word(written.getFirst());
        }
        return new Statement.Items(written.stream().<Statement.SettingValue>map(Statement.Word::new).toList());
    }

    /** What a {@code with} block wrote: a domain, or a list of them; whether each exists is the type checker's to say. */
    public static Domains read(Statement.SettingValue value) {
        return switch (value) {
            case Statement.Word word -> new Domains(List.of(path(word)));
            case Statement.Items items when !items.items().isEmpty() && items.items().stream().allMatch(Statement.Word.class::isInstance) ->
                    new Domains(items.items().stream().map(item -> path((Statement.Word) item)).toList());
            default -> throw new IllegalArgumentException("domain is a domain (spring), one of its areas (spring.beans), or a list of them "
                    + "([spring, messaging]), not " + Printer.print(value));
        };
    }

    private static String path(Statement.Word word) {
        try {
            return new Domain(word.word()).path();
        } catch (IllegalArgumentException malformed) {
            throw new IllegalArgumentException(malformed.getMessage());
        }
    }

    @Override
    public String toString() {
        return Printer.print(write());
    }
}
