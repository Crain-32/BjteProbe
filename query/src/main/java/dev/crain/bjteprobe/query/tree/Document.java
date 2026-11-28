package dev.crain.bjteprobe.query.tree;

import java.util.List;

/** A query file, a CLI input, or what the Java DSL builds for one query and the definitions it calls. */
public record Document(List<Import> imports, List<Statement> statements) implements Node {
    public Document {
        imports = List.copyOf(imports);
        statements = List.copyOf(statements);
    }
}
