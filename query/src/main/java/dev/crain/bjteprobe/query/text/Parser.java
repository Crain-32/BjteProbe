package dev.crain.bjteprobe.query.text;

import dev.crain.bjteprobe.query.schema.Builtins;
import dev.crain.bjteprobe.query.syntax.Problem;
import dev.crain.bjteprobe.query.syntax.Problems;
import dev.crain.bjteprobe.query.syntax.SourceText;
import dev.crain.bjteprobe.query.syntax.Span;
import dev.crain.bjteprobe.query.syntax.Token;
import dev.crain.bjteprobe.query.text.Lexer.Kind;
import dev.crain.bjteprobe.query.tree.Document;
import dev.crain.bjteprobe.query.tree.Expr;
import dev.crain.bjteprobe.query.tree.Import;
import dev.crain.bjteprobe.query.tree.Node;
import dev.crain.bjteprobe.query.tree.QueryNode;
import dev.crain.bjteprobe.query.tree.Statement;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * Recursive descent over the tokens, with Pratt-style operator precedence for expressions. The grammar is
 * {@code docs/query-language.md}.
 *
 * <p>Error recovery is per statement: a syntax error abandons the statement it is in, and parsing resumes at the
 * next word that starts one, so one run reports an error in each broken statement.
 */
public final class Parser {
    /**
     * Words that can never be a name. {@code config}, {@code closed}, {@code source}, {@code sink}, {@code param},
     * {@code return}, {@code through}, {@code as}, {@code groupedBy}, {@code orderedBy}, {@code then} and
     * {@code assumptions} only mean something in place.
     */
    static final Set<String> RESERVED = Set.of("import", "def", "with", "from", "where", "select", "exists", "flow", "assuming",
            "and", "or", "not", "has", "in", "true", "false");

    private static final Set<String> STATEMENT_STARTS = Set.of("def", "with", "import", "flow");

    private final List<Token<Kind>> tokens;
    private final Problems problems;
    private final IdentityHashMap<Node, Span> spans = new IdentityHashMap<>();
    private int position;
    private int withDepth;

    private Parser(List<Token<Kind>> tokens, Problems problems) {
        this.tokens = tokens;
        this.problems = problems;
    }

    /** Whether {@code text} can be written as a name: an identifier that isn't a reserved word. */
    public static boolean isName(String text) {
        return !RESERVED.contains(text) && Lexer.isIdentifier(text);
    }

    public static Parsed parse(SourceText source) {
        Problems problems = new Problems();
        Parser parser = new Parser(Lexer.tokens(source.text(), problems), problems);
        Document document = parser.document();
        return new Parsed(source, document, parser.spans, problems.list());
    }

    /**
     * A piece of a document parsed on its own, with nothing before or after it: a {@code with} block's settings or an
     * {@code assumptions} declaration's list, as the CLI's {@code --with} and {@code --assume} give them. {@code value}
     * is null when there are errors; spans are offsets into {@code source}.
     */
    public record Fragment<T>(SourceText source, T value, Map<Node, Span> spans, List<Problem> problems) {
        public Fragment {
            spans = java.util.Collections.unmodifiableMap(spans);
            problems = List.copyOf(problems);
        }

        public boolean hasErrors() {
            return problems.stream().anyMatch(Problem::isError);
        }
    }

    /**
     * {@code domain spring, flowDepth 32}: settings as a {@code with} writes them before its block, and nothing else, so
     * text that would close a block or add a statement is an error ({@code EXPECTED_EOF}).
     */
    public static Fragment<List<Statement.Setting>> settings(SourceText source) {
        return fragment(source, parser -> parser.settingList(true), "after the settings");
    }

    /** {@code profiles("prod"), config closed}: assumptions as an {@code assumptions} declaration lists them, and nothing else. */
    public static Fragment<List<QueryNode.Assume>> assumptions(SourceText source) {
        return fragment(source, Parser::assumptionList, "after the assumptions");
    }

    private static <T> Fragment<T> fragment(SourceText source, Function<Parser, T> body, String purpose) {
        Problems problems = new Problems();
        Parser parser = new Parser(Lexer.tokens(source.text(), problems), problems);
        T value = null;
        try {
            value = body.apply(parser);
            parser.expect(Kind.EOF, purpose);
        } catch (SyntaxError error) {
            value = null;
        }
        List<Problem> found = problems.list();
        return new Fragment<>(source, found.stream().anyMatch(Problem::isError) ? null : value, parser.spans, found);
    }

    /** Thrown after the problem is recorded, to abandon the current statement. */
    private static final class SyntaxError extends RuntimeException {
        SyntaxError() {
            super(null, null, false, false);
        }
    }

    // Statements

    private Document document() {
        Token<Kind> start = peek();
        List<Import> imports = new ArrayList<>();
        List<Statement> statements = new ArrayList<>();
        while (!peek().is(Kind.EOF)) {
            int before = position;
            try {
                if (isWord(peek(), "import")) {
                    if (!statements.isEmpty()) {
                        problems.error("IMPORT_AFTER_STATEMENT", "Imports must come before the first statement", peek().span());
                    }
                    imports.add(importDeclaration());
                } else {
                    statements.add(statement());
                }
            } catch (SyntaxError error) {
                synchronize(before);
            }
        }
        return node(new Document(imports, statements), start);
    }

