package dev.crain.bjteprobe.query.tree;

import java.util.List;

/**
 * Makes vocabulary symbols visible by simple name ahead of every other symbol with that name, which is how an
 * ambiguous name is settled: {@code import web.servlet.function.RouterFunctions} ({@code ONE}),
 * {@code import web.servlet.function.*} ({@code ALL}), {@code import web.servlet.function.{RouterFunctions}}
 * ({@code SOME}). Or, a mechanism of its own, makes another query file's text definitions callable here by name:
 * {@code import def rulesPerChain, chains from "security.query"} ({@code DEFINITIONS}).
 *
 * @param path    a symbol id for {@code ONE}; a package of symbol ids for {@code ALL} and {@code SOME}; the file, as
 *                the library names it, for {@code DEFINITIONS}
 * @param members the symbols' simple names for {@code SOME}; the definitions' names for {@code DEFINITIONS}
 */
public record Import(String path, Kind kind, List<String> members) implements Node {
    /**
     * Which form of {@code import} this is: one symbol, a package's, some of a package's, or another file's
     * definitions.
     */
    public enum Kind { ONE, ALL, SOME, DEFINITIONS }

    public Import {
        members = List.copyOf(members);
    }
}
