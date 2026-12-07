package dev.crain.bjteprobe.codequery;

import dev.crain.bjteprobe.code.calls.CallSite;
import dev.crain.bjteprobe.code.calls.FieldAccess;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.FieldInfo;
import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.ParamInfo;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.input.Origin;
import dev.crain.bjteprobe.code.ir.FieldRef;
import dev.crain.bjteprobe.core.Completeness;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.Builtins;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.EnumType;
import dev.crain.bjteprobe.query.schema.FactAccess;
import dev.crain.bjteprobe.query.schema.MemberRef;
import dev.crain.bjteprobe.query.schema.MultiAttr;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.schema.Rows;
import java.lang.reflect.AccessFlag;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Code entities as query values: a class ({@code Type}), a method ({@code Method}), a field ({@code Field}), a
 * method's parameter ({@code Parameter}), a call in a method's code ({@code CallSite}) and a field read or written
 * there ({@code FieldAccess}). Each is a name or a place, so values from different relations join by equality
 * ({@code b.class == t}); what the class file says about it ({@code t.kind}, {@code m.static}) is looked up in the scan
 * when read, and what a method's code does ({@code m.calls}, {@code f.reads}) is read from its lifted code only when
 * a query asks ({@link CodeUses}).
 */
public final class CodeTypes {
    /**
     * A class in the scan, by binary name. As the type a declaration has ({@code p.type}, {@code m.returnType}), it
     * may also be a primitive, by its keyword ({@code int}, {@code void}), or an array, as Java writes it
     * ({@code java.lang.String[]}): neither is a class the scan reads ({@link #isClass}).
     */
    public static final EntityType<TypeName> TYPE = EntityType.of("Type", TypeName.class, TypeName::binaryName);
    public static final Attr<TypeName, String> NAME = TYPE.attr("name", Prim.STRING, TypeName::binaryName);
    public static final Attr<TypeName, String> SIMPLE_NAME = TYPE.attr("simpleName", Prim.STRING, TypeName::simpleName);
    public static final Attr<TypeName, String> PACKAGE = TYPE.attr("package", Prim.STRING, TypeName::packageName);
    /**
     * {@code CLASS}, {@code INTERFACE}, {@code ENUM}, {@code RECORD} or {@code ANNOTATION}; {@code MISSING} when the scan
     * can't read it; {@code PRIMITIVE} or {@code ARRAY} for a declared type that is no class.
     */
    public static final Attr<TypeName, String> KIND = TYPE.lookup("kind", Prim.STRING,
            (type, facts) -> !isClass(type) ? (isArray(type) ? "ARRAY" : "PRIMITIVE")
                    : info(type, facts).map(info -> info.kind().name()).orElse("MISSING"));
    /** {@code APPLICATION}, {@code LIBRARY}, {@code JDK} or {@code MISSING}; a primitive's is {@code JDK}, an array's its element class's. */
    public static final Attr<TypeName, String> ORIGIN = TYPE.lookup("origin", Prim.STRING,
            (type, facts) -> isPrimitive(type) ? Origin.JDK.name()
                    : index(facts).map(index -> index.origin(element(type))).orElse(Origin.MISSING).name());
    /**
     * The source it is read from: a jar's file name where the jar was given on its own ({@code acme-web-6.2.1.jar}),
     * its path inside the archive where it is nested in one ({@code BOOT-INF/lib/acme-web-6.2.1.jar}), or the
     * application's classes; empty for the JDK and a primitive. An array's is its element class's.
     */
    public static final Attr<TypeName, String> MODULE = TYPE.lookup("module", Prim.STRING,
            (type, facts) -> isPrimitive(type) ? ""
                    : info(element(type), facts).filter(info -> info.origin() != Origin.JDK).map(TypeInfo::source).orElse(""));
    /**
     * {@code t.visibility}: {@code PUBLIC}, {@code PROTECTED}, {@code PACKAGE} or {@code PRIVATE}, as its source
     * declared it: a nested class's from its {@code InnerClasses} entry ({@link TypeInfo#declaredFlags()}). A primitive
     * is {@code PUBLIC} and an array its element class's, as {@link Class#getModifiers()} says. No value (UNKNOWN) when
     * the class can't be read.
     */
    public static final Attr<TypeName, Visibility> TYPE_VISIBILITY = TYPE.lookup("visibility",
            EnumType.of(Visibility.class), (type, facts) -> typeVisibility(type, facts).orElse(null));
    /** Declared {@code public}; as {@link #TYPE_VISIBILITY} says, so UNKNOWN when the class can't be read. */
    public static final Attr<TypeName, Tri> TYPE_PUBLIC = typeVisibility("public", Visibility.PUBLIC);
    /** Declared {@code protected}: a member class only. */
    public static final Attr<TypeName, Tri> TYPE_PROTECTED = typeVisibility("protected", Visibility.PROTECTED);
    /** Declared {@code private}: a member class only. */
    public static final Attr<TypeName, Tri> TYPE_PRIVATE = typeVisibility("private", Visibility.PRIVATE);
    /**
     * Static: a nested class declared {@code static}, or implicitly so (a member interface, enum or record). FALSE for
     * a top-level class, an inner class, a primitive and an array. As every type modifier, read from the
     * {@code InnerClasses} entry for a nested class, and UNKNOWN when the class can't be read.
     */
    public static final Attr<TypeName, Tri> TYPE_STATIC = typeModifier("static", Tri.FALSE,
            info -> info.declaredFlags().contains(AccessFlag.STATIC));
    /**
     * Declared {@code final}, or implicitly so: a record, an enum none of whose constants has a body. A primitive and
     * an array are, as {@link Class#getModifiers()} says.
     */
    public static final Attr<TypeName, Tri> TYPE_FINAL = typeModifier("final", Tri.TRUE,
            info -> info.declaredFlags().contains(AccessFlag.FINAL));
    /**
     * Declared {@code abstract}, or implicitly so: an interface or annotation type, an enum with an abstract method. A
     * primitive and an array are, as {@link Class#getModifiers()} says.
     */
    public static final Attr<TypeName, Tri> TYPE_ABSTRACT = typeModifier("abstract", Tri.TRUE,
            info -> info.declaredFlags().contains(AccessFlag.ABSTRACT));
    /** Written by the compiler, not declared in source (a switch map class, for one). */
    public static final Attr<TypeName, Tri> TYPE_SYNTHETIC = typeModifier("synthetic", Tri.FALSE,
            info -> info.is(AccessFlag.SYNTHETIC) || info.declaredFlags().contains(AccessFlag.SYNTHETIC));
    /** Declared {@code sealed}: its class file names the subclasses it permits (Java 17 and later). */
    public static final Attr<TypeName, Tri> TYPE_SEALED = typeModifier("sealed", Tri.FALSE,
            info -> !info.permittedSubclasses().isEmpty());
    /**
     * {@code t.supertype}: every supertype of a class, classes and interfaces, transitively, without the class itself
     * ({@code from type t, t.supertype s, s.annotation a}). Partial when the class or one of its supertypes can't be
     * read, since the supertypes beyond it are then missing. A primitive has none; an array has {@code Object},
     * {@code Cloneable} and {@code Serializable} (JLS 4.10.3).
     */
    public static final MultiAttr<TypeName, TypeName> SUPERTYPE = TYPE.many("supertype", TYPE, CodeTypes::supertypes);