    private Import importDeclaration() {
        Token<Kind> start = expectWord("import");
        if (isWord(peek(), "def")) {
            // import def a, b from "file.query": text definitions, by name only.
            advance();
            List<String> names = new ArrayList<>();
            do {
                names.add(name("a definition's name"));
            } while (match(Kind.COMMA));
            expectWord("from");
            Token<Kind> file = expect(Kind.STRING, "naming the query file to import the definitions from");
            return node(new Import((String) file.value(), Import.Kind.DEFINITIONS, names), start);
        }
        StringBuilder path = new StringBuilder(name("a symbol id or package"));
        while (match(Kind.DOT)) {
            if (match(Kind.STAR)) {
                return node(new Import(path.toString(), Import.Kind.ALL, List.of()), start);
            }
            if (match(Kind.LBRACE)) {
                List<String> members = new ArrayList<>();
                do {
                    members.add(name("a symbol name"));
                } while (match(Kind.COMMA));
                expect(Kind.RBRACE, "to close the import list");
                return node(new Import(path.toString(), Import.Kind.SOME, members), start);
            }
            path.append('.').append(name("a symbol id or package"));
        }
        return node(new Import(path.toString(), Import.Kind.ONE, List.of()), start);
    }

    private Statement statement() {
        Token<Kind> start = peek();
        if (isWord(start, "def")) {
            return definition();
        }
        if (isWord(start, "with")) {
            return with();
        }
        if (isWord(start, "from") || isWord(start, "exists") || isWord(start, "flow")) {
            return node(new Statement.Run(query()), start);
        }
        // assumptions name = ...: a word in place only, so a variable or relation may still be named assumptions.
        if (isWord(start, "assumptions") && peek(1).is(Kind.IDENT) && peek(2).is(Kind.ASSIGN)) {
            return assumptionsDeclaration();
        }
        throw error("EXPECTED_STATEMENT", "Expected a statement (def, with, from, exists, flow or assumptions), found " + describe(start),
                start.span());
    }

    /** {@code assumptions name = a(...), config closed}: an assumption configuration. */
    private Statement.Assumptions assumptionsDeclaration() {
        Token<Kind> start = expectWord("assumptions");
        String name = name("the assumption configuration's name");
        expect(Kind.ASSIGN, "before the configuration's assumptions");
        return node(new Statement.Assumptions(name, assumptionList()), start);
    }

    private Statement.Definition definition() {
        Token<Kind> start = expectWord("def");
        String name = name("a definition name");
        expect(Kind.LPAREN, "after the definition name");
        List<Statement.Param> params = new ArrayList<>();
        if (!peek().is(Kind.RPAREN)) {
            do {
                Token<Kind> paramStart = peek();
                String paramName = name("a parameter name");
                expect(Kind.COLON, "between a parameter and its type");
                String type = name("a type name");
                params.add(node(new Statement.Param(paramName, type), paramStart));
            } while (match(Kind.COMMA));
        }
        expect(Kind.RPAREN, "to close the parameter list");
        expect(Kind.ASSIGN, "before the definition's query");
        QueryNode body = query();
        return node(new Statement.Definition(name, params, body), start);
    }

    private Statement.With with() {
        Token<Kind> start = expectWord("with");
        List<Statement.Setting> settings = settingList(false);
        expect(Kind.LBRACE, "to open the block of statements the settings apply to");
        List<Statement> body = new ArrayList<>();
        withDepth++;
        try {
            while (!peek().is(Kind.RBRACE) && !peek().is(Kind.EOF)) {
                int before = position;
                try {
                    body.add(statement());
                } catch (SyntaxError error) {
                    synchronize(before);
                }
            }
        } finally {
            withDepth--;
        }
        expect(Kind.RBRACE, "to close the 'with' block");
        return node(new Statement.With(settings, body), start);
    }

    /** {@code name value, ...}; {@code alone}: the list is all there is ({@link #settings}), so a bare setting may end it. */
    private List<Statement.Setting> settingList(boolean alone) {
        List<Statement.Setting> settings = new ArrayList<>();
        do {
            Token<Kind> settingStart = peek();
            String name = name("a setting name");
            // A bare setting, with no value before the next setting or the block: a Bool switched on,
            // with ignoreDeadCode { ... }. The type checker says what a bare setting of another type lacks.
            boolean bare = peek().is(Kind.COMMA) || peek().is(Kind.LBRACE) || (alone && peek().is(Kind.EOF));
            Statement.SettingValue value = bare ? node(new Statement.Bare(), settingStart) : settingCondition(Expr.Op.OR);
            settings.add(node(new Statement.Setting(name, value), settingStart));
        } while (match(Kind.COMMA));
        return settings;
    }

    /**
     * Setting values composed with {@code and} and {@code or}, {@code and} binding tighter, both associating left:
     * {@code App and Beans or "com.acme.*"}. Parentheses group.
     */
    private Statement.SettingValue settingCondition(Expr.Op loosest) {
        Token<Kind> start = peek();
        Statement.SettingValue left = loosest == Expr.Op.OR ? settingCondition(Expr.Op.AND) : settingTerm();
        while (isWord(peek(), loosest.text())) {
            advance();
            Statement.SettingValue right = loosest == Expr.Op.OR ? settingCondition(Expr.Op.AND) : settingTerm();
            left = node(new Statement.Combine(loosest, left, right), start);
        }
        return left;
    }

    /** A setting value, or a parenthesised composition of them. */
    private Statement.SettingValue settingTerm() {
        if (match(Kind.LPAREN)) {
            Statement.SettingValue inner = settingCondition(Expr.Op.OR);
            expect(Kind.RPAREN, "to close the parenthesis");
            return inner;
        }
        return settingValue(true);
    }

