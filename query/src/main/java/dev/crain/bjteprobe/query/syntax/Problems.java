package dev.crain.bjteprobe.query.syntax;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Collects problems while a phase carries on, so one run reports as many as it can. */
public final class Problems {
    private final List<Problem> problems = new ArrayList<>();

    public void add(Problem problem) {
        problems.add(problem);
    }

    public void error(String code, String message, Span span) {
        add(Problem.error(code, message, span));
    }

    public void warning(String code, String message, Span span) {
        add(Problem.warning(code, message, span));
    }

    public boolean hasErrors() {
        return problems.stream().anyMatch(Problem::isError);
    }

    /** In source order; problems without a span last, in the order they were found. */
    public List<Problem> list() {
        return problems.stream()
                .sorted(Comparator.comparingInt((Problem problem) -> problem.span().isNone() ? Integer.MAX_VALUE : problem.span().start()))
                .toList();
    }
}