    /** A method or constructor, rendered as a query writes it: {@code com.acme.Orders#find(java.lang.String)}. */
    public static final EntityType<MethodRef> METHOD = EntityType.of("Method", MethodRef.class, CodeTypes::render);
    public static final Attr<MethodRef, TypeName> METHOD_OWNER = METHOD.attr("owner", TYPE, MethodRef::owner);
    /** As a query writes it after {@code #}: {@code new} for constructors. */
    public static final Attr<MethodRef, String> METHOD_NAME = METHOD.attr("name", Prim.STRING, CodeTypes::name);
    public static final Attr<MethodRef, String> DESCRIPTOR = METHOD.attr("descriptor", Prim.STRING, MethodRef::descriptor);
    public static final Attr<MethodRef, Long> PARAMS = METHOD.attr("params", Prim.INT,
            method -> (long) JvmType.parameters(method.descriptor()).size());
    /** The erased return type's name, as Java writes it ({@code java.util.Optional}, {@code void}); {@link #RETURN_TYPE} is it as a type. */
    public static final Attr<MethodRef, String> RETURNS = METHOD.attr("returns", Prim.STRING,
            method -> JvmType.returnType(method.descriptor()).render());
    /**
     * {@code m.returnType}: the erased return type, as a type, so {@code m.returnType == Publisher} is "returns a
     * Publisher or a subtype" ({@code void} and primitives are types that are no class: {@link #TYPE}). Its generic
     * arguments are in the class file's signature, which Java reads as {@link MethodInfo#genericReturnType()}
     * ({@link #methodInfo}); text has no attribute for them yet.
     */
    public static final Attr<MethodRef, TypeName> RETURN_TYPE = METHOD.attr("returnType", TYPE,
            method -> declared(JvmType.returnType(method.descriptor())));
    public static final Attr<MethodRef, Tri> METHOD_STATIC = modifier("static", MethodInfo::isStatic);
    /**
     * Declared {@code public}. As for every modifier, read where {@link #methodInfo} reads the method (an inherited
     * method's declaration), and UNKNOWN when it can't be read.
     */
    public static final Attr<MethodRef, Tri> METHOD_PUBLIC = modifier("public", info -> info.is(AccessFlag.PUBLIC));
    /** Declared {@code private}. */
    public static final Attr<MethodRef, Tri> METHOD_PRIVATE = modifier("private", info -> info.is(AccessFlag.PRIVATE));
    /** Declared {@code protected}. */
    public static final Attr<MethodRef, Tri> METHOD_PROTECTED = modifier("protected",
            info -> info.is(AccessFlag.PROTECTED));
    /**
     * {@code m.visibility}: {@code PUBLIC}, {@code PROTECTED}, {@code PACKAGE} or {@code PRIVATE}, as declared (an
     * interface's methods are public or private). No value (UNKNOWN) when the method can't be read.
     */
    public static final Attr<MethodRef, Visibility> METHOD_VISIBILITY = METHOD.lookup("visibility",
            EnumType.of(Visibility.class),
            (method, facts) -> methodInfo(method, facts).map(info -> Visibility.of(info.flags())).orElse(null));
    /**
     * Declared {@code final}. Only the method's own modifier: a method of a final class isn't final unless declared
     * so ({@code m.owner.final} says whether the class is).
     */
    public static final Attr<MethodRef, Tri> METHOD_FINAL = modifier("final", info -> info.is(AccessFlag.FINAL));
    /** Declared {@code synchronized}; a {@code synchronized} block inside it isn't this. */
    public static final Attr<MethodRef, Tri> METHOD_SYNCHRONIZED = modifier("synchronized",
            info -> info.is(AccessFlag.SYNCHRONIZED));
    /** Declared {@code native}: implemented outside Java, so it has no code. */
    public static final Attr<MethodRef, Tri> METHOD_NATIVE = modifier("native", info -> info.is(AccessFlag.NATIVE));
    /** Its last parameter is declared {@code T...}. */
    public static final Attr<MethodRef, Tri> METHOD_VARARGS = modifier("varargs", info -> info.is(AccessFlag.VARARGS));
    /**
     * An interface's {@code default} method: an instance method with a body, neither private nor abstract, declared
     * in an interface. FALSE for any method of a class. UNKNOWN when the method or its interface can't be read.
     */
    public static final Attr<MethodRef, Tri> METHOD_DEFAULT = METHOD.lookup("default", Prim.BOOL,
            (method, facts) -> methodInfo(method, facts).flatMap(info -> info(info.ref().owner(), facts)
                    .map(owner -> Tri.of(owner.isInterface() && !info.isStatic() && !info.is(AccessFlag.PRIVATE)
                            && !info.is(AccessFlag.ABSTRACT) && !info.isConstructor()))).orElse(Tri.UNKNOWN));
    /** Declared {@code abstract}, an interface's non-default methods included. */
    public static final Attr<MethodRef, Tri> METHOD_ABSTRACT = modifier("abstract", info -> info.is(AccessFlag.ABSTRACT));
    /**
     * Written by the compiler, not declared in source: a bridge, a lambda's body, an accessor. javac copies a method's
     * annotations onto its bridges, so a query that reads annotations skips these. The {@code method} relation
     * doesn't list them; they are reached by navigation ({@code c.target}, {@code m.enclosing}, a domain's
     * attribute that names a method).
     */
    public static final Attr<MethodRef, Tri> METHOD_SYNTHETIC = modifier("synthetic", MethodInfo::isSynthetic);
    /** A bridge javac writes for a generic override, a synthetic method. */
    public static final Attr<MethodRef, Tri> METHOD_BRIDGE = modifier("bridge", info -> info.is(AccessFlag.BRIDGE));
    public static final Attr<MethodRef, Location> METHOD_SOURCE = METHOD.attr("source", Builtins.LOCATION,
            method -> Location.member(method.owner().binaryName(), method.key().render()));
    /**
     * {@code m.overridden}: the methods of the class's supertypes that this method overrides or implements, by name and
     * descriptor as the JVM decides it ({@link dev.crain.bjteprobe.code.Hierarchy#overrides}): none of them static,
     * private or a constructor, nor package-private in another package unless a class between them carries the
     * override over ({@code from method m, m.overridden o, o.annotation a} reaches an interface method's annotations).
     * A generic supertype method whose erasure differs is overridden through a compiler bridge, not by this method, so
     * it isn't listed. Partial as {@link #SUPERTYPE} is.
     */
    public static final MultiAttr<MethodRef, MethodRef> OVERRIDDEN = METHOD.many("overridden", METHOD, CodeTypes::overridden);

