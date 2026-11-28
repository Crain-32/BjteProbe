package dev.crain.bjteprobe.spring.grammar;

/** Where a value is in the authority grammar ({@link AuthorityGrammar}): which object that decides authorities it is. */
public enum AuthorityState {
    /** A JwtGrantedAuthoritiesConverter: which claim holds the authorities, their prefix, the delimiter. */
    GRANTED_AUTHORITIES,
    /** A JwtAuthenticationConverter: which authorities converter it uses, the principal claim. */
    JWT_CONVERTER,
    /** A RoleHierarchyImpl: its hierarchy text. */
    HIERARCHY,
    /** RoleHierarchyImpl's builder (6.3 on): its role prefix, and the roles given so far. */
    HIERARCHY_BUILDER,
    /** After the builder's role(..): waiting for implies(..). */
    IMPLIED_ROLES
}