    /** A literal, a word ({@code All}), or at the top a bracketed list of those ({@code [App, "com.acme.*"]}). */
    private Statement.SettingValue settingValue(boolean listAllowed) {
        Token<Kind> token = peek();
        if (listAllowed && match(Kind.LBRACKET)) {
            List<Statement.SettingValue> items = new ArrayList<>();
            if (!peek().is(Kind.RBRACKET)) {
                do {
                    items.add(settingValue(false));
                } while (match(Kind.COMMA));
            }
            expect(Kind.RBRACKET, "to close the list");
            return node(new Statement.Items(items), token);
        }
        if (token.is(Kind.IDENT) && !isWord(token, "true") && !isWord(token, "false")) {
            // A word, or a dotted one: a domain's area (spring.beans).
            return node(new Statement.Word(dottedName("a setting value")), token);
        }
        if (!token.is(Kind.STRING) && !token.is(Kind.INT) && !token.is(Kind.IDENT)) {
            throw error("EXPECTED_SETTING_VALUE", "Expected a setting's value (a string, number, true, false, a word, or a [list])"
                    + ", found " + describe(token), token.span());
        }
        return literal();
    }

    private Expr.Literal literal() {
        Token<Kind> token = peek();
        if (token.is(Kind.STRING)) {
            advance();
            return node(new Expr.Str((String) token.value()), token);
        }
        if (token.is(Kind.INT)) {
            advance();
            return node(new Expr.Int((Long) token.value()), token);
        }
        if (isWord(token, "true") || isWord(token, "false")) {
            advance();
            return node(new Expr.Bool(isWord(token, "true")), token);
        }
        throw error("EXPECTED_LITERAL", "Expected a string, number, true or false, found " + describe(token), token.span());
    }

    // Queries

    private QueryNode query() {
        Token<Kind> start = peek();
        QueryNode.From from;
        if (isWord(start, "from")) {
            advance();
            List<QueryNode.Binding> bindings = bindings();
            Optional<Expr> where = where();
            from = node(new QueryNode.From(bindings, where), start);
            expectWord("select");
            List<Expr> columns = new ArrayList<>();
            do {
                columns.add(expression());
            } while (match(Kind.COMMA));
            List<Expr> groupedBy = isWord(peek(), "groupedBy") ? keys() : List.of();
            List<Expr> orderedBy = isWord(peek(), "orderedBy") ? orderKeys() : List.of();
            return node(new QueryNode.Select(from, columns, groupedBy, orderedBy, assuming()), start);
        }
        if (isWord(start, "exists")) {
            advance();
            List<QueryNode.Binding> bindings = bindings();
            Optional<Expr> where = where();
            from = node(new QueryNode.From(bindings, where), start);
            return node(new QueryNode.Exists(from, assuming()), start);
        }
        if (isWord(start, "flow")) {
            return flow();
        }
        throw error("EXPECTED_QUERY", "Expected a query (from, exists or flow), found " + describe(start), start.span());
    }

    /** After {@code groupedBy} or {@code orderedBy}: one or more expressions. */
    private List<Expr> keys() {
        advance();
        List<Expr> keys = new ArrayList<>();
        do {
            keys.add(expression());
        } while (match(Kind.COMMA));
        return keys;
    }

    /**
     * After {@code orderedBy}: keys separated by commas or {@code then}, which mean the same, each keys merged with
     * {@code and}, associating left. A key itself binds at least as tightly as
     * {@code not}, so a boolean {@code and} or {@code or} in a key is parenthesised.
     */
    private List<Expr> orderKeys() {
        advance();
        List<Expr> keys = new ArrayList<>();
        do {
            keys.add(mergedKey());
        } while (match(Kind.COMMA) || matchWord("then"));
        return keys;
    }

    /** {@code k1 and k2 ...} in {@code orderedBy}. */
    private Expr mergedKey() {
        Token<Kind> start = peek();
        Expr key = orderKey();
        while (isWord(peek(), "and")) {
            advance();
            key = node(new Expr.Merge(key, orderKey()), start);
        }
        return key;
    }

    private Expr orderKey() {
        Expr key = expression(Expr.Op.NOT_PRECEDENCE);
        if (isWord(peek(), "or")) {
            throw error("EXPECTED_ORDER_KEY", "In orderedBy, ',' or 'then' and 'and' combine keys; parenthesise a key that uses 'or': (a or b)",
                    peek().span());
        }
        return key;
    }

    /**
     * {@code flow subject [source endpoint] [waypoints] [sink endpoint [param n | return]]}, with a source or a sink.
     */
    private QueryNode.Flow flow() {
        Token<Kind> start = expectWord("flow");
        Expr subject = unary();
        Optional<QueryNode.Endpoint> source = Optional.empty();
        Optional<QueryNode.Endpoint> sink = Optional.empty();
        Optional<Long> param = Optional.empty();
        boolean returns = false;
        if (isWord(peek(), "source")) {
            advance();
            source = Optional.of(endpoint());
        }
        Optional<QueryNode.Waypoints> through = startsWaypoint() ? Optional.of(waypoints()) : Optional.empty();
        if (isWord(peek(), "sink")) {
            advance();
            sink = Optional.of(endpoint());
            if (isWord(peek(), "return")) {
                advance();
                returns = true;
                if (isWord(peek(), "param")) {
                    throw error("RETURN_AND_PARAM", "A sink is its methods' parameters or their return, not both: drop 'return' or 'param'",
                            peek().span());
                }
            } else {
                param = param();
                if (param.isPresent() && isWord(peek(), "return")) {
                    throw error("RETURN_AND_PARAM", "A sink is its methods' parameters or their return, not both: drop 'return' or 'param'",
                            peek().span());
                }
            }
        } else if (source.isEmpty()) {
            throw error("EXPECTED_SOURCE_OR_SINK", "Expected 'source' or 'sink' after the flow's subject, found " + describe(peek()),
                    peek().span());
        } else if (isWord(peek(), "param")) {
            throw error("EXPECTED_SINK", "'param' pins a sink's parameter; write 'sink ...' before it", peek().span());
        } else if (isWord(peek(), "return")) {
            throw error("EXPECTED_SINK", "'return' makes a sink its methods' returns; write 'sink ...' before it", peek().span());
        }
        return node(new QueryNode.Flow(subject, source, through, sink, param, returns, assuming()), start);
    }