    /** A field, rendered as a query writes it: {@code com.acme.Order#total}. */
    public static final EntityType<FieldRef> FIELD = EntityType.of("Field", FieldRef.class, FieldRef::render);
    public static final Attr<FieldRef, TypeName> FIELD_OWNER = FIELD.attr("owner", TYPE, FieldRef::owner);
    public static final Attr<FieldRef, String> FIELD_NAME = FIELD.attr("name", Prim.STRING, FieldRef::name);
    /**
     * {@code f.type}: its declared type, erased, as a type, as {@code p.type} and {@code m.returnType} are, so
     * {@code f.type == List} is "declared as a List or a subtype". A primitive or an array is a type that
     * is no class ({@link #TYPE}).
     */
    public static final Attr<FieldRef, TypeName> FIELD_TYPE = FIELD.attr("type", TYPE, field -> declared(field.type()));
    /**
     * Declared {@code static}. As for every field modifier, read where {@link #fieldInfo} reads the field (where the
     * JVM resolves a field an instruction names through a subtype), and UNKNOWN when it can't be read.
     */
    public static final Attr<FieldRef, Tri> FIELD_STATIC = fieldModifier("static", AccessFlag.STATIC);
    /**
     * {@code f.visibility}: {@code PUBLIC}, {@code PROTECTED}, {@code PACKAGE} or {@code PRIVATE}, as declared (an
     * interface's fields are public). No value (UNKNOWN) when the field can't be read.
     */
    public static final Attr<FieldRef, Visibility> FIELD_VISIBILITY = FIELD.lookup("visibility",
            EnumType.of(Visibility.class),
            (field, facts) -> fieldInfo(field, facts).map(info -> Visibility.of(info.flags())).orElse(null));
    /** Declared {@code public}. */
    public static final Attr<FieldRef, Tri> FIELD_PUBLIC = fieldModifier("public", AccessFlag.PUBLIC);
    /** Declared {@code protected}. */
    public static final Attr<FieldRef, Tri> FIELD_PROTECTED = fieldModifier("protected", AccessFlag.PROTECTED);
    /** Declared {@code private}. */
    public static final Attr<FieldRef, Tri> FIELD_PRIVATE = fieldModifier("private", AccessFlag.PRIVATE);
    /** Declared {@code final}, or implicitly so: an interface's fields, a record's components, an enum's constants. */
    public static final Attr<FieldRef, Tri> FIELD_FINAL = fieldModifier("final", AccessFlag.FINAL);
    /** Declared {@code volatile}. */
    public static final Attr<FieldRef, Tri> FIELD_VOLATILE = fieldModifier("volatile", AccessFlag.VOLATILE);
    /** Declared {@code transient}. */
    public static final Attr<FieldRef, Tri> FIELD_TRANSIENT = fieldModifier("transient", AccessFlag.TRANSIENT);
    /**
     * Written by the compiler, not declared in source: an inner class's {@code this$0}, a captured local
     * ({@code val$x}), an enum's {@code $VALUES}, {@code $assertionsDisabled}. The {@code field} relation lists them.
     */
    public static final Attr<FieldRef, Tri> FIELD_SYNTHETIC = fieldModifier("synthetic", AccessFlag.SYNTHETIC);
    /** One of an enum's constants, not another field of the enum. */
    public static final Attr<FieldRef, Tri> FIELD_ENUM_CONSTANT = fieldModifier("enumConstant", AccessFlag.ENUM);
    public static final Attr<FieldRef, Location> FIELD_SOURCE = FIELD.attr("source", Builtins.LOCATION,
            field -> Location.member(field.owner().binaryName(), field.name()));

