/**
 * spring.web: what Spring's request handling denotes, shared like {@code beans}: it uses no area, and every area
 * (security, for one) may read it. Registered under the domain {@code spring.web}.
 *
 * <ul>
 *   <li>{@link dev.crain.bjteprobe.spring.web.RequestPattern}: a request denotation, a union of (HTTP methods, path,
 *       dispatcher types) in a {@link dev.crain.bjteprobe.spring.web.PathDialect}, with holes where the text isn't
 *       known. The first dataflow {@code DomainValue}.</li>
 *   <li>{@code covers}, {@code overlaps} and {@code moreSpecific}
 *       ({@link dev.crain.bjteprobe.spring.web.WebFunctions}): pure, sound three-valued, keyed by the first literal
 *       segment ({@link dev.crain.bjteprobe.spring.web.RequestRelations}).</li>
 *   <li>How MVC and WebFlux match paths, by version: {@code mvcPathMatching} and {@code webfluxPathMatching}
 *       ({@link dev.crain.bjteprobe.spring.web.PathMatching}), the dialects handler facts stamp on their patterns.</li>
 * </ul>
 *
 * <p>Primitives only: a specific link ("the rule that decides this endpoint") is a text {@code def} over these, never a
 * relation here. Handlers, router functions and matcher denotations build on this package.
 */
package dev.crain.bjteprobe.spring.web;
