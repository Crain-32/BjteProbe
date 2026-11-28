package dev.crain.bjteprobe.spring.beans;

import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.Builtins;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.Prim;

/**
 * A row of the {@code builtObject} relation: the class of the object a library method returns, where the method is
 * declared to return an interface, so the code index alone can't say. A version fact ({@link BuiltObjects}): a
 * {@code @Bean} method that returns such a call has that object class ({@code objectClass(b)}), and so a known answer
 * to whether it is {@code PriorityOrdered} or {@code Ordered}.
 *
 * @param owner       the class that declares the method, as calls name it
 * @param method      the method's name; it takes no arguments
 * @param objectClass the class of every object it returns
 * @param source      where it makes the object
 */
public record BuiltObject(TypeName owner, String method, TypeName objectClass, Location source) {
    public static final EntityType<BuiltObject> TYPE = EntityType.of("BuiltObject", BuiltObject.class,
            row -> row.owner().simpleName() + "#" + row.method() + "() makes " + row.objectClass().simpleName());
    public static final Attr<BuiltObject, TypeName> OWNER = TYPE.attr("owner", CodeTypes.TYPE, BuiltObject::owner);
    public static final Attr<BuiltObject, String> METHOD = TYPE.attr("method", Prim.STRING, BuiltObject::method);
    public static final Attr<BuiltObject, TypeName> OBJECT_CLASS = TYPE.attr("objectClass", CodeTypes.TYPE, BuiltObject::objectClass);
    public static final Attr<BuiltObject, Location> SOURCE = TYPE.attr("source", Builtins.LOCATION, BuiltObject::source);
}