    /**
     * A method's or constructor's parameter ({@link Parameter}), rendered as a domain's relation over parameters
     * names it.
     */
    public static final EntityType<Parameter> PARAMETER = EntityType.of("Parameter", Parameter.class, Parameter::render);
    public static final Attr<Parameter, MethodRef> PARAMETER_METHOD = PARAMETER.attr("method", METHOD, Parameter::method);
    /** Its position in the method's descriptor, from 0; an inner class constructor's outer instance is 0. */
    public static final Attr<Parameter, Long> PARAMETER_INDEX = PARAMETER.attr("index", Prim.INT, parameter -> (long) parameter.index());
    /**
     * Its name, as the class file records it ({@link #NAME_SOURCE} says where); no value (UNKNOWN) where it records
     * none, since the source had one.
     */
    public static final Attr<Parameter, String> PARAMETER_NAME = PARAMETER.lookup("name", Prim.STRING,
            (parameter, facts) -> parameterInfo(parameter, facts).flatMap(ParamInfo::name).orElse(null));
    /** Its erased type, as a type: {@code p.type == Publisher}. A primitive or an array is a type that is no class ({@link #TYPE}). */
    public static final Attr<Parameter, TypeName> PARAMETER_TYPE = PARAMETER.attr("type", TYPE,
            parameter -> declared(JvmType.parameters(parameter.method().descriptor()).get(parameter.index())));
    /**
     * Where the class file has its name from: {@code METHOD_PARAMETERS} ({@code javac -parameters}), the
     * {@code LOCAL_VARIABLE_TABLE} ({@code javac -g}, methods with code only), or {@code NONE}. No value (UNKNOWN) when
     * the method can't be read.
     */
    public static final Attr<Parameter, ParamInfo.NameSource> NAME_SOURCE = PARAMETER.lookup("nameSource",
            EnumType.of(ParamInfo.NameSource.class), (parameter, facts) -> parameterInfo(parameter, facts).map(ParamInfo::nameSource).orElse(null));

