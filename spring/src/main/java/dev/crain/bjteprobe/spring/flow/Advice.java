package dev.crain.bjteprobe.spring.flow;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.EnumType;
import dev.crain.bjteprobe.query.schema.Prim;

/**
 * One piece of advice Spring's proxy runs around a call ({@code advice(c)}'s elements): its family, the annotation that
 * asks for it and that annotation's attributes as Spring reads them, the order its advisor sorts by, and the method it
 * was read on. It prints as the annotation with its attributes: {@code @Transactional REQUIRED},
 * {@code @Cacheable prices}, {@code @PreAuthorize hasRole('ADMIN')}, {@code @Async}.
 *
 * @param family     which advisor runs it
 * @param annotation the annotation's type, as Spring found it (a composed annotation's target, say)
 * @param attributes the attributes that say what it does, as text: a transaction's propagation (and {@code readOnly},
 *                   a non-default isolation), a cache annotation's names, a security expression or roles, an async
 *                   executor's name
 * @param order      the order its advisor sorts by (lower runs first, outside); {@code @Async}'s goes before every other
 *                   advisor on an existing proxy, whatever its order
 * @param method     the method it was read on: the target method, or a method it overrides
 * @param fails      whether the advisor fails every call here instead of running it: method security that finds more of
 *                   its annotations than it allows ({@code AnnotationConfigurationException})
 */
public record Advice(Family family, TypeName annotation, String attributes, long order, MethodRef method, boolean fails) {
    /** The advisors read: annotation-driven ones. {@code @Aspect} pointcuts are not read. */
    public enum Family {
        /** {@code @Transactional}, Spring's or JTA's: {@code BeanFactoryTransactionAttributeSourceAdvisor}. */
        TRANSACTION,
        /** The {@code @Cacheable} family: {@code BeanFactoryCacheOperationSourceAdvisor}. */
        CACHE,
        /** {@code @Async}: {@code AsyncAnnotationAdvisor}, added before the existing advisors. */
        ASYNC,
        /** Method security, {@code @EnableMethodSecurity}'s interceptors (5.6+): {@code @PreFilter}. */
        PRE_FILTER,
        /** {@code @PreAuthorize}. */
        PRE_AUTHORIZE,
        /** {@code @Secured}. */
        SECURED,
        /** {@code @RolesAllowed}, {@code @PermitAll}, {@code @DenyAll}. */
        JSR250,
        /** {@code @PostAuthorize}. */
        POST_AUTHORIZE,
        /** {@code @PostFilter}. */
        POST_FILTER,
        /** {@code @EnableGlobalMethodSecurity}'s one interceptor, whichever of its annotations it reads. */
        GLOBAL_METHOD_SECURITY
    }

    public static final EntityType<Advice> TYPE = EntityType.of("Advice", Advice.class, Advice::render);
    public static final Attr<Advice, Family> FAMILY = TYPE.attr("family", EnumType.of(Family.class), Advice::family);
    public static final Attr<Advice, TypeName> ANNOTATION = TYPE.attr("annotation", CodeTypes.TYPE, Advice::annotation);
    public static final Attr<Advice, String> ATTRIBUTES = TYPE.attr("attributes", Prim.STRING, Advice::attributes);
    public static final Attr<Advice, Long> ORDER = TYPE.attr("order", Prim.INT, Advice::order);
    public static final Attr<Advice, MethodRef> METHOD = TYPE.attr("method", CodeTypes.METHOD, Advice::method);
    public static final Attr<Advice, Tri> FAILS = TYPE.attr("fails", Prim.BOOL, advice -> Tri.of(advice.fails()));

    /** {@code @Transactional REQUIRED}: the annotation's simple name, then its attributes when it has any. */
    public String render() {
        return "@" + annotation.simpleName() + (attributes.isEmpty() ? "" : " " + attributes);
    }

    @Override
    public String toString() {
        return render();
    }
}
