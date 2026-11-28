package dev.crain.bjteprobe.spring.beans;

import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.PartialOrder;
import dev.crain.bjteprobe.query.schema.Prim;
import java.util.Optional;

/**
 * Where Spring registers a bean's definition, as far as the code says: {@code registered(b)}. A class's own
 * definition comes first (scanning or an import registers it), then the {@code @Bean} methods it declares, in the order
 * its class file has them, which is javac's source order and the order Spring reads them in
 * ({@code ConfigurationClassParser} reads {@code @Bean} methods through ASM for that reason), then those its
 * superclasses declare. Across classes the order is the order the classes were found in, which the scan doesn't know.
 *
 * <p>Spring sorts beans by their order with a stable sort, so registration order decides between beans of equal order.
 * {@code orderedBy priorityOrdered(b) then order(b), registered(b)} lists beans of equal order by where they are
 * registered, class by class, and a row tied with one of another class is UNKNOWN ({@link PartialOrder}).
 *
 * @param declaredBy the class that defines it: itself, or the configuration declaring the {@code @Bean} method
 * @param position   -1 for a class's own definition; else the {@code @Bean} method's place among the methods of
 *                   {@code declaredBy} and then of its superclasses
 * @param method     the {@code @Bean} method's name; empty for a class's own definition
 */
public record BeanRegistration(TypeName declaredBy, int position, String method) {
    /**
     * Listed class by class (by name), then in the order each class registers its beans; undetermined between classes:
     * ties are detected as different declaring classes.
     */
    public static final EntityType<BeanRegistration> TYPE = EntityType.of("BeanRegistration", BeanRegistration.class, BeanRegistration::render)
            .ordered(new PartialOrder<>() {
                @Override
                public int compare(BeanRegistration left, BeanRegistration right) {
                    int classes = left.declaredBy().compareTo(right.declaredBy());
                    return classes != 0 ? classes : Integer.compare(left.position(), right.position());
                }

                @Override
                public Optional<String> undetermined(BeanRegistration left, BeanRegistration right) {
                    return left.declaredBy().equals(right.declaredBy()) ? Optional.empty()
                            : Optional.of(left.render() + " and " + right.render() + " are registered by different classes, so Spring's "
                                    + "registration order, which the scan doesn't know, decides between their equal orders");
                }
            });
    public static final Attr<BeanRegistration, TypeName> DECLARED_BY = TYPE.attr("declaredBy", CodeTypes.TYPE, BeanRegistration::declaredBy);
    public static final Attr<BeanRegistration, Long> POSITION = TYPE.attr("position", Prim.INT, registration -> (long) registration.position());

    /** {@code fixture.order.OrderConfig#lambdaTask}, or the class alone for its own definition. */
    public String render() {
        return declaredBy.binaryName() + (method.isEmpty() ? "" : "#" + method);
    }
}
