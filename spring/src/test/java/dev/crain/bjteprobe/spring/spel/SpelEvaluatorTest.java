package dev.crain.bjteprobe.spring.spel;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.spring.spel.SpelEvaluator.Fails;
import dev.crain.bjteprobe.spring.spel.SpelEvaluator.Known;
import dev.crain.bjteprobe.spring.spel.SpelEvaluator.Outcome;
import dev.crain.bjteprobe.spring.spel.SpelEvaluator.Unknown;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SpelEvaluatorTest {
    /** {@code value:Type}, {@code unknown: why} or {@code fails: why}. */
    private static String eval(String expression) {
        SpelParser.Parsed parsed = SpelParser.parse("t", expression);
        assertThat(parsed.rendered()).as("problems in %s", expression).isEmpty();
        return render(SpelEvaluator.evaluate(parsed.root().orElseThrow()));
    }

    private static String render(Outcome outcome) {
        return switch (outcome) {
            case Known(Object value) -> value == null ? "null" : value + ":" + value.getClass().getSimpleName();
            case Unknown(String why, var at) -> "unknown: " + why;
            case Fails(String why, var at) -> "fails: " + why;
        };
    }

    @Test
    void literals() {
        assertThat(eval("42")).isEqualTo("42:Integer");
        assertThat(eval("42L")).isEqualTo("42:Long");
        assertThat(eval("0x2A")).isEqualTo("42:Integer");
        assertThat(eval("1.5")).isEqualTo("1.5:Double");
        assertThat(eval("1.5f")).isEqualTo("1.5:Float");
        assertThat(eval("'it''s'")).isEqualTo("it's:String");
        assertThat(eval("TRUE")).isEqualTo("true:Boolean");
        assertThat(eval("null")).isEqualTo("null");
        assertThat(eval("{1, 'a', {}}")).isEqualTo("[1, a, []]:UnmodifiableRandomAccessList");
        assertThat(SpelEvaluator.evaluate(SpelParser.parse("t", "{a: 1, 'b': {}}").root().orElseThrow()))
                .isEqualTo(new Known(Map.of("a", 1, "b", List.of())));
    }

    /** Numeric promotion as OpPlus, OpDivide, OperatorPower and their siblings do it. */
    @Test
    void arithmeticFollowsSpringsPromotion() {
        assertThat(eval("1 + 2 * 3")).isEqualTo("7:Integer");
        assertThat(eval("7 / 2")).isEqualTo("3:Integer");
        assertThat(eval("7 / 2.0")).isEqualTo("3.5:Double");
        assertThat(eval("7L % 4")).isEqualTo("3:Long");
        assertThat(eval("1.5f + 1")).isEqualTo("2.5:Float");
        assertThat(eval("-2 ^ 2")).isEqualTo("4:Integer");
        assertThat(eval("2 ^ 40")).isEqualTo("1099511627776:Long");
        assertThat(eval("2.0 ^ 2")).isEqualTo("4.0:Double");
        assertThat(eval("10 div 3 + 10 mod 3")).isEqualTo("4:Integer");
        assertThat(eval("1 / 0")).isEqualTo("fails: Division by zero");
        assertThat(eval("1.0 / 0")).isEqualTo("Infinity:Double");
        assertThat(eval("true + 1")).isEqualTo("fails: Spring has no + for the boolean true and the integer 1");
    }

    @Test
    void plusConcatenatesWhenEitherSideIsAString() {
        assertThat(eval("'a' + 1 + 2")).isEqualTo("a12:String");
        assertThat(eval("1 + 2 + 'a'")).isEqualTo("3a:String");
        assertThat(eval("'x' + null + true")).isEqualTo("xnulltrue:String");
        assertThat(eval("'list ' + {1, 2}")).isEqualTo("list 1,2:String");
    }

    /** Operator.equalityCheck and StandardTypeComparator. */
    @Test
    void comparisons() {
        assertThat(eval("1 == 1.0")).isEqualTo("true:Boolean");
        assertThat(eval("1 == 1L")).isEqualTo("true:Boolean");
        assertThat(eval("'1' == 1")).isEqualTo("false:Boolean");
        assertThat(eval("null == null")).isEqualTo("true:Boolean");
        assertThat(eval("null < 1")).isEqualTo("true:Boolean");
        assertThat(eval("'abc' lt 'abd'")).isEqualTo("true:Boolean");
        assertThat(eval("false < true")).isEqualTo("true:Boolean");
        assertThat(eval("'a' < 1")).isEqualTo("fails: Spring can't compare the string 'a' with the integer 1");
        assertThat(eval("5 between {1, 5}")).isEqualTo("true:Boolean");
        assertThat(eval("5 between {1}")).isEqualTo("fails: between needs a list of two values on its right");
    }

    /** Spring converts an operand to Boolean: StringToBooleanConverter takes true/on/yes/1 and false/off/no/0. */
    @Test
    void logicShortCircuitsAndConvertsStrings() {
        assertThat(eval("true and 'yes'")).isEqualTo("true:Boolean");
        assertThat(eval("'OFF' or !'0'")).isEqualTo("true:Boolean");
        assertThat(eval("not 'maybe'")).isEqualTo("fails: 'maybe' is not a boolean");
        assertThat(eval("not ''")).isEqualTo("fails: An empty string is not a boolean");
        assertThat(eval("false and 1 / 0 == 1")).isEqualTo("false:Boolean");
        // An unknown side gives way to a side that decides alone.
        assertThat(eval("@flags.on and false")).isEqualTo("false:Boolean");
        assertThat(eval("@flags.on or true")).isEqualTo("true:Boolean");
        assertThat(eval("@flags.on and true")).isEqualTo("unknown: @flags is a bean, which the running application has");
        assertThat(eval("@flags.on and 1 / 0 == 1")).isEqualTo("unknown: @flags is a bean, which the running application has");
    }

    @Test
    void ternaryAndElvis() {
        assertThat(eval("2 > 1 ? 'yes' : 'no'")).isEqualTo("yes:String");
        assertThat(eval("#flag ? 'same' : 'same'")).isEqualTo("same:String");
        assertThat(eval("#flag ? 'a' : 'b'")).isEqualTo("unknown: #flag is a variable the running application sets");
        assertThat(eval("null ?: 'fallback'")).isEqualTo("fallback:String");
        assertThat(eval("'' ?: 'fallback'")).isEqualTo("fallback:String");
        assertThat(eval("'set' ?: 'fallback'")).isEqualTo("set:String");
        assertThat(eval("?: 'x'")).isEqualTo("x:String");
    }

    @Test
    void pureStringMethods() {
        assertThat(eval("'prod'.equals('prod')")).isEqualTo("true:Boolean");
        assertThat(eval("'PROD'.equalsIgnoreCase('prod') and !''.isEmpty() == false")).isEqualTo("true:Boolean");
        assertThat(eval("' a '.trim().length()")).isEqualTo("1:Integer");
        assertThat(eval("'https://x'.startsWith('https') and 'a.b'.contains('.') and 'x.yml'.endsWith('.yml')")).isEqualTo("true:Boolean");
        assertThat(eval("'abc'.substring(1)")).isEqualTo("unknown: substring(...) on the string 'abc' isn't evaluated");
        assertThat(eval("null?.length()")).isEqualTo("null");
        assertThat(eval("null.length()")).isEqualTo("fails: Spring can't call length(...) on null");
    }

    /** What only the running application knows is UNKNOWN, with the reason. */
    @Test
    void whatTheApplicationDecidesIsUnknown() {
        assertThat(eval("@clock.millis()")).isEqualTo("unknown: @clock is a bean, which the running application has");
        assertThat(eval("&factory")).isEqualTo("unknown: &factory is a bean, which the running application has");
        assertThat(eval("systemProperties['user.region'] ?: 'eu'"))
                .isEqualTo("unknown: systemProperties is a bean or a property of the evaluation context, which the running application has");
        assertThat(eval("T(java.lang.Math).max(1, 2)")).isEqualTo("unknown: T(java.lang.Math) reaches into a class, which isn't evaluated");
        assertThat(eval("new java.util.Date()")).isEqualTo("unknown: new java.util.Date(...) isn't evaluated");
        assertThat(eval("#root")).isEqualTo("unknown: #root is a variable the running application sets");
        assertThat(eval("{1, 2}[0]")).isEqualTo("unknown: Indexing isn't evaluated");
        assertThat(eval("'a' matches '[a-z]'")).isEqualTo("unknown: matches (a regular expression) isn't evaluated");
        assertThat(eval("hasRole('ADMIN')")).isEqualTo("unknown: hasRole(...) is a method of the evaluation context, which the running application has");
    }

    @Test
    void templatesConcatenateUnlessTheyAreOneExpression() {
        assertThat(render(SpelEvaluator.evaluate(SpelTemplate.parse("t", "#{1 + 2}")))).isEqualTo("3:Integer");
        assertThat(render(SpelEvaluator.evaluate(SpelTemplate.parse("t", "n=#{1 + 2}#{null}!")))).isEqualTo("n=3!:String");
        assertThat(render(SpelEvaluator.evaluate(SpelTemplate.parse("t", "plain")))).isEqualTo("plain:String");
        assertThat(render(SpelEvaluator.evaluate(SpelTemplate.parse("t", "")))).isEqualTo(":String");
    }
}