    /**
     * A flow's waypoints: {@code through e [as n]}, several one after another or joined by {@code and} (crossed in
     * order), alternatives joined by {@code or} (at least one crossed), {@code and} binding tighter, and parentheses
     * grouping.
     */
    private QueryNode.Waypoints waypoints() {
        Token<Kind> start = peek();
        List<QueryNode.Waypoints> alternatives = new ArrayList<>();
        alternatives.add(waypointsInOrder());
        while (isWord(peek(), "or")) {
            advance();
            alternatives.add(waypointsInOrder());
        }
        return alternatives.size() == 1 ? alternatives.getFirst() : node(QueryNode.Waypoints.anyOf(alternatives), start);
    }

    private QueryNode.Waypoints waypointsInOrder() {
        Token<Kind> start = peek();
        List<QueryNode.Waypoints> parts = new ArrayList<>();
        parts.add(waypoint());
        while (isWord(peek(), "and") || startsWaypoint()) {
            if (isWord(peek(), "and")) {
                advance();
            }
            parts.add(waypoint());
        }
        return parts.size() == 1 ? parts.getFirst() : node(QueryNode.Waypoints.inOrder(parts), start);
    }

    /** {@code through e [as n]}, or parenthesised waypoints. */
    private QueryNode.Waypoints waypoint() {
        Token<Kind> start = peek();
        if (start.is(Kind.LPAREN) && startsWaypoint()) {
            advance();
            QueryNode.Waypoints group = waypoints();
            expect(Kind.RPAREN, "to close the waypoints");
            return group;
        }
        if (!isWord(start, "through")) {
            throw error("EXPECTED_WAYPOINT", "Expected a waypoint ('through ...') after 'and' or 'or', found " + describe(start), start.span());
        }
        advance();
        QueryNode.Endpoint endpoint = endpoint();
        Optional<String> name = Optional.empty();
        if (isWord(peek(), "as")) {
            advance();
            name = Optional.of(name("a name for the waypoint's call"));
        }
        return node(new QueryNode.Waypoint(endpoint, name), start);
    }

    /** Whether waypoints start here: {@code through}, or parentheses opening on it. */
    private boolean startsWaypoint() {
        int ahead = 0;
        while (peek(ahead).is(Kind.LPAREN)) {
            ahead++;
        }
        return isWord(peek(ahead), "through");
    }

    /** A method reference, a definition call, or a parenthesised query. */
    private QueryNode.Endpoint endpoint() {
        Token<Kind> start = peek();
        if (match(Kind.LPAREN)) {
            QueryNode query = query();
            expect(Kind.RPAREN, "to close the subquery");
            return node(new QueryNode.Subquery(query), start);
        }
        if (!start.is(Kind.IDENT)) {
            throw error("EXPECTED_ENDPOINT", "Expected a method (A#x(..)), a definition call or a parenthesised query, found "
                    + describe(start), start.span());
        }
        if (peek(dottedLength()).is(Kind.LPAREN)) {
            String name = dottedName("a definition");
            return node(new QueryNode.Invoke(name, arguments()), start);
        }
        String type = dottedName("a type");
        if (!peek().is(Kind.HASH)) {
            throw error("EXPECTED_ENDPOINT", "An endpoint is a method: write " + type + "#name(..)", peek().span());
        }
        Expr member = member(type, start);
        if (member instanceof Expr.MethodRef method) {
            return method;
        }
        throw error("EXPECTED_ENDPOINT", "An endpoint is a method, not a field: write " + ((Expr.FieldRef) member).type() + "#"
                + ((Expr.FieldRef) member).name() + "(..)", spans.get(member));
    }

    private Optional<Long> param() {
        if (!isWord(peek(), "param")) {
            return Optional.empty();
        }
        advance();
        Token<Kind> index = peek();
        if (!index.is(Kind.INT)) {
            throw error("EXPECTED_INT", "Expected a parameter index after 'param', found " + describe(index), index.span());
        }
        advance();
        return Optional.of((Long) index.value());
    }

    private List<QueryNode.Binding> bindings() {
        List<QueryNode.Binding> bindings = new ArrayList<>();
        do {
            Token<Kind> start = peek();
            QueryNode.Source source = source();
            String name = name("a variable name for each row");
            bindings.add(node(new QueryNode.Binding(name, source), start));
        } while (match(Kind.COMMA));
        return bindings;
    }

