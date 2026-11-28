package dev.crain.bjteprobe.cli;

import dev.crain.bjteprobe.query.syntax.SourceText;
import dev.crain.bjteprobe.query.text.Parsed;
import dev.crain.bjteprobe.query.text.Parser;
import dev.crain.bjteprobe.query.tree.Import;
import dev.crain.bjteprobe.query.tree.Statement;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * The defs a buffer can call: its own ({@code def} statements, in {@code with} blocks too) and those its
 * {@code import def a, b from "f.query"} lines import, each with the file it comes from. An import is resolved as the
 * run resolves it ({@link QueryLibrary}: the buffer's directory, then each {@code --path}); one that can't be found or
 * read is listed with what's wrong.
 */
final class TuiDefs {
    /**
      * One def: {@code name(params)}, the file it comes from and its line there, its text (with the {@code //} comment
      * lines
     * just above it), or a problem.
     */
    record Def(String name, String signature, String from, Optional<Integer> line, Optional<String> problem,
            Optional<String> text) {
        Def(String name, String signature, String from, Optional<Integer> line, Optional<String> problem) {
            this(name, signature, from, line, problem, Optional.empty());
        }
    }

    private TuiDefs() {
    }

    /** {@code cwd} shortens the files' names: one under it is shown relative to it. */
    static List<Def> of(Parsed parsed, QueryLibrary library, Path cwd) {
        List<Def> defs = new ArrayList<>();
        SourceText source = parsed.source();
        for (Import imported : parsed.document().imports()) {
            if (imported.kind() != Import.Kind.DEFINITIONS) {
                continue;
            }
            Optional<Path> file = library.resolve(imported.path());
            if (file.isEmpty()) {
                for (String name : imported.members()) {
                    defs.add(new Def(name, name, imported.path(), Optional.empty(), Optional.of("no such file")));
                }
                continue;
            }
            Parsed other;
            try {
                other = Parser.parse(new SourceText(file.get().toString(), Main.decode(Files.readAllBytes(file.get()), file.get().toString())));
            } catch (IOException | UsageException e) {
                for (String name : imported.members()) {
                    defs.add(new Def(name, name, shown(file.get(), cwd), Optional.empty(), Optional.of("cannot read: " + e.getMessage())));
                }
                continue;
            }
            String from = shown(file.get(), cwd);
            List<Statement.Definition> there = new ArrayList<>();
            definitions(other.document().statements(), there);
            for (String name : imported.members()) {
                Optional<Statement.Definition> found = there.stream().filter(definition -> definition.name().equals(name)).findFirst();
                defs.add(found.map(definition -> new Def(name, signature(definition), from,
                                Optional.of(other.source().line(Math.max(0, other.span(definition).start()))),
                                        Optional.<String>empty(),
                                text(other, definition)))
                        .orElse(new Def(name, name, from, Optional.empty(), Optional.of("not defined there"))));
            }
        }
        List<Statement.Definition> own = new ArrayList<>();
        definitions(parsed.document().statements(), own);
        for (Statement.Definition definition : own) {
            int start = parsed.span(definition).start();
            defs.add(new Def(definition.name(), signature(definition), source.name(), start < 0 ? Optional.empty() : Optional.of(source.line(start)),
                    Optional.empty(), text(parsed, definition)));
        }
        return defs;
    }

    /**
     * The text of {@code definition}: from the start of its first line to its end, with the comment lines just above
     * it.
     */
    static Optional<String> text(Parsed parsed, Statement.Definition definition) {
        int start = parsed.span(definition).start();
        int end = parsed.span(definition).end();
        String text = parsed.source().text();
        if (start < 0 || end < start || end > text.length()) {
            return Optional.empty();
        }
        int from = text.lastIndexOf('\n', Math.max(0, start - 1)) + 1;
        if (start == 0) {
            from = 0;
        }
        while (from > 0) {
            int previous = text.lastIndexOf('\n', from - 2) + 1;
            String line = text.substring(previous, from - 1).strip();
            if (!line.startsWith("//")) {
                break;
            }
            from = previous;
        }
        return Optional.of(text.substring(from, end).replace("\r\n", "\n").stripTrailing());
    }

    private static String shown(Path file, Path cwd) {
        Path absolute = file.toAbsolutePath().normalize();
        Path base = cwd.toAbsolutePath().normalize();
        return absolute.startsWith(base) && !absolute.equals(base) ? base.relativize(absolute).toString() : absolute.toString();
    }

    private static void definitions(List<Statement> statements, List<Statement.Definition> into) {
        for (Statement statement : statements) {
            switch (statement) {
                case Statement.Definition definition -> into.add(definition);
                case Statement.With with -> definitions(with.body(), into);
                default -> {
                }
            }
        }
    }

    static String signature(Statement.Definition definition) {
        return definition.name() + "(" + definition.params().stream().map(param -> param.name() + ": " + param.type()).collect(Collectors.joining(", ")) + ")";
    }
}
