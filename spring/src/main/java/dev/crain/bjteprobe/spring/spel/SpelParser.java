package dev.crain.bjteprobe.spring.spel;

import dev.crain.bjteprobe.query.syntax.Precedence;
import dev.crain.bjteprobe.query.syntax.Precedence.Associativity;
import dev.crain.bjteprobe.query.syntax.Precedence.Infix;
import dev.crain.bjteprobe.query.syntax.Problem;
import dev.crain.bjteprobe.query.syntax.Problems;
import dev.crain.bjteprobe.query.syntax.SourceText;
import dev.crain.bjteprobe.query.syntax.Span;
import dev.crain.bjteprobe.query.syntax.Token;
import dev.crain.bjteprobe.spring.spel.SpelLexer.Kind;
import dev.crain.bjteprobe.spring.spel.SpelNode.ArrayConstructor;
import dev.crain.bjteprobe.spring.spel.SpelNode.Assign;
import dev.crain.bjteprobe.spring.spel.SpelNode.BeanRef;
import dev.crain.bjteprobe.spring.spel.SpelNode.Binary;
import dev.crain.bjteprobe.spring.spel.SpelNode.BinaryOp;
import dev.crain.bjteprobe.spring.spel.SpelNode.BooleanLiteral;
import dev.crain.bjteprobe.spring.spel.SpelNode.Chain;
import dev.crain.bjteprobe.spring.spel.SpelNode.Constructor;
import dev.crain.bjteprobe.spring.spel.SpelNode.Elvis;
import dev.crain.bjteprobe.spring.spel.SpelNode.Entry;
import dev.crain.bjteprobe.spring.spel.SpelNode.FunctionCall;
import dev.crain.bjteprobe.spring.spel.SpelNode.IncDec;
import dev.crain.bjteprobe.spring.spel.SpelNode.Indexer;
import dev.crain.bjteprobe.spring.spel.SpelNode.InlineList;
import dev.crain.bjteprobe.spring.spel.SpelNode.InlineMap;
import dev.crain.bjteprobe.spring.spel.SpelNode.MethodCall;
import dev.crain.bjteprobe.spring.spel.SpelNode.NullLiteral;
import dev.crain.bjteprobe.spring.spel.SpelNode.NumberLiteral;
import dev.crain.bjteprobe.spring.spel.SpelNode.Projection;
import dev.crain.bjteprobe.spring.spel.SpelNode.Property;
import dev.crain.bjteprobe.spring.spel.SpelNode.Select;
import dev.crain.bjteprobe.spring.spel.SpelNode.Selection;
import dev.crain.bjteprobe.spring.spel.SpelNode.StringLiteral;
import dev.crain.bjteprobe.spring.spel.SpelNode.Ternary;
import dev.crain.bjteprobe.spring.spel.SpelNode.TypeRef;
import dev.crain.bjteprobe.spring.spel.SpelNode.Unary;
import dev.crain.bjteprobe.spring.spel.SpelNode.UnaryOp;
import dev.crain.bjteprobe.spring.spel.SpelNode.Variable;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * SpEL's full grammar, by recursive descent with {@link Precedence} for the binary operators, following
 * Framework's {@code InternalSpelExpressionParser}. One grammar serves every supported version; what it accepts
 * follows the scanned version through {@link SpelSyntax}: from v5.3.39 to v7.0.9 the only change to the grammar is
 * {@code ?.[index]} and {@code .[index]}, accepted from 6.2, and an expression may be at most 10,000 characters
 * long from 5.3.27 and 6.0.8. Loosest first:
 *
 * <pre>
 * expression  = logicalOr [ "=" logicalOr | "?:" expression | "?" expression ":" expression ]
 * logicalOr   = logicalAnd { ("or" | "||") logicalAnd }
 * logicalAnd  = relational { ("and" | "&amp;&amp;") relational }
 * relational  = sum [ ("==" | "!=" | "&lt;" | "&lt;=" | ">" | ">=" | "instanceof" | "matches" | "between") sum ]
 * sum         = product { ("+" | "-") product | "++" product }
 * product     = power { ("*" | "/" | "%") power }
 * power       = unary "^" unary | unary [ "++" | "--" ]
 * unary       = ("!" | "-" | "+" | "++" | "--") unary | primary
 * primary     = start { "." step | "?." step | indexer }
 * step        = name [ arguments ] | "#" name [ arguments ] | "![" expression "]" | selection | indexer
 * start       = literal | "(" expression ")" | "T(" qualified { "[]" } ")" | "null" | "new" constructor
 *             | name [ arguments ] | "#" name [ arguments ] | ("@" | "&amp;") (name | string)
 *             | "![" expression "]" | selection | indexer | "{" list-or-map "}"
 * selection   = ("?[" | "^[" | "$[") expression "]"
 * </pre>
 *
 * The textual operators match in any case, {@code T} only in upper case. A missing operand before {@code ?:},
 * {@code ?} or {@code =} is a null literal and a missing one after {@code ?:} is too, as in Spring. It accepts what
 * Spring accepts and rejects what Spring rejects, including where Spring departs from the grammar it documents:
 *
 * <ul>
 *   <li>A power's operands take no postfix {@code ++}/{@code --}: {@code a++^2} and {@code 2^x++} are rejected.</li>
 *   <li>After a power or a postfix, {@code ++} followed by a product is read and dropped: {@code 2^3 ++ 4} is
 *       {@code 2^3}. The tree leaves it out, and an {@code IGNORED_SPEL} warning says what Spring ignores.</li>
 *   <li>A textual operator is a property or method name ({@code a.lt}, {@code lt(1)}), but not a variable, function
 *       or bean name: {@code #lt} and {@code @lt} are rejected ({@code @'lt'} is fine).</li>
 *   <li>A dotted type name in {@code T(...)} or {@code new} takes any token Spring's {@code [\p{L}\p{N}_$]+}
 *       accepts, numbers included, whatever their value: {@code T(a.1L)} names {@code a.1}.</li>
 * </ul>
 *
 * <p>A problem is {@code MALFORMED_SPEL}, an error with a caret. Parsing stops at the first syntax error, as
 * Spring's does; lexing reports every bad token first.
 */
public final class SpelParser {
    public static final String MALFORMED = "MALFORMED_SPEL";
    /** A warning: Spring parses part of the text and then ignores it ({@code 2^3 ++ 4}). */
    public static final String IGNORED = "IGNORED_SPEL";
    /** Deeper nesting than this is reported rather than risk the stack (Framework's main branch adds a similar limit). */
    static final int MAX_NESTING = 256;

    /** A parse: the tree when there is no error, and the problems. */
    public record Parsed(SourceText source, Optional<SpelNode> root, List<Problem> problems) {
        public Parsed {
            problems = List.copyOf(problems);
        }

        public boolean malformed() {
            return root.isEmpty();
        }

        /** Every problem, each with a caret under it. */
        public List<String> rendered() {
            return problems.stream().map(problem -> problem.render(source)).toList();
        }
    }

    private final List<Token<Kind>> tokens;
    private final String text;
    private final Problems warnings;
    private final SpelSyntax syntax;
    private int position;
    private int depth;

    private SpelParser(List<Token<Kind>> tokens, String text, Problems warnings, SpelSyntax syntax) {
        this.tokens = tokens;
        this.text = text;
        this.warnings = warnings;
        this.syntax = syntax;
    }

    /** {@code text} as one expression, under the newest rules; {@code name} says where it came from. */
    public static Parsed parse(String name, String text) {
        return parse(name, text, SpelSyntax.LATEST);
    }

    /** {@code text} as one expression, as the Framework whose rules {@code syntax} gives parses it. */
    public static Parsed parse(String name, String text, SpelSyntax syntax) {
        SourceText source = new SourceText(name, text);
        Problems problems = new Problems();
        Optional<SpelNode> root = parse(text, 0, text.length(), problems, syntax);
        return new Parsed(source, root, problems.list());
    }

    /**
     * {@code text[from, to)} as one expression, with spans in the whole text; empty after an error. Its length is
     * what Spring checks against {@link SpelSyntax#maxLength()}.
     */
    static Optional<SpelNode> parse(String text, int from, int to, Problems problems, SpelSyntax syntax) {
        if (syntax.maxLength() > 0 && to - from > syntax.maxLength()) {
            problems.add(Problem.error(MALFORMED, "The expression is " + (to - from) + " characters long, and Spring parses at most "
                    + syntax.maxLength(), new Span(from, to)));
            return Optional.empty();
        }
        Problems lexing = new Problems();
        List<Token<Kind>> tokens = SpelLexer.tokens(text, from, to, lexing, syntax);
        lexing.list().forEach(problems::add);
        if (lexing.hasErrors()) {
            return Optional.empty();
        }
        // Warnings only count for a tree: once Spring fails, what it would have ignored doesn't matter.
        Problems warnings = new Problems();
        SpelParser parser = new SpelParser(tokens, text, warnings, syntax);
        try {
            SpelNode root = parser.expression();
            if (root == null) {
                Token<Kind> next = parser.peek();
                throw next.is(Kind.EOF)
                        ? new Malformed("There is no expression", next.span())
                        : new Malformed("Unexpected " + describe(next) + " where an expression should start", next.span());
            }
            if (!parser.peek().is(Kind.EOF)) {
                throw new Malformed("Unexpected " + describe(parser.peek()) + " after a complete expression", parser.peek().span());
            }
            warnings.list().forEach(problems::add);
            return Optional.of(root);
        } catch (Malformed malformed) {
            problems.add(Problem.error(MALFORMED, malformed.getMessage(), malformed.span));
            return Optional.empty();
        }
    }

    /** A syntax error: parsing stops, as Spring's does. */
    private static final class Malformed extends RuntimeException {
        final Span span;

        Malformed(String message, Span span) {
            super(message, null, false, false);
            this.span = span;
        }
    }

    // expression = logicalOr [ "=" logicalOr | "?:" expression | "?" expression ":" expression ]
    private SpelNode expression() {
        enter();
        try {
            SpelNode left = logicalOr();
            Token<Kind> next = peek();
            if (next.is(Kind.ASSIGN)) {
                left = orImplicitNull(left, next);
                take();
                SpelNode value = required(logicalOr(), next, "the value to assign");
                return new Assign(left, value, left.span().to(value.span()));
            }
            if (next.is(Kind.ELVIS)) {
                left = orImplicitNull(left, next);
                take();
                SpelNode ifEmpty = expression();
                if (ifEmpty == null) {
                    ifEmpty = new NullLiteral("", Span.at(next.span().end()));
                }
                return new Elvis(left, ifEmpty, left.span().to(ifEmpty.span()));
            }
            if (next.is(Kind.QMARK)) {
                left = orImplicitNull(left, next);
                take();
                SpelNode ifTrue = required(expression(), next, "the value if true");
                expect(Kind.COLON, "':' between the values of '?'");
                SpelNode ifFalse = required(expression(), next, "the value if false");
                return new Ternary(left, ifTrue, ifFalse, left.span().to(ifFalse.span()));
            }
            return left;
        } finally {
            depth--;
        }
    }

    private static SpelNode orImplicitNull(SpelNode left, Token<Kind> operator) {
        return left != null ? left : new NullLiteral("", Span.at(operator.span().start()));
    }

    /** A binary operator, or Spring's {@code ++} in a sum, which reads a product and drops it ({@code binary} null). */
    private record Operator(BinaryOp binary) {
    }

    /** {@code logicalOr} down to {@code product}: the binary operators but power, by precedence. */
    private SpelNode logicalOr() {
        return Precedence.parse(new Precedence.Grammar<Operator, SpelNode>() {
            @Override
            public Optional<Infix<Operator>> peekInfix() {
                return infix(peek());
            }

            @Override
            public Span consumeInfix() {
                return take().span();
            }

            @Override
            public SpelNode operand() {
                return powerOperand();
            }

            @Override
            public SpelNode binary(Operator op, Span at, SpelNode left, SpelNode right) {
                if (left == null) {
                    throw new Malformed("'" + text.substring(at.start(), at.end()) + "' has no left operand", at);
                }
                if (right == null) {
                    throw new Malformed("'" + text.substring(at.start(), at.end()) + "' has no right operand", at);
                }
                if (op.binary() == null) {
                    Span dropped = at.to(right.span());
                    warnings.add(Problem.warning(IGNORED, "Spring reads '" + text.substring(dropped.start(), dropped.end())
                            + "' here and ignores it", dropped));
                    return left;
                }
                return new Binary(op.binary(), left, right, left.span().to(right.span()));
            }
        });
    }

    /**
     * The binary operator {@code token} is, with its power: or, and, relational, sum, product. A {@code ++} here
     * follows a power or a postfix, which don't take it: Spring's sum loop reads it and the product after it, and
     * drops both.
     */
    private static Optional<Infix<Operator>> infix(Token<Kind> token) {
        if (token.is(Kind.INC)) {
            return Optional.of(new Infix<>(new Operator(null), 4, Associativity.LEFT));
        }
        String word = token.is(Kind.IDENTIFIER) ? token.text().toLowerCase(Locale.ROOT) : "";
        BinaryOp op = switch (token.kind()) {
            case OR -> BinaryOp.OR;
            case AND -> BinaryOp.AND;
            case EQ -> BinaryOp.EQ;
            case NE -> BinaryOp.NE;
            case LT -> BinaryOp.LT;
            case LE -> BinaryOp.LE;
            case GT -> BinaryOp.GT;
            case GE -> BinaryOp.GE;
            case PLUS -> BinaryOp.ADD;
            case MINUS -> BinaryOp.SUBTRACT;
            case STAR -> BinaryOp.MULTIPLY;
            case DIV -> BinaryOp.DIVIDE;
            case MOD -> BinaryOp.MODULUS;
            case IDENTIFIER -> switch (word) {
                case "or" -> BinaryOp.OR;
                case "and" -> BinaryOp.AND;
                case "instanceof" -> BinaryOp.INSTANCEOF;
                case "matches" -> BinaryOp.MATCHES;
                case "between" -> BinaryOp.BETWEEN;
                default -> null;
            };
            default -> null;
        };
        if (op == null) {
            return Optional.empty();
        }
        Operator operator = new Operator(op);
        return Optional.of(switch (op) {
            case OR -> new Infix<>(operator, 1, Associativity.LEFT);
            case AND -> new Infix<>(operator, 2, Associativity.LEFT);
            case EQ, NE, LT, LE, GT, GE, INSTANCEOF, MATCHES, BETWEEN -> new Infix<>(operator, 3, Associativity.NONE);
            case ADD, SUBTRACT -> new Infix<>(operator, 4, Associativity.LEFT);
            case MULTIPLY, DIVIDE, MODULUS -> new Infix<>(operator, 5, Associativity.LEFT);
            case POWER -> throw new IllegalStateException("'^' is read with its operands, in powerOperand");
        });
    }

    /**
     * {@code power = unary "^" unary | unary [ "++" | "--" ]}, as Spring's {@code eatPowerIncDecExpression}: an
     * operand of the binary operators, null when nothing starts here. A power's operands take no postfix, and a
     * power takes none after it.
     */
    private SpelNode powerOperand() {
        SpelNode operand = unary();
        if (peek().is(Kind.POWER)) {
            Token<Kind> caret = take();
            SpelNode exponent = unary();
            if (operand == null) {
                throw new Malformed("'^' has no left operand", caret.span());
            }
            if (exponent == null) {
                throw new Malformed("'^' has no right operand", caret.span());
            }
            return new Binary(BinaryOp.POWER, operand, exponent, operand.span().to(exponent.span()));
        }
        if (operand != null && (peek().is(Kind.INC) || peek().is(Kind.DEC))) {
            Token<Kind> operator = take();
            return new IncDec(operator.is(Kind.INC), false, operand, operand.span().to(operator.span()));
        }
        return operand;
    }

    // unary = ("!" | "-" | "+" | "++" | "--") unary | primary
    private SpelNode unary() {
        Token<Kind> next = peek();
        if (next.is(Kind.NOT) || next.is(Kind.PLUS) || next.is(Kind.MINUS) || next.is(Kind.INC) || next.is(Kind.DEC)) {
            enter();
            try {
                take();
                SpelNode operand = required(unary(), next, "an operand");
                Span span = next.span().to(operand.span());
                return switch (next.kind()) {
                    case NOT -> new Unary(UnaryOp.NOT, operand, span);
                    case PLUS -> new Unary(UnaryOp.PLUS, operand, span);
                    case MINUS -> new Unary(UnaryOp.MINUS, operand, span);
                    default -> new IncDec(next.is(Kind.INC), true, operand, span);
                };
            } finally {
                depth--;
            }
        }
        return primary();
    }

    // primary = start { "." step | "?." step | indexer }
    private SpelNode primary() {
        SpelNode start = start();
        if (start == null) {
            return null;
        }
        List<SpelNode> steps = new ArrayList<>();
        while (true) {
            Token<Kind> next = peek();
            if (next.is(Kind.DOT) || next.is(Kind.SAFE_NAVI)) {
                steps.add(step());
            } else if (next.is(Kind.LSQUARE)) {
                steps.add(indexer(false));
            } else {
                break;
            }
        }
        return steps.isEmpty() ? start : new Chain(start, steps, start.span().to(steps.getLast().span()));
    }

    /** What follows {@code .} or {@code ?.}. */
    private SpelNode step() {
        Token<Kind> dot = take();
        boolean nullSafe = dot.is(Kind.SAFE_NAVI);
        Token<Kind> next = peek();
        SpelNode step;
        if (SpelLexer.isName(next)) {
            step = methodOrProperty(nullSafe);
        } else if (next.is(Kind.HASH)) {
            step = functionOrVariable();
        } else if (next.is(Kind.PROJECT)) {
            step = projection(nullSafe);
        } else if (next.is(Kind.SELECT) || next.is(Kind.SELECT_FIRST) || next.is(Kind.SELECT_LAST)) {
            step = selection(nullSafe);
        } else if (next.is(Kind.LSQUARE)) {
            if (!syntax.dottedIndex()) {
                throw new Malformed("Unexpected '[' after '" + dot.text() + "': indexing after a dot needs Framework 6.2", next.span());
            }
            step = indexer(nullSafe);
        } else {
            throw next.is(Kind.EOF)
                    ? new Malformed("The expression ends after '" + dot.text() + "'", dot.span())
                    : new Malformed("Unexpected " + describe(next) + " after '" + dot.text() + "'", next.span());
        }
        return step;
    }

    // start, in Spring's order: literal, parentheses, type, null, constructor, name, variable, bean, ...
    private SpelNode start() {
        Token<Kind> next = peek();
        if (SpelLexer.isNumber(next)) {
            take();
            if (next.value() == null) {
                throw new Malformed(SpelLexer.notALiteral(next), next.span());
            }
            return new NumberLiteral((Number) next.value(), next.text(), next.span());
        }
        if (next.is(Kind.STRING)) {
            take();
            return new SpelNode.StringLiteral((String) next.value(), next.text(), next.span());
        }
        if (isWord(next, "true") || isWord(next, "false")) {
            take();
            return new BooleanLiteral(isWord(next, "true"), next.text(), next.span());
        }
        if (next.is(Kind.LPAREN)) {
            take();
            SpelNode inner = required(expression(), next, "an expression inside '('");
            expect(Kind.RPAREN, "')' to close '('");
            return inner;
        }
        if (next.is(Kind.IDENTIFIER) && next.text().equals("T")) {
            return type();
        }
        if (isWord(next, "null")) {
            take();
            return new NullLiteral(next.text(), next.span());
        }
        if (isWord(next, "new")) {
            return constructor();
        }
        if (SpelLexer.isName(next)) {
            return methodOrProperty(false);
        }
        if (next.is(Kind.HASH)) {
            return functionOrVariable();
        }
        if (next.is(Kind.BEAN_REF) || next.is(Kind.FACTORY_BEAN_REF)) {
            return bean();
        }
        if (next.is(Kind.PROJECT)) {
            return projection(false);
        }
        if (next.is(Kind.SELECT) || next.is(Kind.SELECT_FIRST) || next.is(Kind.SELECT_LAST)) {
            return selection(false);
        }
        if (next.is(Kind.LSQUARE)) {
            return indexer(false);
        }
        if (next.is(Kind.LCURLY)) {
            return listOrMap();
        }
        return null;
    }

    private static boolean isWord(Token<Kind> token, String word) {
        return token.is(Kind.IDENTIFIER) && token.text().equalsIgnoreCase(word);
    }

    /** {@code T(qualified {[]})}, or {@code T} as a map key ({@code [T]}). */
    private SpelNode type() {
        Token<Kind> t = take();
        if (peek().is(Kind.RSQUARE)) {
            return new Property(t.text(), false, t.span());
        }
        expect(Kind.LPAREN, "'(' after T");
        String type = qualified();
        int dimensions = 0;
        while (peek().is(Kind.LSQUARE)) {
            take();
            expect(Kind.RSQUARE, "']' after '[' in an array type");
            dimensions++;
        }
        Token<Kind> close = expect(Kind.RPAREN, "')' to close T(");
        return new TypeRef(type, dimensions, t.span().to(close.span()));
    }

    /** {@code new a.B(args)}, {@code new int[2]}, {@code new int[]{1, 2}}; or {@code new} as a map key. */
    private SpelNode constructor() {
        Token<Kind> word = take();
        if (peek().is(Kind.RSQUARE)) {
            return new Property(word.text(), false, word.span());
        }
        String type = qualified();
        if (peek().is(Kind.LSQUARE)) {
            List<Optional<SpelNode>> dimensions = new ArrayList<>();
            Span end = word.span();
            while (peek().is(Kind.LSQUARE)) {
                Token<Kind> open = take();
                dimensions.add(peek().is(Kind.RSQUARE) ? Optional.empty() : Optional.of(required(expression(), open, "an array size")));
                end = expect(Kind.RSQUARE, "']' to close the array size").span();
            }
            Optional<SpelNode> initializer = Optional.empty();
            if (peek().is(Kind.LCURLY)) {
                initializer = Optional.of(listOrMap());
                end = initializer.get().span();
            }
            return new ArrayConstructor(type, dimensions, initializer, word.span().to(end));
        }
        if (!peek().is(Kind.LPAREN)) {
            throw new Malformed("A constructor call needs '(' after the type", peek().span());
        }
        List<SpelNode> args = new ArrayList<>();
        Span close = arguments(args);
        return new Constructor(type, args, word.span().to(close));
    }

    /**
     * A dotted name, as Spring's {@code eatPossiblyQualifiedId} reads one: names, numbers Spring takes as pieces
     * ({@link SpelLexer#typeNamePart}) and dots, in any order.
     */
    private String qualified() {
        List<String> parts = new ArrayList<>();
        while (true) {
            Token<Kind> next = peek();
            Optional<String> number = SpelLexer.isNumber(next) ? SpelLexer.typeNamePart(next) : Optional.empty();
            if (next.is(Kind.DOT)) {
                take();
            } else if (SpelLexer.isName(next)) {
                parts.add(take().text());
            } else if (number.isPresent()) {
                take();
                parts.add(number.get());
            } else {
                break;
            }
        }
        if (parts.isEmpty()) {
            throw new Malformed(peek().is(Kind.EOF) ? "The expression ends where a type name should be"
                    : "Expected a type name, not " + describe(peek()), peek().span());
        }
        return String.join(".", parts);
    }

    private SpelNode methodOrProperty(boolean nullSafe) {
        Token<Kind> name = take();
        if (peek().is(Kind.LPAREN)) {
            List<SpelNode> args = new ArrayList<>();
            Span close = arguments(args);
            return new MethodCall(name.text(), args, nullSafe, name.span().to(close));
        }
        return new Property(name.text(), nullSafe, name.span());
    }

    /** {@code #name} or {@code #name(args)}. */
    private SpelNode functionOrVariable() {
        Token<Kind> hash = take();
        Token<Kind> name = peek();
        if (!name.is(Kind.IDENTIFIER)) {
            throw new Malformed(SpelLexer.isName(name)
                    ? "'" + name.text() + "' is an operator, which Spring doesn't take as a variable or function name"
                    : "Expected a variable or function name after '#', not " + describe(name), name.span());
        }
        take();
        if (peek().is(Kind.LPAREN)) {
            List<SpelNode> args = new ArrayList<>();
            Span close = arguments(args);
            return new FunctionCall(name.text(), args, hash.span().to(close));
        }
        return new Variable(name.text(), hash.span().to(name.span()));
    }

    /** {@code (a, b)}, a trailing comma allowed as in Spring; returns the closing parenthesis's span. */
    private Span arguments(List<SpelNode> args) {
        Token<Kind> open = take();
        while (!peek().is(Kind.RPAREN)) {
            if (peek().is(Kind.EOF)) {
                throw new Malformed("The arguments that start here have no closing ')'", open.span());
            }
            args.add(required(expression(), peek(), "an argument"));
            if (!peek().is(Kind.COMMA)) {
                break;
            }
            take();
        }
        return expect(Kind.RPAREN, "')' to close the arguments").span();
    }

    /** {@code @name}, {@code @'a.b'}, {@code &name}. */
    private SpelNode bean() {
        Token<Kind> at = take();
        Token<Kind> name = peek();
        String bean;
        if (name.is(Kind.IDENTIFIER)) {
            bean = name.text();
        } else if (SpelLexer.isName(name)) {
            throw new Malformed("'" + name.text() + "' is an operator, which Spring doesn't take as a bean name; write "
                    + at.text() + "'" + name.text() + "'", name.span());
        } else if (name.is(Kind.STRING)) {
            // Spring strips the quotes only, without un-doubling.
            bean = name.text().substring(1, Math.max(1, name.text().length() - 1));
        } else {
            throw new Malformed("A bean reference is @name or @'name'", at.span());
        }
        take();
        return new BeanRef(bean, at.is(Kind.FACTORY_BEAN_REF), at.span().to(name.span()));
    }

    private SpelNode projection(boolean nullSafe) {
        Token<Kind> open = take();
        SpelNode expression = required(expression(), open, "the projection");
        Token<Kind> close = expect(Kind.RSQUARE, "']' to close the projection");
        return new Projection(expression, nullSafe, open.span().to(close.span()));
    }

    private SpelNode selection(boolean nullSafe) {
        Token<Kind> open = take();
        Select kind = open.is(Kind.SELECT_FIRST) ? Select.FIRST : open.is(Kind.SELECT_LAST) ? Select.LAST : Select.ALL;
        SpelNode criteria = required(expression(), open, "the selection criteria");
        Token<Kind> close = expect(Kind.RSQUARE, "']' to close the selection");
        return new Selection(kind, criteria, nullSafe, open.span().to(close.span()));
    }

    private SpelNode indexer(boolean nullSafe) {
        Token<Kind> open = take();
        SpelNode index = required(expression(), open, "an index");
        Token<Kind> close = expect(Kind.RSQUARE, "']' to close the index");
        return new Indexer(index, nullSafe, open.span().to(close.span()));
    }

    /** {@code {}}, {@code {:}}, {@code {a, b}} or {@code {k: v, ...}}. */
    private SpelNode listOrMap() {
        Token<Kind> open = take();
        if (peek().is(Kind.RCURLY)) {
            return new InlineList(List.of(), open.span().to(take().span()));
        }
        if (peek().is(Kind.COLON)) {
            take();
            return new InlineMap(List.of(), open.span().to(expect(Kind.RCURLY, "'}' to close the empty map '{:'").span()));
        }
        SpelNode first = required(expression(), open, "a list element or map key");
        if (peek().is(Kind.COLON)) {
            take();
            List<Entry> entries = new ArrayList<>();
            entries.add(new Entry(first, required(expression(), open, "a map value")));
            while (peek().is(Kind.COMMA)) {
                take();
                SpelNode key = required(expression(), open, "a map key");
                expect(Kind.COLON, "':' after the map key");
                entries.add(new Entry(key, required(expression(), open, "a map value")));
            }
            return new InlineMap(entries, open.span().to(expect(Kind.RCURLY, "'}' to close the map").span()));
        }
        if (!peek().is(Kind.RCURLY) && !peek().is(Kind.COMMA)) {
            throw new Malformed("Expected ',' or '}' in the list, or ':' in a map, not " + describe(peek()), peek().span());
        }
        List<SpelNode> elements = new ArrayList<>();
        elements.add(first);
        while (peek().is(Kind.COMMA)) {
            take();
            elements.add(required(expression(), open, "a list element"));
        }
        return new InlineList(elements, open.span().to(expect(Kind.RCURLY, "'}' to close the list").span()));
    }

    private SpelNode required(SpelNode node, Token<Kind> after, String what) {
        if (node != null) {
            return node;
        }
        Token<Kind> next = peek();
        throw next.is(Kind.EOF)
                ? new Malformed("The expression ends where " + what + " should be", after.span())
                : new Malformed("Expected " + what + ", not " + describe(next), next.span());
    }

    private Token<Kind> expect(Kind kind, String what) {
        Token<Kind> next = peek();
        if (!next.is(kind)) {
            throw new Malformed(next.is(Kind.EOF) ? "The expression ends without " + what : "Expected " + what + ", not " + describe(next),
                    next.span());
        }
        return take();
    }

    private void enter() {
        if (++depth > MAX_NESTING) {
            depth = 0;
            throw new Malformed("The expression nests more than " + MAX_NESTING + " deep", peek().span());
        }
    }

    private Token<Kind> peek() {
        return tokens.get(position);
    }

    private Token<Kind> take() {
        Token<Kind> token = tokens.get(position);
        if (!token.is(Kind.EOF)) {
            position++;
        }
        return token;
    }

    private static String describe(Token<Kind> token) {
        return token.is(Kind.EOF) ? "the end of the expression" : "'" + token.text() + "'";
    }
}