    private QueryNode.Source source() {
        Token<Kind> start = peek();
        if (match(Kind.LPAREN)) {
            QueryNode query = query();
            expect(Kind.RPAREN, "to close the subquery");
            return node(new QueryNode.Subquery(query), start);
        }
        if (spreadAhead()) {
            // m.tags* t: a variable over the elements of a list. The source ends at the spread.
            if (postfix(primary(), start, true) instanceof Expr.Spread spread) {
                return spread;
            }
            throw error("EXPECTED_NAME", "Expected a variable name for each row, found " + describe(peek()), peek().span());
        }
        String name = name("a relation, a definition call, a parenthesised query or an attribute of a variable");
        if (peek().is(Kind.LPAREN)) {
            return node(new QueryNode.Invoke(name, arguments()), start);
        }
        if (!peek().is(Kind.DOT)) {
            return node(new QueryNode.Relation(name), start);
        }
        // m.annotation, b.class.annotation: the last name is the multi-valued attribute, read from what precedes it.
        Expr target = node(new Expr.Name(name), start);
        String attribute = null;
        while (match(Kind.DOT)) {
            if (attribute != null) {
                target = new Expr.Get(target, attribute);
                spans.put(target, start.span().to(tokens.get(position - 2).span())); // up to the attribute, before this dot
            }
            Token<Kind> part = peek();
            if (!part.is(Kind.IDENT)) {
                throw error("EXPECTED_ATTRIBUTE", "Expected an attribute name after '.', found " + describe(part), part.span());
            }
            attribute = advance().text();
        }
        if (peek().is(Kind.LPAREN)) {
            // web.handlers(x): a definition its domain qualifies.
            return node(new QueryNode.Invoke(dotted(target).orElseThrow() + "." + attribute, arguments()), start);
        }
        return node(new QueryNode.Navigate(target, attribute), start);
    }

    private Optional<Expr> where() {
        if (isWord(peek(), "where")) {
            advance();
            return Optional.of(expression());
        }
        return Optional.empty();
    }

    private List<QueryNode.Assume> assuming() {
        if (!isWord(peek(), "assuming")) {
            return List.of();
        }
        advance();
        return assumptionList();
    }

    /** {@code a(...), config closed}: one or more assumptions, separated by commas. */
    private List<QueryNode.Assume> assumptionList() {
        List<QueryNode.Assume> assumptions = new ArrayList<>();
        do {
            Token<Kind> start = peek();
            if (isWord(start, "config") && !peek(1).is(Kind.LPAREN)) {
                advance();
                if (!isWord(peek(), "closed")) {
                    throw error("EXPECTED_CLOSED", "Expected 'closed' after 'config', found " + describe(peek()), peek().span());
                }
                advance();
                assumptions.add(node(new QueryNode.ConfigClosed(), start));
            } else {
                String name = name("an assumption, such as profiles(\"prod\") or config closed");
                if (!peek().is(Kind.LPAREN)) {
                    throw error("EXPECTED_ASSUMPTION", "An assumption is a call, such as " + name + "(...), or 'config closed'", peek().span());
                }
                assumptions.add(node(new QueryNode.AssumeCall(name, arguments()), start));
            }
        } while (match(Kind.COMMA));
        return assumptions;
    }

    private List<Expr> arguments() {
        expect(Kind.LPAREN, "to open the argument list");
        List<Expr> args = new ArrayList<>();
        if (!peek().is(Kind.RPAREN)) {
            do {
                args.add(expression());
            } while (match(Kind.COMMA));
        }
        expect(Kind.RPAREN, "to close the argument list");
        return args;
    }

    // Expressions

    private Expr expression() {
        return expression(0);
    }

    /**
     * Pratt loop: operators binding at least as tightly as {@code minimum}; and/or associate left, comparisons not at
     * all. {@code in} and {@code *=} are comparisons, and {@code list *= value} builds the tree of {@code value in list}.
     */
    private Expr expression(int minimum) {
        Token<Kind> start = peek();
        Expr left = unary();
        boolean comparison = false;
        while (true) {
            if (peek().is(Kind.BANG)) {
                throw error("EXPECTED_CALL", "'!' isn't an operator: write 'not' to negate, or '!=' for inequality; '!' only marks a call (!f(x))",
                        peek().span());
            }
            Expr.Op op = infix(peek());
            if (op == null || op.precedence() < minimum) {
                return left;
            }
            if (op.isComparison() && comparison) {
                throw error("COMPARISONS_DONT_CHAIN", "Comparisons don't chain; use 'and' between them", peek().span());
            }
            Token<Kind> operator = advance();
            if ((op == Expr.Op.LT || op == Expr.Op.GT) && peek().is(Kind.ASSIGN) && peek().span().start() == operator.span().end()) {
                String negated = op == Expr.Op.LT ? ">" : "<";
                throw error("EXPECTED_EXPRESSION", "There is no " + op.text() + "= operator; write 'not a " + negated + " b' for a "
                        + op.text() + "= b", operator.span().to(peek().span()));
            }
            Expr right = expression(op.precedence() + 1);
            // list *= value is value in list: one tree, the value first.
            left = node(operator.is(Kind.STAR_EQ) ? new Expr.Binary(op, right, left) : new Expr.Binary(op, left, right), start);
            comparison = op.isComparison();
        }
    }

    private Expr unary() {
        Token<Kind> start = peek();
        if (isWord(start, "not")) {
            advance();
            return node(new Expr.Not(expression(Expr.Op.NOT_PRECEDENCE + 1)), start);
        }
        Expr expr = postfix(primary(), start, false);
        if (peek().is(Kind.HASH)) {
            Optional<String> type = dotted(expr);
            if (type.isEmpty()) {
                throw error("EXPECTED_TYPE_NAME", "A member reference needs a type name before '#'", peek().span());
            }
            expr = member(type.get(), start);
        }
        return expr;
    }

