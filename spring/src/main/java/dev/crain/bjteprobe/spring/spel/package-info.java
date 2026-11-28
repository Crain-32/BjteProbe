/**
 * The Spring Expression Language, on the {@code query.syntax} toolkit: a lexer ({@link
 * dev.crain.bjteprobe.spring.spel.SpelLexer}), a parser for the full syntax ({@link
 * dev.crain.bjteprobe.spring.spel.SpelParser}) into a tree with spans ({@link
 * dev.crain.bjteprobe.spring.spel.SpelNode}), a printer whose output parses back to the same tree, templates
 * that mix {@code #{...}} with text ({@link dev.crain.bjteprobe.spring.spel.SpelTemplate}), and an evaluator for
 * the subset whose value doesn't depend on the running application ({@link
 * dev.crain.bjteprobe.spring.spel.SpelEvaluator}).
 *
 * <p><b>One grammar; what it accepts follows the scanned version</b>. The parser rejects what
 * Spring rejects and accepts what Spring accepts, including where Spring departs from the grammar it documents
 * ({@code 2^3 ++ 4} is {@code 2^3}; {@code a++^2} and {@code #lt} are errors; see {@link
 * dev.crain.bjteprobe.spring.spel.SpelParser}). Checked with {@code git grep}, {@code git show} and
 * {@code git log} of {@code Tokenizer}, {@code TokenKind}, {@code InternalSpelExpressionParser} and
 * {@code TemplateAwareExpressionParser} across spring-framework v5.3.39, v6.0.x, v6.1.x, v6.2.x and v7.0.9:
 * <ul>
 *   <li>The grammar changed once: 6.2.0 added the null-safe index {@code ?.[i]}, with {@code .[i]}
 *       (9f4d46fe33).</li>
 *   <li>Names take any Unicode letter from 6.1.0 (c8c8f5722b); ASCII letters only before.</li>
 *   <li>An unsupported character is a parse error from 6.1.15 (c98f314665), an {@code IllegalStateException}
 *       before: Spring fails either way.</li>
 *   <li>An expression may be at most 10,000 characters long from 5.3.27 and 6.0.8 (b73f5fcac2); 6.0.0 to 6.0.7
 *       have no limit.</li>
 *   <li>6.0.0 to 6.0.11 throw {@code IllegalStateException} instead of a parse error in a few places
 *       (6fed3a0d6b; v5.3.39's parser already has the change); Spring fails either way, so nothing models it.
 *       Templates are unchanged but for style.</li>
 * </ul>
 * Where acceptance differs, a fact strategy picks the rules, as {@code placeholderSyntax} does for placeholders: the
 * {@code spelSyntax} relation ({@link dev.crain.bjteprobe.spring.spel.SpelSyntax}, one row per version
 * context). Under an unknown Framework version each possible rule set is tried, and a value they disagree on is
 * UNKNOWN with each reading as evidence ({@link dev.crain.bjteprobe.spring.spel.SpelFacts}). Text read without a
 * scan uses the newest rules. Only outcomes are modelled, not Spring's parsing mechanics. Beyond Spring, nesting
 * deeper than 256 is reported rather than risk the stack.
 *
 * <p>What else varies by version is facts, not grammar: the methods Security's expression root offers, role
 * prefixes. Placeholders ({@code ${...}}) are a separate layer that Spring applies first ({@code spring.environment}).
 */
package dev.crain.bjteprobe.spring.spel;