    /** A call in a method's code ({@link CallSite}). */
    public static final EntityType<CallSite> CALL_SITE = EntityType.of("CallSite", CallSite.class, CallSite::render)
            .displayedAs(CallSite::render);
    /** The method whose code makes the call. */
    public static final Attr<CallSite, MethodRef> CALL_METHOD = CALL_SITE.attr("method", METHOD, CallSite::method);
    /**
     * The method the instruction names, not the one that runs: {@code A#x(..)} for {@code a.x()} with {@code a} declared
     * an {@code A}; the constructor for {@code new}; a lambda's body or the method a reference names.
     */
    public static final Attr<CallSite, MethodRef> CALL_TARGET = CALL_SITE.attr("target", METHOD, CallSite::target);
    /** {@code VIRTUAL}, {@code INTERFACE}, {@code SPECIAL}, {@code STATIC}, {@code NEW}, {@code LAMBDA} or {@code REFERENCE}. */
    public static final Attr<CallSite, CallSite.CallKind> CALL_KIND = CALL_SITE.attr("kind", EnumType.of(CallSite.CallKind.class), CallSite::kind);
    /** What it is called on: {@code THIS}, {@code FIELD}, {@code PARAM}, {@code NEW}, {@code RESULT}, {@code LOCAL} or {@code STATIC} (none). */
    public static final Attr<CallSite, CallSite.Receiver> RECEIVER = CALL_SITE.attr("receiver", EnumType.of(CallSite.Receiver.class),
            CallSite::receiver);
    /** The instruction: the method, its line and its bytecode offset. */
    public static final Attr<CallSite, Location> CALL_LOCATION = CALL_SITE.attr("location", Builtins.LOCATION, CallSite::location);