    /**
     * Whether the binding's source starting here is a spread: an expression up to a {@code *} that follows no dot
     * ({@code m.tags* t}, {@code s.*httpSecurity.patterns* p}, {@code f(x)* t}), before anything that ends the source.
     */
    private boolean spreadAhead() {
        int depth = 0;
        for (int at = 0; ; at++) {
            Token<Kind> token = peek(at);
            switch (token.kind()) {
                case EOF -> {
                    return false;
                }
                case LPAREN, LBRACKET -> depth++;
                case RPAREN, RBRACKET -> {
                    if (depth == 0) {
                        return false;
                    }
                    depth--;
                }
                case STAR -> {
                    if (depth == 0 && (at == 0 || !peek(at - 1).is(Kind.DOT))) {
                        return true;
                    }
                }
                case IDENT -> {
                    // Two names in a row (m.annotation a), or a name after a call (f(x) a): the source has ended.
                    if (depth == 0 && at > 0 && (peek(at - 1).is(Kind.IDENT) || peek(at - 1).is(Kind.RPAREN) || peek(at - 1).is(Kind.RBRACKET))) {
                        return false;
                    }
                }
                case DOT, AT, COLON, BANG -> {
                }
                default -> {
                    if (depth == 0) {
                        return false;
                    }
                }
            }
        }
    }

    /**
     * After a primary: attributes ({@code .name}, {@code .@X.name}, {@code .*g.name}), selections ({@code [0]}) and
     * spreads ({@code *}), left to right. With {@code toSpread}, for a binding's source, it stops after the first spread.
     */
    private Expr postfix(Expr expr, Token<Kind> start, boolean toSpread) {
        while (peek().is(Kind.DOT) || peek().is(Kind.LBRACKET) || peek().is(Kind.STAR)) {
            if (match(Kind.STAR)) {
                expr = node(new Expr.Spread(expr), start);
                if (toSpread) {
                    return expr;
                }
                continue;
            }
            if (peek().is(Kind.LBRACKET)) {
                expr = node(new Expr.Index(expr, selector()), start);
                continue;
            }
            advance();
            if (peek().is(Kind.AT)) {
                expr = qualified(expr, start);
                continue;
            }
            if (peek().is(Kind.STAR)) {
                expr = grammarQualified(expr, start);
                continue;
            }
            Token<Kind> attribute = peek();
            if (!attribute.is(Kind.IDENT)) {
                throw error("EXPECTED_ATTRIBUTE", "Expected an attribute name after '.', found " + describe(attribute), attribute.span());
            }
            advance();
            if (peek().is(Kind.LPAREN)) {
                Optional<String> qualifier = dotted(expr);
                if (qualifier.isEmpty()) {
                    throw attributeCall(expr, attribute.text());
                }
                // web.covers(p, q): a call its domain qualifies. Whether web is a domain or a variable (a.value(@X),
                // an attribute with arguments) is the type checker's to say.
                expr = node(new Expr.Call(qualifier.get() + "." + attribute.text(), arguments()), start);
                continue;
            }
            expr = node(new Expr.Get(expr, attribute.text()), start);
        }
        return expr;
    }

    /** {@code [0]}, {@code [0:2]}, {@code [1:]} or {@code [:2]}: a selection from a list. */
    private Expr.Selector selector() {
        Token<Kind> open = expect(Kind.LBRACKET, "to select from a list");
        Expr.Selector selector;
        Optional<Long> from = peek().is(Kind.INT) ? Optional.of((Long) advance().value()) : Optional.empty();
        if (match(Kind.COLON)) {
            Optional<Long> to = peek().is(Kind.INT) ? Optional.of((Long) advance().value()) : Optional.empty();
            selector = new Expr.Slice(from, to);
        } else if (from.isPresent()) {
            selector = new Expr.At(from.get());
        } else {
            throw error("EXPECTED_SELECTOR", "Expected an element [0] or a slice [0:2], found " + describe(peek()), peek().span());
        }
        expect(Kind.RBRACKET, "to close the selection");
        return node(selector, open);
    }

    /**
     * After {@code target.}: {@code @PreAuthorize.value}, the typed attribute {@code value} of the annotation
     * {@code @PreAuthorize}. After a fully qualified id, {@code :} marks where the attribute starts
     * ({@code @web.bind.annotation.RequestMapping:value}); after a simple or imported name, {@code .} and {@code :}
     * both do. Without a {@code :}, the first name is the annotation and the next its attribute: the type checker
     * reads a fully qualified id written with dots only ({@code @web.bind.annotation.RequestMapping.value}) at the
     * longest symbol id it knows.
     */
    private Expr qualified(Expr target, Token<Kind> start) {
        expect(Kind.AT, "before the attribute's annotation");
        int parts = 1;
        while (peek(2 * parts - 1).is(Kind.DOT) && peek(2 * parts).is(Kind.IDENT)) {
            parts++;
        }
        StringBuilder annotation = new StringBuilder(name("an annotation name"));
        if (peek(2 * parts - 2).is(Kind.COLON)) {
            for (int part = 1; part < parts; part++) {
                advance();
                annotation.append('.').append(advance().text());
            }
            expect(Kind.COLON, "between the annotation and its attribute");
        } else if (!match(Kind.DOT)) {
            throw error("EXPECTED_ATTRIBUTE", "After the annotation, name its attribute: " + Printer.print(target) + ".@" + annotation
                    + ".value, found " + describe(peek()), peek().span());
        }
        Token<Kind> attribute = peek();
        if (!attribute.is(Kind.IDENT)) {
            throw error("EXPECTED_ATTRIBUTE", "Expected the annotation's attribute, found " + describe(attribute), attribute.span());
        }
        advance();
        if (peek().is(Kind.LPAREN)) {
            throw attributeCall(target, attribute.text());
        }
        return node(new Expr.Qualified(target, annotation.toString(), attribute.text()), start);
    }

