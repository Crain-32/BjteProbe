package dev.crain.bjteprobe.spring.beans;

import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.Builtins;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.Prim;

/**
 * A row of the {@code beanNameCheck} relation: a check the scan's Framework runs on a bean's name when it registers the
 * definition, failing which the application doesn't start. A version fact.
 *
 * @param check     {@code EMPTY_NAME}: a {@code @Bean} whose first name is empty ({@code @Bean("")}) is refused;
 *                  {@code CGLIB_SEPARATOR_NAME}: a component's default name is cut at {@code $$} (taken for a CGLIB
 *                  class name), so it may be another component's, which the scanner refuses
 * @param exception what Spring throws
 * @param failure   its message
 * @param source    where Spring checks it
 */
public record BeanNameCheck(String check, TypeName exception, String failure, Location source) {
    public static final String EMPTY_NAME = "EMPTY_NAME";
    public static final String CGLIB_SEPARATOR_NAME = "CGLIB_SEPARATOR_NAME";

    public static final EntityType<BeanNameCheck> TYPE = EntityType.of("BeanNameCheck", BeanNameCheck.class,
            row -> row.check() + " (" + row.exception().simpleName() + ")");
    public static final Attr<BeanNameCheck, String> CHECK = TYPE.attr("check", Prim.STRING, BeanNameCheck::check);
    public static final Attr<BeanNameCheck, TypeName> EXCEPTION = TYPE.attr("exception", CodeTypes.TYPE, BeanNameCheck::exception);
    public static final Attr<BeanNameCheck, String> FAILURE = TYPE.attr("failure", Prim.STRING, BeanNameCheck::failure);
    public static final Attr<BeanNameCheck, Location> SOURCE = TYPE.attr("source", Builtins.LOCATION, BeanNameCheck::source);
}
