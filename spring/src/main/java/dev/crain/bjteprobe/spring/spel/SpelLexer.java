package dev.crain.bjteprobe.spring.spel;

import dev.crain.bjteprobe.query.syntax.CharClass;
import dev.crain.bjteprobe.query.syntax.Cursor;
import dev.crain.bjteprobe.query.syntax.Problem;
import dev.crain.bjteprobe.query.syntax.Problems;
import dev.crain.bjteprobe.query.syntax.Punctuation;
import dev.crain.bjteprobe.query.syntax.Quoting;
import dev.crain.bjteprobe.query.syntax.Scanners;
import dev.crain.bjteprobe.query.syntax.Span;
import dev.crain.bjteprobe.query.syntax.Token;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * SpEL's tokens, read one character at a time with the {@code query.syntax} scanners, following Framework's
 * {@code Tokenizer} (the same from v5.3.39 to v7.0.9 but for two changes, which {@link SpelSyntax} picks by version:
 * names take any Unicode letter since 6.1, ASCII only before; and an unsupported character is a parse error since
 * 6.1.15, an {@code IllegalStateException} before).
 *
 * <ul>
 *   <li>Names start with a letter, {@code _} or {@code $} and go on with those and ASCII digits. A name of two or
 *       three letters that spells {@code div eq ge gt le lt mod ne not}, in any case, is that operator; the parser
 *       still takes it as a name where a name is expected ({@code a.lt}). {@code and or instanceof matches between
 *       true false null new T} stay names: the parser decides.</li>
 *   <li>Numbers: {@code 42}, {@code 42L}, {@code 0x2A}, {@code 0x2AL}, {@code 4.2}, {@code 4.2e1}, {@code 4e2},
 *       {@code 4.2f}, {@code 4d}. A number never starts with a dot, and {@code 3.} before a non-digit is the int
 *       {@code 3} then a dot ({@code 3.toString()}).</li>
 *   <li>Strings: {@code '...'} where {@code ''} is a quote, or {@code "..."} where {@code ""} is one; both may run
 *       over several lines, and a backslash is plain text.</li>
 *   <li>Whitespace is space, tab, carriage return and line feed.</li>
 * </ul>
 *
 * Every problem is {@code MALFORMED_SPEL}, an error with a caret; lexing carries on after one.
 */
public final class SpelLexer {
    /** SpEL's token kinds. */
    public enum Kind {
        INT, LONG, REAL, FLOAT, STRING, IDENTIFIER,
        LPAREN, RPAREN, COMMA, COLON, HASH, LSQUARE, RSQUARE, LCURLY, RCURLY, DOT,
        PLUS, MINUS, STAR, DIV, MOD, POWER, NOT,
        EQ, NE, LT, LE, GT, GE, ASSIGN,
        AND, OR, QMARK, ELVIS, SAFE_NAVI,
        SELECT, SELECT_FIRST, SELECT_LAST, PROJECT,
        BEAN_REF, FACTORY_BEAN_REF, INC, DEC,
        EOF
    }

    /** The operators SpEL also spells as words, matched in any case when a name is exactly the word. */
    static final Map<String, Kind> TEXTUAL_OPERATORS = Map.of(
            "div", Kind.DIV, "eq", Kind.EQ, "ge", Kind.GE, "gt", Kind.GT, "le", Kind.LE, "lt", Kind.LT, "mod", Kind.MOD, "ne", Kind.NE,
            "not", Kind.NOT);
    private static final Set<Kind> NUMBERS = Set.of(Kind.INT, Kind.LONG, Kind.REAL, Kind.FLOAT);

