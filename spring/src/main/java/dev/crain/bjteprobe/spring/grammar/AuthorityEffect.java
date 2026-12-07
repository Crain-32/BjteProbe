package dev.crain.bjteprobe.spring.grammar;

import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.dataflow.Site;
import dev.crain.bjteprobe.dataflow.Val;
import dev.crain.bjteprobe.dataflow.grammar.Effect;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * What a call on an object that decides authorities configures ({@link AuthorityGrammar}): a JWT converter's setter, a
 * role hierarchy's text, or a step of the hierarchy builder. Each effect says which object it configures
 * ({@link #object}), so the calls on one object, and a chain's {@code jwtAuthenticationConverter(..)} argument, are joined
 * by where the object was made.
 */
public sealed interface AuthorityEffect extends Effect {
    /**
     * Where the object the call configures was made: the {@code new} its receiver is, or the static factory that made it
     * ({@code fromHierarchy(..)}, {@code withDefaultRolePrefix()}), followed back through a builder's calls. Empty when the
     * code doesn't show it (a parameter, a field).
     */
    Optional<Site> object();

    /** One step of a role hierarchy, as Spring builds it: holding {@code higher} also grants {@code lower}. */
    record Implication(String higher, String lower) {
    }

    /**
     * The steps of a role hierarchy this call gives, as Spring builds them: none for a call that gives none; empty
     * (Optional) where the code doesn't fix them, a text that isn't a constant or a role passed in.
     */
    default Optional<List<Implication>> implications() {
        return Optional.of(List.of());
    }

    /**
     * A setter and its argument: {@code setAuthorityPrefix("ROLE_")}, {@code setJwtGrantedAuthoritiesConverter(c)}.
     *
     * @param valueType   the class the argument shows (constructed, a factory's result, a parameter's declared type)
     * @param valueObject where the argument was made, as {@link #object} says it for the object configured
     */
    record Set(String setter, Val value, Optional<TypeName> valueType, Optional<Site> valueObject, Optional<Site> object)
            implements AuthorityEffect {
        @Override
        public String render() {
            return Effect.format(kind(), setter, value);
        }
    }

    /**
     * A role hierarchy's text, {@code setHierarchy(text)} or {@code RoleHierarchyImpl.fromHierarchy(text)}: lines of
     * {@code A > B > C}, each role implying the next.
     */
    record Hierarchy(Val text, Optional<Site> object) implements AuthorityEffect {
        @Override
        public String render() {
            return Effect.format(kind(), text);
        }

        /**
         * As RoleHierarchyImpl.buildRolesReachableInOneStepMap reads the text in every release (5.7.11, 6.3.0, 7.2.0,
         * javap): split on "\n", each line trimmed and split on {@code \s+>\s+}, each role implying the next.
         */
        @Override
        public Optional<List<Implication>> implications() {
            String written = Readings.text(text);
            if (written == null) {
                return Optional.empty();
            }
            List<Implication> implications = new ArrayList<>();
            for (String line : written.split("\n")) {
                String[] roles = line.trim().split("\\s+>\\s+");
                for (int i = 0; i + 1 < roles.length; i++) {
                    implications.add(new Implication(roles[i], roles[i + 1]));
                }
            }
            return Optional.of(List.copyOf(implications));
        }
    }

    /**
     * The builder's role prefix: {@code withRolePrefix(prefix)}, or {@code withDefaultRolePrefix()} (no argument:
     * {@link AuthorityGrammar#DEFAULT_ROLE_PREFIX}).
     */
    record RolePrefix(Optional<Val> prefix, Optional<Site> object) implements AuthorityEffect {
        @Override
        public String render() {
            return Effect.format(kind(), prefix);
        }

        /**
         * The prefix the builder adds, {@code ROLE_} for {@code withDefaultRolePrefix()}; null when the code doesn't
         * fix it.
         */
        public String text() {
            return prefix.map(Readings::text).orElse(AuthorityGrammar.DEFAULT_ROLE_PREFIX);
        }
    }

    /** The builder's {@code role(role)}: the role the {@code implies(..)} after it gives more roles to. */
    record Role(Val role, Optional<Site> object) implements AuthorityEffect {
        @Override
        public String render() {
            return Effect.format(kind(), role);
        }
    }

    /**
     * {@code implies(roles...)}: the roles the {@code role(..)} before it implies, each with the builder's prefix, as
     * Builder.addHierarchy adds them (6.3.0, 7.2.0).
     *
     * @param role    the role given to {@code role(..)}, read from the value {@code implies} is called on
     * @param prefix  the builder's prefix, read from the factory that made it; empty when the code doesn't fix it
     */
    record Implies(Optional<Val> role, List<Val> implied, Optional<String> prefix, Optional<Site> object) implements AuthorityEffect {
        public Implies {
            implied = List.copyOf(implied);
        }

        @Override
        public String render() {
            return Effect.format(kind(), role, implied);
        }

        @Override
        public Optional<List<Implication>> implications() {
            String higher = Readings.text(role);
            List<String> lower = Readings.texts(implied);
            if (higher == null || lower == null || prefix.isEmpty()) {
                return Optional.empty();
            }
            return Optional.of(lower.stream().map(each -> new Implication(prefix.get() + higher, prefix.get() + each)).toList());
        }
    }
}
