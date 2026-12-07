package dev.crain.bjteprobe.spring.spel;

import dev.crain.bjteprobe.core.Assumption;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.FactAccess;
import dev.crain.bjteprobe.query.schema.Prim;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * A row of the {@code spelSyntax} relation: what Framework's SpEL parser accepts where versions differ. The grammar
 * is otherwise the same from v5.3.39 to v7.0.9 ({@link SpelParser}); these rules are outcomes, checked with
 * {@code git grep} and {@code git log} of {@code Tokenizer} and {@code InternalSpelExpressionParser} across the
 * tags of spring-framework:
 *
 * <ul>
 *   <li><b>Letters in names.</b> Up to 6.0.x, {@code Tokenizer.isAlphabetic} is ASCII {@code A-Z a-z} only, so
 *       {@code größe} is an unsupported character; from 6.1.0 it is {@code Character.isLetter} (c8c8f5722b).</li>
 *   <li><b>Indexing after a dot.</b> {@code list.[0]} and {@code list?.[0]} parse from 6.2.0, where
 *       {@code eatDottedNode} gained {@code maybeEatIndexer} (9f4d46fe33); before, they are "unexpected data after
 *       '.'".</li>
 *   <li><b>An unsupported character</b> ({@code a ~ b}) fails in every version, but up to 6.1.14 the tokenizer throws
 *       an {@code IllegalStateException}; from 6.1.15 it is a {@code SpelParseException} (c98f314665). That changes
 *       how Spring fails, not whether, so it only changes what the problem says.</li>
 *   <li><b>Expression length.</b> From 5.3.27 and 6.0.8 ({@code checkExpressionLength}, b73f5fcac2) an expression
 *       longer than 10,000 characters is rejected; 6.0.0 to 6.0.7 and 5.3 before 5.3.27 have no limit. From 6.1
 *       the JVM property {@code spring.context.expression.maxLength} can raise it for {@code @Value}; like any
 *       runtime override, nothing here reads it.</li>
 * </ul>
 *
 * <p>Not modelled: up to 6.1.13 the textual operators are found with the JVM's default locale
 * ({@code toUpperCase()}, fixed by 11d4272ff4), so a Turkish locale reads {@code div} as a name.
 *
 * @param names                which letters a name may use
 * @param dottedIndex          whether {@code .[i]} and {@code ?.[i]} parse
 * @param unsupportedCharacter how Spring fails on a character the tokenizer doesn't know
 * @param maxLength            the longest expression Spring parses, or 0 for no limit
 */
public record SpelSyntax(Names names, boolean dottedIndex, Failure unsupportedCharacter, int maxLength) {
    /** Which letters a name may use. */
    public enum Names {
        /** {@code A-Z a-z}, {@code _}, {@code $} and digits: Framework up to 6.0.x. */
        ASCII,
        /** Any {@link Character#isLetter} letter as well: Framework 6.1 and later. */
        UNICODE
    }

    /** The exception Spring's tokenizer throws on a character it doesn't know. */
    public enum Failure {
        /** Up to Framework 6.1.14. */
        ILLEGAL_STATE_EXCEPTION,
        /** From Framework 6.1.15. */
        PARSE_EXCEPTION
    }

    /** Spring's default limit ({@code SpelParserConfiguration.DEFAULT_MAX_EXPRESSION_LENGTH}). */
    public static final int MAX_LENGTH = 10_000;

    /** Framework 5.3 before 5.3.27, and 6.0.0 to 6.0.7. */
    public static final SpelSyntax NO_LENGTH_LIMIT = new SpelSyntax(Names.ASCII, false, Failure.ILLEGAL_STATE_EXCEPTION, 0);
    /** Framework 5.3.27 to 5.3.x, and 6.0.8 to 6.0.x. */
    public static final SpelSyntax LENGTH_LIMIT = new SpelSyntax(Names.ASCII, false, Failure.ILLEGAL_STATE_EXCEPTION, MAX_LENGTH);
    /** Framework 6.1.0 to 6.1.14. */
    public static final SpelSyntax UNICODE_NAMES = new SpelSyntax(Names.UNICODE, false, Failure.ILLEGAL_STATE_EXCEPTION, MAX_LENGTH);
    /** Framework 6.1.15 to 6.1.x. */
    public static final SpelSyntax PARSE_EXCEPTIONS = new SpelSyntax(Names.UNICODE, false, Failure.PARSE_EXCEPTION, MAX_LENGTH);
    /** Framework 6.2 and later. */
    public static final SpelSyntax DOTTED_INDEX = new SpelSyntax(Names.UNICODE, true, Failure.PARSE_EXCEPTION, MAX_LENGTH);
    /** The newest rules, for text read without a scan. */
    public static final SpelSyntax LATEST = DOTTED_INDEX;

    public static final EntityType<SpelSyntax> TYPE = EntityType.of("SpelSyntax", SpelSyntax.class, SpelSyntax::render);
    public static final Attr<SpelSyntax, String> NAMES = TYPE.attr("names", Prim.STRING, syntax -> syntax.names().name());
    public static final Attr<SpelSyntax, Tri> DOTTED_INDEX_ATTR = TYPE.attr("dottedIndex", Prim.BOOL, syntax -> Tri.of(syntax.dottedIndex()));
    public static final Attr<SpelSyntax, String> UNSUPPORTED_CHARACTER = TYPE.attr("unsupportedCharacter", Prim.STRING,
            syntax -> syntax.unsupportedCharacter().name());
    public static final Attr<SpelSyntax, Long> MAX_LENGTH_ATTR = TYPE.attr("maxLength", Prim.INT, syntax -> (long) syntax.maxLength());

    private static final Object READINGS = new Object();

    /** One way Spring may parse SpEL here, and what it requires of the platform (empty when the version decides). */
    public record Reading(SpelSyntax syntax, String requires) {
    }

    /**
     * The ways the scanned Framework may parse SpEL: the one its version decides, or, when the version is unknown,
     * each that the version context allows, with what each requires. The newest rules when none applies.
     */
    public static List<Reading> readings(FactAccess facts) {
        return facts.memo(READINGS, () -> {
            List<Fact<SpelSyntax>> possible = facts.rows(SpelFacts.SPEL_SYNTAX).stream().filter(row -> row.truth() != Tri.FALSE).toList();
            Optional<Fact<SpelSyntax>> decided = possible.stream().filter(row -> row.truth() == Tri.TRUE).findFirst();
            if (decided.isPresent()) {
                return List.of(new Reading(decided.get().value(), ""));
            }
            if (possible.isEmpty()) {
                return List.of(new Reading(LATEST, ""));
            }
            // Versions that share rules are one reading.
            Map<SpelSyntax, List<String>> requires = new LinkedHashMap<>();
            for (Fact<SpelSyntax> row : possible) {
                requires.computeIfAbsent(row.value(), ignored -> new ArrayList<>())
                        .add(row.assumptions().stream().map(Assumption::render).collect(Collectors.joining(" and ")));
            }
            List<Reading> readings = new ArrayList<>();
            requires.forEach((syntax, each) -> readings.add(new Reading(syntax, String.join(" or ", each))));
            return List.copyOf(readings);
        });
    }

    /** Whether {@code c} may start a name under these rules. */
    public boolean nameStart(char c) {
        return c == '_' || c == '$' || (names == Names.UNICODE ? Character.isLetter(c) : (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z'));
    }

    private String render() {
        return names + " names, " + (dottedIndex ? "" : "no ") + "dotted index, unsupported character " + unsupportedCharacter
                + ", " + (maxLength == 0 ? "no length limit" : "at most " + maxLength + " characters");
    }
}