    /** After {@code target.}: {@code *httpSecurity.matcherKind}, an attribute the grammar {@code httpSecurity} declares. */
    private Expr grammarQualified(Expr target, Token<Kind> start) {
        expect(Kind.STAR, "before the grammar");
        String grammar = name("a grammar name");
        if (!match(Kind.DOT) && !match(Kind.COLON)) {
            throw error("EXPECTED_ATTRIBUTE", "After the grammar, name its attribute: " + Printer.print(target) + ".*" + grammar
                    + ".matcherKind, found " + describe(peek()), peek().span());
        }
        Token<Kind> attribute = peek();
        if (!attribute.is(Kind.IDENT)) {
            throw error("EXPECTED_ATTRIBUTE", "Expected the grammar's attribute, found " + describe(attribute), attribute.span());
        }
        advance();
        if (peek().is(Kind.LPAREN)) {
            throw attributeCall(target, attribute.text());
        }
        return node(new Expr.GrammarQualified(target, grammar, attribute.text()), start);
    }

    /**
     * {@code (} after an attribute's name: attributes take no arguments. A call-like spelling ({@code a.value(@X)} for
     * {@code a.@X.value}) is no exception: a plain syntax error, with no hint.
     */
    private SyntaxError attributeCall(Expr target, String attribute) {
        Token<Kind> paren = peek();
        return error("EXPECTED_ATTRIBUTE", "An attribute takes no arguments; " + attribute + "(...) after a dot is neither an attribute nor a "
                + "function call (write f(x) for one)", paren.span());
    }

    private Expr primary() {
        Token<Kind> token = peek();
        switch (token.kind()) {
            case STRING -> {
                advance();
                return node(new Expr.Str((String) token.value()), token);
            }
            case INT -> {
                advance();
                return node(new Expr.Int((Long) token.value()), token);
            }
            case AT -> {
                advance();
                StringBuilder name = new StringBuilder(name("an annotation name"));
                while (peek().is(Kind.DOT) && peek(1).is(Kind.IDENT)) {
                    advance();
                    name.append('.').append(advance().text());
                }
                return node(new Expr.AnnotationRef(name.toString()), token);
            }
            case LPAREN -> {
                advance();
                Expr inner = expression();
                expect(Kind.RPAREN, "to close the parenthesis");
                return inner;
            }
            case BANG -> {
                advance();
                if (!peek().is(Kind.IDENT) || !peek(dottedLength()).is(Kind.LPAREN)) {
                    throw error("EXPECTED_CALL", "'!' marks a call whose missing value is UNKNOWN, as in !f(x); for negation write 'not'", token.span());
                }
                Token<Kind> callStart = peek();
                String name = dottedName("a function");
                Expr.Call call = node(new Expr.Call(name, arguments()), callStart);
                return node(new Expr.OrUnknown(call), token);
            }
            case IDENT -> {
                if (isWord(token, "true") || isWord(token, "false")) {
                    advance();
                    return node(new Expr.Bool(isWord(token, "true")), token);
                }
                // exists(x), the built-in test for a value: the reserved word as a call, where no query starts.
                if (isWord(token, "exists") && peek(1).is(Kind.LPAREN)) {
                    advance();
                    return node(new Expr.Call(Builtins.Function.EXISTS.written(), arguments()), token);
                }
                String name = name("an expression");
                if (peek().is(Kind.LPAREN)) {
                    return node(new Expr.Call(name, arguments()), token);
                }
                return node(new Expr.Name(name), token);
            }
            default -> throw error("EXPECTED_EXPRESSION", "Expected an expression, found " + describe(token), token.span());
        }
    }

    /**
     * After a type name: {@code #name} is a field, and {@code #name(..)} or {@code #name(T, ...)} a method. Any word
     * may name the member, as after a dot.
     */
    private Expr member(String type, Token<Kind> start) {
        expect(Kind.HASH, "between a type and its member");
        Token<Kind> member = peek();
        if (!member.is(Kind.IDENT)) {
            throw error("EXPECTED_MEMBER", "Expected a field or method name after '#', found " + describe(member), member.span());
        }
        advance();
        if (!match(Kind.LPAREN)) {
            return node(new Expr.FieldRef(type, member.text()), start);
        }
        if (match(Kind.DOTDOT)) {
            expect(Kind.RPAREN, "after '..', which matches any parameters");
            return node(new Expr.MethodRef(type, member.text(), Optional.empty()), start);
        }
        List<String> params = new ArrayList<>();
        if (!peek().is(Kind.RPAREN)) {
            do {
                StringBuilder param = new StringBuilder(dottedName("a parameter type"));
                while (match(Kind.LBRACKET)) {
                    expect(Kind.RBRACKET, "after '[' in an array type");
                    param.append("[]");
                }
                params.add(param.toString());
            } while (match(Kind.COMMA));
        }
        expect(Kind.RPAREN, "to close the parameter types; write (..) for any parameters");
        return node(new Expr.MethodRef(type, member.text(), Optional.of(params)), start);
    }

    /** How many tokens the dotted name starting here takes ({@code a.b.c} is 5), so a caller can look past it. */
    private int dottedLength() {
        int length = 1;
        while (peek(length).is(Kind.DOT) && peek(length + 1).is(Kind.IDENT)) {
            length += 2;
        }
        return length;
    }