    /** Names as the newest rules read them, for the printer. */
    private static final CharClass NAME_START = CharClass.LETTER.or(CharClass.anyOf("_$"));
    private static final CharClass NAME_PART = NAME_START.or(CharClass.ASCII_DIGIT);
    private static final CharClass WHITESPACE = CharClass.anyOf(" \t\r\n");
    private static final CharClass HEX_DIGIT = CharClass.ASCII_DIGIT.or(CharClass.anyOf("abcdefABCDEF"));
    private static final Quoting SINGLE = Quoting.doubled('\'', false);
    private static final Quoting DOUBLE = Quoting.doubled('"', false);
    /** {@code |} alone is not here: it is an error of its own. */
    private static final Punctuation<Kind> PUNCTUATION = Punctuation.of(Map.ofEntries(
            Map.entry("++", Kind.INC), Map.entry("--", Kind.DEC), Map.entry("!=", Kind.NE), Map.entry("![", Kind.PROJECT),
            Map.entry("==", Kind.EQ), Map.entry("&&", Kind.AND), Map.entry("||", Kind.OR), Map.entry("?[", Kind.SELECT),
            Map.entry("?:", Kind.ELVIS), Map.entry("?.", Kind.SAFE_NAVI), Map.entry("^[", Kind.SELECT_FIRST),
            Map.entry("$[", Kind.SELECT_LAST), Map.entry(">=", Kind.GE), Map.entry("<=", Kind.LE),
            Map.entry("+", Kind.PLUS), Map.entry("-", Kind.MINUS), Map.entry(":", Kind.COLON), Map.entry(".", Kind.DOT),
            Map.entry(",", Kind.COMMA), Map.entry("*", Kind.STAR), Map.entry("/", Kind.DIV), Map.entry("%", Kind.MOD),
            Map.entry("(", Kind.LPAREN), Map.entry(")", Kind.RPAREN), Map.entry("[", Kind.LSQUARE), Map.entry("]", Kind.RSQUARE),
            Map.entry("#", Kind.HASH), Map.entry("{", Kind.LCURLY), Map.entry("}", Kind.RCURLY), Map.entry("@", Kind.BEAN_REF),
            Map.entry("^", Kind.POWER), Map.entry("!", Kind.NOT), Map.entry("=", Kind.ASSIGN), Map.entry("&", Kind.FACTORY_BEAN_REF),
            Map.entry("?", Kind.QMARK), Map.entry(">", Kind.GT), Map.entry("<", Kind.LT)));

    private final String text;
    private final Cursor cursor;
    private final int end;
    private final Problems problems;
    private final SpelSyntax syntax;
    private final CharClass nameStart;
    private final CharClass namePart;

    private SpelLexer(String text, int from, int to, Problems problems, SpelSyntax syntax) {
        this.text = text;
        this.cursor = new Cursor(text.substring(0, to));
        this.end = to;
        this.problems = problems;
        this.syntax = syntax;
        this.nameStart = syntax::nameStart;
        this.namePart = nameStart.or(CharClass.ASCII_DIGIT);
        while (cursor.position() < from) {
            cursor.next();
        }
    }

    /**
     * The tokens of {@code text[from, to)} under {@code syntax}, ending with {@link Kind#EOF}; spans are offsets in
     * the whole text.
     */
    public static List<Token<Kind>> tokens(String text, int from, int to, Problems problems, SpelSyntax syntax) {
        return new SpelLexer(text, from, to, problems, syntax).all();
    }

    /** The tokens of {@code text} under the newest rules. */
    public static List<Token<Kind>> tokens(String text, Problems problems) {
        return tokens(text, 0, text.length(), problems, SpelSyntax.LATEST);
    }

    /** Whether {@code token} can be read as a name: an identifier, or an operator spelled as a word. */
    static boolean isName(Token<Kind> token) {
        return token.is(Kind.IDENTIFIER) || TEXTUAL_OPERATORS.containsKey(token.text().toLowerCase(Locale.ROOT));
    }

    static boolean isNumber(Token<Kind> token) {
        return NUMBERS.contains(token.kind());
    }

    /** Whether {@code name} lexes as one identifier, not an operator spelled as a word. */
    static boolean isIdentifier(String name) {
        Cursor scan = new Cursor(name);
        return !name.isEmpty() && !name.startsWith("$[") && Scanners.identifier(scan, NAME_START, NAME_PART) && scan.atEnd()
                && !TEXTUAL_OPERATORS.containsKey(name.toLowerCase(Locale.ROOT));
    }

