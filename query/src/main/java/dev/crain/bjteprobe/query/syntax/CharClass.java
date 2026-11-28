package dev.crain.bjteprobe.query.syntax;

/**
 * A set of characters, for a scanner's rules: what may start a name, what may continue it. {@link Cursor#END} is in
 * none of the sets built here, so a scanner stops at the end of the text.
 */
@FunctionalInterface
public interface CharClass {
    /** {@code 0} to {@code 9}, not every Unicode digit. */
    CharClass ASCII_DIGIT = c -> c >= '0' && c <= '9';
    /** Any Unicode letter, as {@link Character#isLetter(char)} says. */
    CharClass LETTER = Character::isLetter;
    /** As {@link Character#isWhitespace(char)} says. */
    CharClass WHITESPACE = Character::isWhitespace;

    boolean contains(char c);

    /** Exactly the characters of {@code chars}. */
    static CharClass anyOf(String chars) {
        return c -> c != Cursor.END && chars.indexOf(c) >= 0;
    }

    default CharClass or(CharClass other) {
        return c -> contains(c) || other.contains(c);
    }

    /** Every character this set doesn't hold, except {@link Cursor#END}. */
    default CharClass negate() {
        return c -> c != Cursor.END && !contains(c);
    }
}