    /** {@code a.b.C}: names joined by dots, any word allowed after the first. */
    private String dottedName(String what) {
        StringBuilder name = new StringBuilder(name(what));
        while (peek().is(Kind.DOT) && peek(1).is(Kind.IDENT)) {
            advance();
            name.append('.').append(advance().text());
        }
        return name.toString();
    }

    /** The dotted text of a name and the attributes read from it ({@code com.acme.Audited}), if that is all it is. */
    private static Optional<String> dotted(Expr expr) {
        return switch (expr) {
            case Expr.Name name -> Optional.of(name.name());
            case Expr.Get get -> dotted(get.target()).map(target -> target + "." + get.attribute());
            default -> Optional.empty();
        };
    }

    private static Expr.Op infix(Token<Kind> token) {
        return switch (token.kind()) {
            case EQEQ -> Expr.Op.EQ;
            case NE -> Expr.Op.NE;
            case IDENTICAL -> Expr.Op.IDENTICAL;
            case NOT_IDENTICAL -> Expr.Op.NOT_IDENTICAL;
            case LT -> Expr.Op.LT;
            case GT -> Expr.Op.GT;
            case STAR_EQ -> Expr.Op.IN;
            case IDENT -> switch (token.text()) {
                case "or" -> Expr.Op.OR;
                case "and" -> Expr.Op.AND;
                case "has" -> Expr.Op.HAS;
                case "in" -> Expr.Op.IN;
                default -> null;
            };
            default -> null;
        };
    }

    // Tokens

    private Token<Kind> peek() {
        return peek(0);
    }

    private Token<Kind> peek(int ahead) {
        return tokens.get(Math.min(position + ahead, tokens.size() - 1));
    }

    private Token<Kind> previous() {
        return tokens.get(Math.max(0, position - 1));
    }

    private Token<Kind> advance() {
        Token<Kind> token = peek();
        if (!token.is(Kind.EOF)) {
            position++;
        }
        return token;
    }

    private boolean match(Kind kind) {
        if (peek().is(kind)) {
            advance();
            return true;
        }
        return false;
    }

    private boolean matchWord(String word) {
        if (isWord(peek(), word)) {
            advance();
            return true;
        }
        return false;
    }

    private Token<Kind> expect(Kind kind, String purpose) {
        Token<Kind> token = peek();
        if (!token.is(kind)) {
            throw error("EXPECTED_" + kind.name(), "Expected " + kind.description() + " " + purpose + ", found " + describe(token),
                    token.span());
        }
        return advance();
    }

    private Token<Kind> expectWord(String word) {
        Token<Kind> token = peek();
        if (!isWord(token, word)) {
            throw error("EXPECTED_" + word.toUpperCase(java.util.Locale.ROOT), "Expected '" + word + "', found " + describe(token),
                    token.span());
        }
        return advance();
    }

    /** A name that isn't a reserved word. */
    private String name(String what) {
        Token<Kind> token = peek();
        if (!token.is(Kind.IDENT)) {
            throw error("EXPECTED_NAME", "Expected " + what + ", found " + describe(token), token.span());
        }
        if (RESERVED.contains(token.text())) {
            throw error("RESERVED_WORD", "Expected " + what + ", found the reserved word '" + token.text() + "'", token.span());
        }
        return advance().text();
    }

    private SyntaxError error(String code, String message, Span span) {
        problems.error(code, message, span);
        return new SyntaxError();
    }

    /**
     * Skips to the next word that starts a statement, or to the end of the enclosing {@code with} block. It always
     * moves forward, skips bracketed text whole (a subquery's {@code from}, a block's statements), and doesn't stop
     * at the body of a broken definition ({@code = from ...}).
     */
    private void synchronize(int statementStart) {
        int parens = 0;
        int braces = 0;
        boolean first = position == statementStart;
        while (!peek().is(Kind.EOF)) {
            Token<Kind> token = peek();
            if (!first && parens == 0 && braces == 0) {
                if (token.is(Kind.RBRACE) && withDepth > 0) {
                    return;
                }
                if (token.is(Kind.IDENT) && STATEMENT_STARTS.contains(token.text()) && !(isWord(token, "flow") && previous().is(Kind.ASSIGN))) {
                    return;
                }
                if ((isWord(token, "from") || isWord(token, "exists")) && !previous().is(Kind.ASSIGN)) {
                    return;
                }
                if (isWord(token, "assumptions") && peek(1).is(Kind.IDENT) && peek(2).is(Kind.ASSIGN)) {
                    return;
                }
            }
            switch (token.kind()) {
                case LPAREN -> parens++;
                case RPAREN -> parens = Math.max(0, parens - 1);
                case LBRACE -> braces++;
                case RBRACE -> braces = Math.max(0, braces - 1);
                default -> {
                }
            }
            first = false;
            advance();
        }
    }

    private <T extends Node> T node(T node, Token<Kind> start) {
        spans.put(node, start.span().to(previous().span()));
        return node;
    }

    /** An identifier spelled {@code word}: keywords are names to the lexer. */
    private static boolean isWord(Token<Kind> token, String word) {
        return token.is(Kind.IDENT, word);
    }

    /** How a message refers to a token: {@code 'select'}, {@code string "x"}, {@code the end of the input}. */
    private static String describe(Token<Kind> token) {
        return switch (token.kind()) {
            case EOF -> token.kind().description();
            case STRING -> "string " + token.text();
            default -> "'" + token.text() + "'";
        };
    }
}
