package dev.crain.bjteprobe.spring.environment;

import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.Prim;
import java.util.Optional;

/**
 * A row of the {@code placeholderSyntax} relation: the rules for {@code ${...}} placeholders that differ between
 * Framework versions. Framework 6.2 replaced {@code PropertyPlaceholderHelper}'s parsing with
 * {@code PlaceholderParser}, and two rules changed with it (checked with {@code git grep} across the tags of
 * spring-framework):
 *
 * <ul>
 *   <li><b>An unclosed <code>${</code>.</b> Up to 6.1, {@code PropertyPlaceholderHelper.parseStringValue} stops at the
 *       first <code>${</code> whose {@code findPlaceholderEndIndex} is -1, so the rest of the text is kept as written,
 *       later placeholders included (v5.3.39, v6.0.23 and v6.1.21 have the same file). From 6.2,
 *       {@code PlaceholderParser.parse} keeps only the <code>${</code> as text and reads on ("Not a valid placeholder,
 *       consume the prefix and continue", v6.2.0 to v7.0.9).</li>
 *   <li><b>Escaping.</b> 6.2 added an escape character, {@code \} by default
 *       ({@code SystemPropertyUtils.ESCAPE_CHARACTER}, which v6.1.21 doesn't have): {@code \${a}} is the text
 *       {@code ${a}}, and {@code \:} in a key is a colon rather than the separator. Framework's own resolvers use
 *       it ({@code AbstractPropertyResolver}), and so does Boot's binder: Boot 3.5.16's and 4.2.0's
 *       {@code PropertySourcesPlaceholdersResolver} pass {@code SystemPropertyUtils.ESCAPE_CHARACTER}, while
 *       2.7.18's uses the four-argument constructor, which has no escape (javap against the fixture jars). Since
 *       6.2.7 the JVM property {@code spring.placeholder.escapeCharacter.default} can change or disable the
 *       default; nothing here reads it.</li>
 * </ul>
 *
 * <p>Every supported version agrees on the rest, which {@link Placeholders} follows with no strategy: a bare
 * <code>{</code> counts towards the closing brace ({@code simplePrefix} in both classes), the first {@code :} outside
 * nested placeholders separates the default, and a circular reference is refused (v5.3.39's
 * {@code "Circular placeholder reference"} in {@code PropertyPlaceholderHelper}, v6.2.0 onwards in
 * {@code PlaceholderParser}).
 *
 * <p>Differences this does not model, all edge cases: up to 6.1 the whole text between <code>${</code> and
 * <code>}</code> is resolved before it is split, so a default is resolved even when the key is set, and a
 * {@code :} produced by resolving a nested key can become the separator; 6.2.0 alone didn't resolve a nested
 * placeholder's value recursively (fixed in 6.2.1, e618f922c2) or look up a key that contains the separator
 * (restored in 6.2.2, 5ce5647d09).
 *
 * @param unclosed what an unclosed <code>${</code> leaves as text
 * @param escape   the character that escapes <code>${</code> and the separator, if any
 */
public record PlaceholderSyntax(Unclosed unclosed, Optional<Character> escape) {
    /** What an unclosed <code>${</code> leaves as text. */
    public enum Unclosed {
        /** The rest of the text, as written: {@code PropertyPlaceholderHelper}, Framework 5.3 to 6.1. */
        REST_AS_TEXT,
        /** Only the <code>${</code>, then reading on: {@code PlaceholderParser}, Framework 6.2 and later. */
        PREFIX_AS_TEXT
    }

    /** Framework 5.3 to 6.1. */
    public static final PlaceholderSyntax PROPERTY_PLACEHOLDER_HELPER = new PlaceholderSyntax(Unclosed.REST_AS_TEXT, Optional.empty());
    /** Framework 6.2 and later. */
    public static final PlaceholderSyntax PLACEHOLDER_PARSER = new PlaceholderSyntax(Unclosed.PREFIX_AS_TEXT, Optional.of('\\'));
    /** The newest rules, for text read without a scan. */
    public static final PlaceholderSyntax LATEST = PLACEHOLDER_PARSER;

    public static final EntityType<PlaceholderSyntax> TYPE = EntityType.of("PlaceholderSyntax", PlaceholderSyntax.class,
            syntax -> syntax.unclosed() + syntax.escape().map(escape -> " escape " + escape).orElse(""));
    public static final Attr<PlaceholderSyntax, String> UNCLOSED = TYPE.attr("unclosed", Prim.STRING, syntax -> syntax.unclosed().name());
    public static final Attr<PlaceholderSyntax, String> ESCAPE = TYPE.attr("escape", Prim.STRING,
            syntax -> syntax.escape().map(String::valueOf).orElse(""));

    public boolean escapes(char c) {
        return escape.isPresent() && escape.get() == c;
    }
}
