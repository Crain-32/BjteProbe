package dev.crain.bjteprobe.query.text;

import dev.crain.bjteprobe.query.syntax.Problem;
import dev.crain.bjteprobe.query.syntax.SourceText;
import dev.crain.bjteprobe.query.syntax.Span;
import dev.crain.bjteprobe.query.tree.Document;
import dev.crain.bjteprobe.query.tree.Node;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * The result of parsing: the tree, where each node came from, and the syntax problems. With errors, the tree holds
 * every statement that parsed; the rest were skipped.
 */
public final class Parsed {
    private final SourceText source;
    private final Document document;
    private final Map<Node, Span> spans;
    private final List<Problem> problems;

    Parsed(SourceText source, Document document, IdentityHashMap<Node, Span> spans, List<Problem> problems) {
        this.source = source;
        this.document = document;
        this.spans = Collections.unmodifiableMap(spans);
        this.problems = List.copyOf(problems);
    }

    public SourceText source() {
        return source;
    }

    public Document document() {
        return document;
    }

    /** Where this exact node instance was parsed from (by identity, since equal nodes may come from two places). */
    public Span span(Node node) {
        return spans.getOrDefault(node, Span.NONE);
    }

    /** Spans by node identity, for the type checker. */
    public Map<Node, Span> spans() {
        return spans;
    }

    public List<Problem> problems() {
        return problems;
    }

    public boolean hasErrors() {
        return problems.stream().anyMatch(Problem::isError);
    }
}