    /** A field read or written in a method's code ({@link FieldAccess}). */
    public static final EntityType<FieldAccess> FIELD_ACCESS = EntityType.of("FieldAccess", FieldAccess.class, FieldAccess::render);
    /** The method whose code reads or writes it. */
    public static final Attr<FieldAccess, MethodRef> ACCESS_METHOD = FIELD_ACCESS.attr("method", METHOD, FieldAccess::method);
    /** The field as the instruction names it, its owner the class the code wrote. */
    public static final Attr<FieldAccess, FieldRef> ACCESS_FIELD = FIELD_ACCESS.attr("field", FIELD, FieldAccess::field);
    /** {@code READ} or {@code WRITE}. */
    public static final Attr<FieldAccess, FieldAccess.AccessKind> ACCESS_KIND = FIELD_ACCESS.attr("kind", EnumType.of(FieldAccess.AccessKind.class),
            FieldAccess::kind);
    /** The instruction: the method, its line and its bytecode offset. */
    public static final Attr<FieldAccess, Location> ACCESS_LOCATION = FIELD_ACCESS.attr("location", Builtins.LOCATION, FieldAccess::location);

    /** {@code m.parameters p}: the method's parameters, in declaration order, from its descriptor; complete. */
    public static final MultiAttr<MethodRef, Parameter> PARAMETERS = METHOD.many("parameters", PARAMETER,
            (method, facts) -> MultiAttr.complete(IntStream.range(0, JvmType.parameters(method.descriptor()).size())
                    .mapToObj(index -> Fact.of(new Parameter(method, index))).toList()));
    /**
     * {@code m.calls c}: the calls the method's code makes, in bytecode order, each to the method its instruction names
     * (resolving them through the class hierarchy and the objects at run time is a domain's). A lambda or method
     * reference is a site of its own ({@code LAMBDA}, {@code REFERENCE}), whose target is the method it makes a
     * function of: a lambda's calls are its body's ({@code c.target.calls}). A method its class inherits is read where
     * the JVM resolves it ({@link #methodInfo}). None for a method without code; partial when its class or code can't
     * be read.
     */
    public static final MultiAttr<MethodRef, CallSite> CALLS = METHOD.many("calls", CALL_SITE, CodeUses::calls);
    /**
     * {@code m.callers c}: the call sites in the application's code (its classes, whatever the {@code scope}, as
     * {@code flow} reads them; lambda bodies and bridges included) whose instruction names the method, or names it
     * through a subtype that inherits it, as the JVM resolves a call's reference: a call naming an override isn't one
     * (only dispatch reaches the method then). Constructors only by their own class. Each lambda or method reference
     * that names it is one too. Partial when a method's code, or a supertype a site's reference is resolved through,
     * can't be read. Under a domain that contributes a dispatch ({@code with domain acme}), the call sites whose call
     * may run the method instead: the call graph's steps reversed ({@link CallGraphs#callers}), as {@code reaches}
     * walks them.
     */
    public static final MultiAttr<MethodRef, CallSite> CALLERS = METHOD.many("callers", CALL_SITE, CallGraphs::callers);
    /**
     * {@code m.enclosing e}: for a lambda's body (the synthetic method javac writes for it), the method whose code makes
     * the lambda, one row; none for any other method. For a lambda inside a lambda, the outer lambda's body. Rows
     * rather than a value, as a domain's optional link to a method may be, so a method that isn't a lambda's body is
     * no row rather than an undetermined value.
     */
    public static final MultiAttr<MethodRef, MethodRef> ENCLOSING = METHOD.many("enclosing", METHOD, CodeUses::enclosing);

    /**
     * {@code f.reads a}: where the application's code reads the field ({@code getfield}, {@code getstatic}), naming it
     * or naming it through a subtype, as the JVM resolves a field reference. Partial as {@link #CALLERS} is.
     */
    public static final MultiAttr<FieldRef, FieldAccess> READS = FIELD.many("reads", FIELD_ACCESS,
            (field, facts) -> CodeUses.accesses(field, FieldAccess.AccessKind.READ, facts));
    /** {@code f.writes a}: where it is written ({@code putfield}, {@code putstatic}), as {@link #READS}. */
    public static final MultiAttr<FieldRef, FieldAccess> WRITES = FIELD.many("writes", FIELD_ACCESS,
            (field, facts) -> CodeUses.accesses(field, FieldAccess.AccessKind.WRITE, facts));

    private static final Set<String> PRIMITIVES = Set.of("void", "boolean", "byte", "char", "short", "int", "long", "float", "double");
    private static final List<TypeName> ARRAY_SUPERTYPES = List.of(TypeName.of("java.io.Serializable"), TypeName.of("java.lang.Cloneable"),
            TypeName.OBJECT);

    private CodeTypes() {
    }