    /**
     * What a number token holds as a piece of a dotted type name ({@code T(a.1L)}, {@code new a.0x1F()}): the text
     * Spring's tokenizer keeps for it (without {@code 0x} or {@code L}), if {@code InternalSpelExpressionParser}'s
     * {@code [\p{L}\p{N}_$]+} accepts it. Its value doesn't matter there, so an int too large is fine.
     */
    static Optional<String> typeNamePart(Token<Kind> token) {
        String text = token.text();
        boolean hex = text.length() > 1 && text.charAt(0) == '0' && (text.charAt(1) == 'x' || text.charAt(1) == 'X');
        String data = switch (token.kind()) {
            case INT -> hex ? text.substring(2) : text;
            case LONG -> text.substring(hex ? 2 : 0, text.length() - 1);
            default -> text;
        };
        if (data.isEmpty()) {
            return Optional.empty();
        }
        for (int i = 0; i < data.length(); i++) {
            char c = data.charAt(i);
            int type = Character.getType(c);
            boolean number = type == Character.DECIMAL_DIGIT_NUMBER || type == Character.LETTER_NUMBER || type == Character.OTHER_NUMBER;
            if (!Character.isLetter(c) && !number && c != '_' && c != '$') {
                return Optional.empty();
            }
        }
        return Optional.of(data);
    }

    /**
     * Why a number token with no value can't be a literal: an int or long too large, or a real whose exponent has
     * no digits. Spring's tokenizer reads these whole and its parser rejects them as literals.
     */
    static String notALiteral(Token<Kind> token) {
        String text = token.text();
        return switch (token.kind()) {
            case INT -> text.startsWith("0x") || text.startsWith("0X") ? "'" + text + "' is not an int"
                    : "'" + text + "' is not an int; write " + text + "L for a long";
            case LONG -> "'" + text + "' is not a long";
            default -> "'" + text + "' is not a real number: its exponent has no digits";
        };
    }

    private List<Token<Kind>> all() {
        List<Token<Kind>> tokens = new ArrayList<>();
        while (true) {
            // Spring's tokenizer skips a NUL as the end-of-text sentinel it appends.
            while (!cursor.atEnd() && (WHITESPACE.contains(cursor.peek()) || text.charAt(cursor.position()) == '\0')) {
                cursor.next();
            }
            if (cursor.atEnd()) {
                tokens.add(new Token<>(Kind.EOF, "", null, Span.at(end)));
                return tokens;
            }
            next().ifPresent(tokens::add);
        }
    }

    private Optional<Token<Kind>> next() {
        int start = cursor.position();
        char c = cursor.peek();
        if (c == '$' && cursor.lookingAt("$[")) {
            cursor.match("$[");
            return Optional.of(Token.from(cursor, start, Kind.SELECT_LAST, null));
        }
        if (Scanners.identifier(cursor, nameStart, namePart)) {
            String name = cursor.slice(start);
            Kind kind = name.length() <= 3 ? TEXTUAL_OPERATORS.getOrDefault(name.toLowerCase(Locale.ROOT), Kind.IDENTIFIER) : Kind.IDENTIFIER;
            return Optional.of(Token.from(cursor, start, kind, null));
        }
        if (CharClass.ASCII_DIGIT.contains(c)) {
            return Optional.of(number(start));
        }
        if (c == '\'' || c == '"') {
            Problems local = new Problems();
            String value = Scanners.quoted(cursor, c == '\'' ? SINGLE : DOUBLE, local).orElseThrow();
            local.list().forEach(problem -> malformed("This string has no closing " + c, problem.span()));
            return Optional.of(Token.from(cursor, start, Kind.STRING, value));
        }
        Optional<Kind> punctuation = PUNCTUATION.match(cursor);
        if (punctuation.isPresent()) {
            return Optional.of(Token.from(cursor, start, punctuation.get(), null));
        }
        cursor.next();
        Span span = cursor.spanFrom(start);
        if (c == '|') {
            malformed("'|' on its own is not an operator; write '||' or 'or'", span);
        } else if (c == '\\') {
            malformed("A backslash is not an escape in SpEL; double the quote to put one in a string", span);
        } else {
            malformed(unsupported(c), span);
        }
        return Optional.empty();
    }

