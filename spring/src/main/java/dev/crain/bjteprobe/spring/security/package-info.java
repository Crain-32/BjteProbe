/**
 * The security area, registered under the domain {@code spring.security}: what Security and Boot decide by
 * default, by version, as fact strategies with their evidence ({@link
 * dev.crain.bjteprobe.spring.security.SecurityDefaults}): which matcher {@code requestMatchers(String...)} builds,
 * which dispatches {@code authorizeHttpRequests} authorizes, the method-security switches, the role prefix, templated
 * meta-annotations, and Boot's default chain; which configuration {@code @EnableReactiveMethodSecurity} imports by
 * default ({@link dev.crain.bjteprobe.spring.security.ReactiveSecurityDefaults}); and where authorities come from
 * by default ({@link dev.crain.bjteprobe.spring.security.AuthorityDefaults}): a JWT converter's defaults and
 * Boot's resource-server properties. They are ingredients: a normalised rule, or the rule a method meets, is a query
 * definition, not code here.
 *
 * <p>Roles ({@link dev.crain.bjteprobe.spring.security.Role}) are ordered by the application's role hierarchies,
 * read from the {@code authority} grammar's steps: a partial order, so {@code <} on two roles no path of edges joins
 * is UNKNOWN.
 *
 * <p>The servlet and reactive DSLs' effects are the {@code httpSecurity} and {@code serverHttpSecurity} grammars', the
 * JWT converters' and role hierarchies' the {@code authority} grammar's ({@code spring.grammar}, as typed attributes on
 * {@code trace}), and the method-security annotations' typed attributes are the vocabulary's
 * ({@code spring.annotations}): both are shared packages, below every area.
 *
 * <p>An area is a package with rules about which areas it may use (docs/architecture.md): the planned lineage area may
 * use the planned outbound one, and nothing else crosses (endpoint facts are {@code spring.web}'s). Each registers its names under its own domain,
 * {@code spring.<area>}. The shared packages ({@code beans}, {@code grammar}, {@code vocabulary}, {@code web}, ...) use
 * no area; only {@code SpringSchema} registers them. The grammar is shared (one {@code trace} relation for every
 * grammar), so the security grammar lives there, not here. {@code AreaDependencyTest} enforces the rules.
 */
package dev.crain.bjteprobe.spring.security;