    /** {@code Owner#name(T, U)} with binary type names, and {@code new} for constructors. */
    public static String render(MethodRef method) {
        return method.owner().binaryName() + "#" + name(method)
                + JvmType.parameters(method.descriptor()).stream().map(JvmType::render).collect(Collectors.joining(", ", "(", ")"));
    }

    public static String name(MethodRef method) {
        return method.name().equals(MemberRef.CONSTRUCTOR) ? "new" : method.name();
    }

    /** A declared field as a reference. */
    public static FieldRef field(TypeName owner, FieldInfo field) {
        return new FieldRef(owner, field.name(), field.type());
    }

    /**
     * The type a declaration has, as a {@code Type}: a class by binary name, a primitive by its keyword ({@code int},
     * {@code void}), an array as Java writes it ({@code java.lang.String[]}).
     */
    public static TypeName declared(JvmType type) {
        return TypeName.of(type.render());
    }

    /** Whether a {@code Type} names a class or interface the scan may read, not a primitive or an array ({@link #declared}). */
    public static boolean isClass(TypeName type) {
        return !isPrimitive(type) && !isArray(type);
    }

    private static boolean isPrimitive(TypeName type) {
        return PRIMITIVES.contains(type.binaryName());
    }

    private static boolean isArray(TypeName type) {
        return type.binaryName().endsWith("[]");
    }

    /** An array's element type, after every {@code []}; any other type itself. */
    private static TypeName element(TypeName type) {
        String name = type.binaryName();
        while (name.endsWith("[]")) {
            name = name.substring(0, name.length() - 2);
        }
        return name.equals(type.binaryName()) ? type : TypeName.of(name);
    }

    /**
     * What the class file says about a method: its flags, generic signature ({@link MethodInfo#genericReturnType()},
     * {@link ParamInfo#genericType()}), parameters and annotations. A reference to a method its class doesn't declare
     * but inherits (a call's {@code Sub#save}, {@code save} declared in {@code Sub}'s superclass) is read where the JVM
     * resolves it, the declaration it links to; a constructor only in its own class. Empty when a class on the way can't
     * be read, or none declares it. For the domains' Java functions too (the hook a function reading a return type's
     * generic arguments starts from).
     */
    public static Optional<MethodInfo> methodInfo(MethodRef method, FactAccess facts) {
        Optional<TypeInfo> owner = info(method.owner(), facts);
        Optional<MethodInfo> declared = owner.flatMap(info -> info.method(method.key()));
        if (declared.isPresent() || owner.isEmpty() || method.name().startsWith("<")) {
            return declared;
        }
        return index(facts).flatMap(index -> index.hierarchy().resolve(method.owner(), method.key()));
    }

    /** What the class file says about a parameter: its name and where it is from, its generic type, its flags. */
    public static Optional<ParamInfo> parameterInfo(Parameter parameter, FactAccess facts) {
        return methodInfo(parameter.method(), facts).filter(info -> parameter.index() < info.params().size())
                .map(info -> info.params().get(parameter.index()));
    }

    /**
     * What the class file says about a field: its flags, generic type, annotations and constant value. A reference to
     * a field its class doesn't declare but inherits (an instruction's {@code Sub#count}, declared in a superclass or
     * superinterface) is read where the JVM resolves it (JVMS 5.4.3.2). Empty when a class on the way can't be read,
     * or none declares it.
     */
    public static Optional<FieldInfo> fieldInfo(FieldRef field, FactAccess facts) {
        return index(facts).flatMap(index -> dev.crain.bjteprobe.code.calls.Calls.declaring(field, index, new HashSet<>())
                .flatMap(declaring -> declaring).flatMap(index::type).flatMap(info -> info.field(field.name())));
    }

    private static Attr<FieldRef, Tri> fieldModifier(String name, AccessFlag flag) {
        return FIELD.lookup(name, Prim.BOOL,
                (field, facts) -> fieldInfo(field, facts).map(info -> Tri.of(info.is(flag))).orElse(Tri.UNKNOWN));
    }

    /** A type modifier: {@code notClass} for a primitive or an array, UNKNOWN for a class the scan can't read. */
    private static Attr<TypeName, Tri> typeModifier(String name, Tri notClass, Predicate<TypeInfo> test) {
        return TYPE.lookup(name, Prim.BOOL, (type, facts) -> !isClass(type) ? notClass
                : info(type, facts).map(info -> Tri.of(test.test(info))).orElse(Tri.UNKNOWN));
    }