    /**
     * A number; its value is an {@link Integer}, {@link Long}, {@link Float} or {@link Double}. It is null, with no
     * problem reported here, for an int or long too large or a real whose exponent has no digits but the text goes
     * on: Spring's parser rejects those as literals but takes them as pieces of a type name ({@link #notALiteral}).
     */
    private Token<Kind> number(int start) {
        if (cursor.peek() == '0' && (cursor.peek(1) == 'x' || cursor.peek(1) == 'X')) {
            cursor.next();
            cursor.next();
            int digitsStart = cursor.position();
            while (HEX_DIGIT.contains(cursor.peek())) {
                cursor.next();
            }
            String digits = cursor.slice(digitsStart);
            boolean isLong = cursor.match('L') || cursor.match('l');
            if (digits.isEmpty()) {
                malformed("'" + cursor.slice(start) + "' is not " + (isLong ? "a long" : "an int"), cursor.spanFrom(start));
            }
            // Too large is the parser's to report: as a piece of a type name it is fine.
            Object value = digits.isEmpty() ? null : parse(digits, 16, isLong);
            return Token.from(cursor, start, isLong ? Kind.LONG : Kind.INT, value);
        }
        digits();
        boolean real = false;
        if (cursor.peek() == '.' && CharClass.ASCII_DIGIT.contains(cursor.peek(1))) {
            real = true;
            cursor.next();
            digits();
        }
        int numberEnd = cursor.position();
        if (cursor.peek() == 'L' || cursor.peek() == 'l') {
            cursor.next();
            String digits = text.substring(start, numberEnd);
            if (real) {
                malformed("A real number can't have the long suffix L", cursor.spanFrom(start));
            }
            return Token.from(cursor, start, Kind.LONG, real ? null : parse(digits, 10, true));
        }
        if (cursor.peek() == 'e' || cursor.peek() == 'E') {
            real = true;
            cursor.next();
            if (cursor.peek() == '+' || cursor.peek() == '-') {
                cursor.next();
            }
            if (!CharClass.ASCII_DIGIT.contains(cursor.peek())) {
                if (cursor.atEnd()) {
                    // Spring's tokenizer runs off the end of the text (an ArrayIndexOutOfBoundsException).
                    malformed("The exponent of '" + cursor.slice(start) + "' has no digits", cursor.spanFrom(start));
                    return Token.from(cursor, start, Kind.REAL, null);
                }
                // Spring's tokenizer takes the next character as the exponent's first digit whatever it is, so the
                // token runs on ('1ex'); as a literal it is not a number, as a piece of a type name it may be fine.
                cursor.next();
                digits();
                boolean isFloat = cursor.peek() == 'f' || cursor.peek() == 'F';
                if (isFloat || cursor.peek() == 'd' || cursor.peek() == 'D') {
                    cursor.next();
                }
                return Token.from(cursor, start, isFloat ? Kind.FLOAT : Kind.REAL, null);
            }
            digits();
            numberEnd = cursor.position();
        }
        boolean isFloat = cursor.peek() == 'f' || cursor.peek() == 'F';
        if (isFloat || cursor.peek() == 'd' || cursor.peek() == 'D') {
            real = true;
            cursor.next();
        }
        String digits = text.substring(start, numberEnd);
        if (!real) {
            return Token.from(cursor, start, Kind.INT, parse(digits, 10, false));
        }
        Object value = isFloat ? (Object) Float.parseFloat(digits) : (Object) Double.parseDouble(digits);
        return Token.from(cursor, start, isFloat ? Kind.FLOAT : Kind.REAL, value);
    }

    /** Why {@code c} is an error, and how this Framework reports it. */
    private String unsupported(char c) {
        String message = "Unsupported character '" + Scanners.printable(c) + "'";
        if (syntax.names() == SpelSyntax.Names.ASCII && Character.isLetter(c)) {
            message += " (names take ASCII letters only before Framework 6.1)";
        }
        if (syntax.unsupportedCharacter() == SpelSyntax.Failure.ILLEGAL_STATE_EXCEPTION) {
            message += ", which Framework before 6.1.15 throws as an IllegalStateException rather than a parse error";
        }
        return message;
    }

    private void digits() {
        while (CharClass.ASCII_DIGIT.contains(cursor.peek())) {
            cursor.next();
        }
    }

    /** An int or long in {@code radix}, or null when it doesn't fit, as {@code Integer.parseInt} and Spring's literals decide. */
    private static Object parse(String digits, int radix, boolean isLong) {
        try {
            return isLong ? (Object) Long.parseLong(digits, radix) : (Object) Integer.parseInt(digits, radix);
        } catch (NumberFormatException tooLarge) {
            return null;
        }
    }

    private void malformed(String message, Span span) {
        problems.add(Problem.error(SpelParser.MALFORMED, message, span));
    }
}
