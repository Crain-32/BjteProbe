/**
 * A small toolkit for hand-written little languages: the engine's query language, and those a domain reads in the
 * scanned code, such as {@code ${...}} placeholders or an expression language. It holds what their lexers would
 * otherwise duplicate: source text with line lookup, spans, a character cursor, problems that point at their span,
 * a token shape generic in the language's kinds, and scanners for names, decimal integers, quoted strings (with the
 * quote and escape rule as a parameter) and punctuation tables matched longest first.
 * {@link dev.crain.bjteprobe.query.syntax.Precedence} parses binary operators by precedence, Pratt-style, for a
 * domain's expression language; the query parser doesn't use it.
 *
 * <p>Each language keeps its own token kinds, lexer table and parser; nothing here knows any one language's rules.
 * No regular expressions and no parser generator: every language is lexed character by character and parsed by
 * recursive descent.
 */
package dev.crain.bjteprobe.query.syntax;