    private static Attr<TypeName, Tri> typeVisibility(String name, Visibility visibility) {
        return TYPE.lookup(name, Prim.BOOL, (type, facts) -> typeVisibility(type, facts)
                .map(found -> Tri.of(found == visibility)).orElse(Tri.UNKNOWN));
    }

    /** A primitive's is public and an array's its element class's, as {@link Class#getModifiers()} says. */
    private static Optional<Visibility> typeVisibility(TypeName type, FactAccess facts) {
        TypeName element = element(type);
        return isPrimitive(element) ? Optional.of(Visibility.PUBLIC)
                : info(element, facts).map(info -> Visibility.of(info.declaredFlags()));
    }

    private static Attr<MethodRef, Tri> modifier(String name, Predicate<MethodInfo> test) {
        return METHOD.lookup(name, Prim.BOOL, (method, facts) -> methodInfo(method, facts).map(info -> Tri.of(test.test(info))).orElse(Tri.UNKNOWN));
    }

    /** Whether the relations list this method: not a static initialiser, a bridge or other compiler-made method. */
    public static boolean listed(MethodInfo method) {
        return !method.name().equals("<clinit>") && !method.isSynthetic();
    }

    private static Rows<TypeName> supertypes(TypeName type, FactAccess facts) {
        if (!isClass(type)) {
            return MultiAttr.complete(isArray(type) ? ARRAY_SUPERTYPES.stream().map(Fact::of).toList() : List.of());
        }
        Optional<CodeIndex> index = index(facts);
        if (index.isEmpty()) {
            return new Rows<>(List.of(), Completeness.PARTIAL, List.of(), List.of());
        }
        List<TypeName> supertypes = List.copyOf(index.get().hierarchy().supertypes(type));
        return new Rows<>(supertypes.stream().map(Fact::of).toList(), read(type, supertypes, index.get()), List.of(), List.of());
    }

    private static Rows<MethodRef> overridden(MethodRef method, FactAccess facts) {
        Optional<CodeIndex> index = index(facts);
        if (index.isEmpty()) {
            return new Rows<>(List.of(), Completeness.PARTIAL, List.of(), List.of());
        }
        if (method.name().startsWith("<")) {
            return MultiAttr.complete(List.of());
        }
        Optional<MethodInfo> declared = info(method.owner(), facts).flatMap(info -> info.method(method.key()));
        boolean overrides = declared.map(info -> !info.isStatic() && !info.is(AccessFlag.PRIVATE)).orElse(true);
        List<TypeName> supertypes = List.copyOf(index.get().hierarchy().supertypes(method.owner()));
        List<MethodInfo> candidates = !overrides ? List.of() : supertypes.stream()
                .flatMap(type -> index.get().type(type).flatMap(info -> info.method(method.key())).stream())
                .filter(info -> !info.isStatic() && !info.is(AccessFlag.PRIVATE)).toList();
        // Where the method's own class can't be read, every candidate is listed, as the JVM's rule can't be applied.
        Function<MethodInfo, Tri> overridden = info -> declared.map(own -> index.get().hierarchy().overrides(own, info))
                .orElse(Tri.TRUE);
        List<Fact<MethodRef>> rows = candidates.stream().filter(info -> overridden.apply(info) == Tri.TRUE)
                .map(info -> Fact.of(info.ref())).toList();
        Completeness read = candidates.stream().anyMatch(info -> overridden.apply(info) == Tri.UNKNOWN) ? Completeness.PARTIAL
                : read(method.owner(), supertypes, index.get());
        return new Rows<>(rows, read, List.of(), List.of());
    }

    /** Complete when the class and every supertype were read; else a supertype beyond a missing one may be missing. */
    private static Completeness read(TypeName type, List<TypeName> supertypes, CodeIndex index) {
        boolean read = index.type(type).isPresent() && supertypes.stream().allMatch(supertype -> index.type(supertype).isPresent());
        return read ? Completeness.COMPLETE : Completeness.PARTIAL;
    }

    private static Optional<CodeIndex> index(FactAccess facts) {
        return facts.scan().facet(CodeIndex.class);
    }

    private static Optional<TypeInfo> info(TypeName type, FactAccess facts) {
        return index(facts).flatMap(index -> index.type(type));
    }
}
