package dev.crain.bjteprobe.query.text;

import dev.crain.bjteprobe.query.syntax.CharClass;
import dev.crain.bjteprobe.query.syntax.Cursor;
import dev.crain.bjteprobe.query.syntax.Problems;
import dev.crain.bjteprobe.query.syntax.Punctuation;
import dev.crain.bjteprobe.query.syntax.Quoting;
import dev.crain.bjteprobe.query.syntax.Scanners;
import dev.crain.bjteprobe.query.syntax.Span;
import dev.crain.bjteprobe.query.syntax.Token;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * Splits query text into tokens, one character at a time, with the {@code query.syntax} scanners and the lexical rules
 * of {@code docs/query-language.md}. Whitespace and {@code //} comments separate tokens and are dropped. A
 * character that starts no token is reported and skipped, so lexing always reaches the end and ends with an
 * {@link Kind#EOF} token.
 */
public final class Lexer {
    /**
     * The query language's token kinds. Keywords are {@link #IDENT} tokens: whether a word is reserved depends on where
     * it appears (any word may follow a dot, so {@code b.source} reads an attribute named {@code source}), which is
     * the parser's call.
     */
    public enum Kind {
        IDENT("a name"),
        STRING("a string"),
        INT("a number"),
        AT("'@'"),
        HASH("'#'"),
        DOT("'.'"),
        DOTDOT("'..'"),
        COMMA("','"),
        COLON("':'"),
        LPAREN("'('"),
        RPAREN("')'"),
        LBRACE("'{'"),
        RBRACE("'}'"),
        LBRACKET("'['"),
        RBRACKET("']'"),
        ASSIGN("'='"),
        EQEQ("'=='"),
        IDENTICAL("'==='"),
        NE("'!='"),
        NOT_IDENTICAL("'!=='"),
        STAR("'*'"),
        /** {@code *=}: list membership, list first ({@code s.patterns *= "/admin/**"}), the symbol for {@code in}. */
        STAR_EQ("'*='"),
        BANG("'!'"),
        LT("'<'"),
        GT("'>'"),
        EOF("the end of the input");

        private final String description;

        Kind(String description) {
            this.description = description;
        }

        public String description() {
            return description;
        }
    }

    /** A letter, {@code _} or {@code $}, then letters, digits, {@code _} or {@code $}. */
    private static final CharClass NAME_START = CharClass.LETTER.or(CharClass.anyOf("_$"));
    private static final CharClass NAME_PART = NAME_START.or(CharClass.ASCII_DIGIT);
    /** Double-quoted, on one line, with the escapes {@code \" \\ \n \t \r}. */
    private static final Quoting STRINGS = Quoting.backslash('"', true, "\"\\ntr", "\"\\\n\t\r");
    /** {@code !} marks a call ({@code !f(x)}); the parser says what to write where it means "not". */
    private static final Punctuation<Kind> PUNCTUATION = Punctuation.of(Map.ofEntries(
            Map.entry("@", Kind.AT),
            Map.entry("#", Kind.HASH),
            Map.entry(".", Kind.DOT),
            Map.entry("..", Kind.DOTDOT),
            Map.entry(",", Kind.COMMA),
            Map.entry(":", Kind.COLON),
            Map.entry("(", Kind.LPAREN),
            Map.entry(")", Kind.RPAREN),
            Map.entry("{", Kind.LBRACE),
            Map.entry("}", Kind.RBRACE),
            Map.entry("[", Kind.LBRACKET),
            Map.entry("]", Kind.RBRACKET),
            Map.entry("=", Kind.ASSIGN),
            Map.entry("==", Kind.EQEQ),
            Map.entry("===", Kind.IDENTICAL),
            Map.entry("!=", Kind.NE),
            Map.entry("!==", Kind.NOT_IDENTICAL),
            Map.entry("*", Kind.STAR),
            Map.entry("*=", Kind.STAR_EQ),
            Map.entry("!", Kind.BANG),
            Map.entry("<", Kind.LT),
            Map.entry(">", Kind.GT)));

    private final Cursor cursor;
    private final Problems problems;

    private Lexer(String text, Problems problems) {
        this.cursor = new Cursor(text);
        this.problems = problems;
    }

    public static List<Token<Kind>> tokens(String text, Problems problems) {
        return new Lexer(text, problems).all();
    }

    /** Whether all of {@code text} lexes as one name (reserved or not). */
    static boolean isIdentifier(String text) {
        Cursor cursor = new Cursor(text);
        return Scanners.identifier(cursor, NAME_START, NAME_PART) && cursor.atEnd();
    }

    private List<Token<Kind>> all() {
        List<Token<Kind>> tokens = new ArrayList<>();
        while (true) {
            skipTrivia();
            if (cursor.atEnd()) {
                tokens.add(new Token<>(Kind.EOF, "", null, Span.at(cursor.position())));
                return tokens;
            }
            next().ifPresent(tokens::add);
        }
    }

    private void skipTrivia() {
        while (!cursor.atEnd()) {
            if (CharClass.WHITESPACE.contains(cursor.peek())) {
                cursor.next();
            } else if (cursor.lookingAt("//")) {
                while (!cursor.atEnd() && cursor.peek() != '\n') {
                    cursor.next();
                }
            } else {
                return;
            }
        }
    }

    /** The token starting here, or empty after reporting a character that starts none. */
    private Optional<Token<Kind>> next() {
        int start = cursor.position();
        if (Scanners.identifier(cursor, NAME_START, NAME_PART)) {
            return Optional.of(Token.from(cursor, start, Kind.IDENT, null));
        }
        OptionalLong number = Scanners.decimal(cursor, problems);
        if (number.isPresent()) {
            return Optional.of(Token.from(cursor, start, Kind.INT, number.getAsLong()));
        }
        Optional<String> string = Scanners.quoted(cursor, STRINGS, problems);
        if (string.isPresent()) {
            return Optional.of(Token.from(cursor, start, Kind.STRING, string.get()));
        }
        Optional<Kind> punctuation = PUNCTUATION.match(cursor);
        if (punctuation.isPresent()) {
            return Optional.of(Token.from(cursor, start, punctuation.get(), null));
        }
        char c = cursor.next();
        problems.error("UNEXPECTED_CHARACTER", "Unexpected character '" + Scanners.printable(c) + "'", cursor.spanFrom(start));
        return Optional.empty();
    }
}
