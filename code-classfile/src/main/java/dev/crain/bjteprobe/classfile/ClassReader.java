package dev.crain.bjteprobe.classfile;

import dev.crain.bjteprobe.code.AnnotationInfo;
import dev.crain.bjteprobe.code.AnnotationValue;
import dev.crain.bjteprobe.code.FieldInfo;
import dev.crain.bjteprobe.code.GenericType;
import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.MethodKey;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.Nesting;
import dev.crain.bjteprobe.code.ParamInfo;
import dev.crain.bjteprobe.code.RecordComponent;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.input.Origin;
import java.lang.classfile.Annotation;
import java.lang.classfile.AnnotationElement;
import java.lang.classfile.AttributedElement;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassSignature;
import java.lang.classfile.FieldModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.MethodSignature;
import java.lang.classfile.Signature;
import java.lang.classfile.attribute.InnerClassInfo;
import java.lang.classfile.attribute.LocalVariableInfo;
import java.lang.classfile.attribute.MethodParameterInfo;
import java.lang.classfile.attribute.RecordComponentInfo;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.reflect.AccessFlag;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Turns a parsed class file into the engine's neutral {@link TypeInfo}. */
final class ClassReader {
    private static final TypeName KOTLIN_METADATA = TypeName.of("kotlin.Metadata");
    private static final TypeName GROOVY_OBJECT = TypeName.of("groovy.lang.GroovyObject");
    private static final TypeName RECORD = TypeName.of("java.lang.Record");

    private ClassReader() {
    }

    static TypeInfo read(ClassModel model, Origin origin, String source) {
        TypeName name = typeName(model.thisClass());
        Set<AccessFlag> flags = model.flags().flags();
        Optional<TypeName> superclass = model.superclass().map(ClassReader::typeName);
        List<TypeName> interfaces = model.interfaces().stream().map(ClassReader::typeName).toList();
        List<AnnotationInfo> annotations = annotations(model);

        List<GenericType.Parameter> typeParameters = List.of();
        Optional<GenericType> genericSuperclass = Optional.empty();
        List<GenericType> genericInterfaces = List.of();
        Optional<String> signature = model.findAttribute(Attributes.signature()).map(attribute -> attribute.signature().stringValue());
        if (signature.isPresent()) {
            try {
                ClassSignature parsed = ClassSignature.parseFrom(signature.get());
                typeParameters = parameters(parsed.typeParameters());
                genericSuperclass = Optional.of(generic(parsed.superclassSignature()));
                genericInterfaces = parsed.superinterfaceSignatures().stream().map(ClassReader::generic).toList();
            } catch (IllegalArgumentException malformed) {
                // Obfuscators and some compilers write signatures the JDK rejects; the erased types remain.
            }
        }

        TypeInfo.Kind kind;
        if (flags.contains(AccessFlag.ANNOTATION)) {
            kind = TypeInfo.Kind.ANNOTATION;
        } else if (flags.contains(AccessFlag.INTERFACE)) {
            kind = TypeInfo.Kind.INTERFACE;
        } else if (flags.contains(AccessFlag.ENUM)) {
            kind = TypeInfo.Kind.ENUM;
        } else if (superclass.filter(RECORD::equals).isPresent() && model.findAttribute(Attributes.record()).isPresent()) {
            kind = TypeInfo.Kind.RECORD;
        } else {
            kind = TypeInfo.Kind.CLASS;
        }

        TypeInfo.Language language = TypeInfo.Language.JAVA;
        if (annotations.stream().anyMatch(annotation -> annotation.type().equals(KOTLIN_METADATA))) {
            language = TypeInfo.Language.KOTLIN;
        } else if (interfaces.contains(GROOVY_OBJECT)) {
            language = TypeInfo.Language.GROOVY;
        }

        List<RecordComponent> components = model.findAttribute(Attributes.record())
                .map(record -> record.components().stream().map(ClassReader::component).toList())
                .orElse(List.of());
        List<TypeName> permitted = model.findAttribute(Attributes.permittedSubclasses())
                .map(attribute -> attribute.permittedSubclasses().stream().map(ClassReader::typeName).toList())
                .orElse(List.of());

        return new TypeInfo(name, origin, source, kind, language, flags, superclass, interfaces, typeParameters,
                genericSuperclass, genericInterfaces, annotations,
                model.fields().stream().map(ClassReader::field).toList(),
                model.methods().stream().map(method -> method(name, method)).toList(),
                components, permitted, nesting(model, name),
                model.findAttribute(Attributes.sourceFile()).map(attribute -> attribute.sourceFile().stringValue()),
                model.majorVersion());
    }

    private static FieldInfo field(FieldModel field) {
        Optional<GenericType> generic = field.findAttribute(Attributes.signature())
                .flatMap(attribute -> parseType(attribute.signature().stringValue()));
        Optional<Object> constant = field.findAttribute(Attributes.constantValue())
                .map(attribute -> (Object) attribute.constant().constantValue());
        return new FieldInfo(field.fieldName().stringValue(), JvmType.parse(field.fieldType().stringValue()), generic,
                field.flags().flags(), annotations(field), constant);
    }

    private static MethodInfo method(TypeName owner, MethodModel method) {
        String descriptor = method.methodType().stringValue();
        MethodRef ref = new MethodRef(owner, new MethodKey(method.methodName().stringValue(), descriptor));
        Set<AccessFlag> flags = method.flags().flags();
        List<JvmType> parameterTypes = JvmType.parameters(descriptor);

        List<GenericType.Parameter> typeParameters = List.of();
        List<GenericType> genericArguments = List.of();
        Optional<GenericType> genericReturn = Optional.empty();
        Optional<String> signature = method.findAttribute(Attributes.signature()).map(attribute -> attribute.signature().stringValue());
        if (signature.isPresent()) {
            try {
                MethodSignature parsed = MethodSignature.parseFrom(signature.get());
                typeParameters = parameters(parsed.typeParameters());
                genericArguments = parsed.arguments().stream().map(ClassReader::generic).toList();
                genericReturn = Optional.of(generic(parsed.result()));
            } catch (IllegalArgumentException malformed) {
                // See read().
            }
        }

        List<List<AnnotationInfo>> parameterAnnotations = parameterAnnotations(method, parameterTypes.size());
        List<Optional<String>> names = new ArrayList<>();
        ParamInfo.NameSource nameSource = ParamInfo.NameSource.NONE;
        List<Set<AccessFlag>> parameterFlags = new ArrayList<>();
        Optional<List<MethodParameterInfo>> declared = method.findAttribute(Attributes.methodParameters())
                .map(attribute -> attribute.parameters());
        if (declared.isPresent() && declared.get().size() == parameterTypes.size()) {
            nameSource = ParamInfo.NameSource.METHOD_PARAMETERS;
            for (MethodParameterInfo parameter : declared.get()) {
                names.add(parameter.name().map(entry -> entry.stringValue()));
                parameterFlags.add(parameter.flags());
            }
        } else {
            List<Optional<String>> fromLocals = localVariableNames(method, flags.contains(AccessFlag.STATIC), parameterTypes);
            if (fromLocals.stream().anyMatch(Optional::isPresent)) {
                nameSource = ParamInfo.NameSource.LOCAL_VARIABLE_TABLE;
            }
            names.addAll(fromLocals);
        }

        List<ParamInfo> params = new ArrayList<>();
        // Signatures and parameter annotations can leave out leading synthetic parameters (an inner class
        // constructor's outer instance, an enum constructor's name and ordinal); align them from the end.
        int genericOffset = parameterTypes.size() - genericArguments.size();
        for (int i = 0; i < parameterTypes.size(); i++) {
            Optional<GenericType> generic = i >= genericOffset && genericOffset >= 0
                    ? Optional.of(genericArguments.get(i - genericOffset))
                    : Optional.empty();
            params.add(new ParamInfo(i < names.size() ? names.get(i) : Optional.empty(), nameSource, parameterTypes.get(i), generic,
                    i < parameterFlags.size() ? parameterFlags.get(i) : Set.of(), parameterAnnotations.get(i)));
        }

        List<TypeName> exceptions = method.findAttribute(Attributes.exceptions())
                .map(attribute -> attribute.exceptions().stream().map(ClassReader::typeName).toList())
                .orElse(List.of());
        Optional<AnnotationValue> annotationDefault = method.findAttribute(Attributes.annotationDefault())
                .map(attribute -> value(attribute.defaultValue()));
        return new MethodInfo(ref, flags, JvmType.returnType(descriptor), genericReturn, typeParameters, params, exceptions,
                annotations(method), annotationDefault, method.code().isPresent());
    }

    /** Parameter names from the local variable table: each parameter's slot, live from offset 0. */
    private static List<Optional<String>> localVariableNames(MethodModel method, boolean isStatic, List<JvmType> parameterTypes) {
        List<Optional<String>> names = new ArrayList<>();
        Map<Integer, String> bySlot = new LinkedHashMap<>();
        method.code().ifPresent(code -> code.findAttribute(Attributes.localVariableTable()).ifPresent(table -> {
            for (LocalVariableInfo local : table.localVariables()) {
                if (local.startPc() == 0) {
                    bySlot.putIfAbsent(local.slot(), local.name().stringValue());
                }
            }
        }));
        int slot = isStatic ? 0 : 1;
        for (JvmType type : parameterTypes) {
            names.add(Optional.ofNullable(bySlot.get(slot)));
            slot += type.isCategory2() ? 2 : 1;
        }
        return names;
    }

    private static List<List<AnnotationInfo>> parameterAnnotations(MethodModel method, int count) {
        List<List<AnnotationInfo>> visible = parameterAnnotationLists(method, true);
        List<List<AnnotationInfo>> invisible = parameterAnnotationLists(method, false);
        List<List<AnnotationInfo>> result = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            List<AnnotationInfo> annotations = new ArrayList<>();
            int visibleIndex = i - (count - visible.size());
            int invisibleIndex = i - (count - invisible.size());
            if (visibleIndex >= 0) {
                annotations.addAll(visible.get(visibleIndex));
            }
            if (invisibleIndex >= 0) {
                annotations.addAll(invisible.get(invisibleIndex));
            }
            result.add(List.copyOf(annotations));
        }
        return result;
    }

    private static List<List<AnnotationInfo>> parameterAnnotationLists(MethodModel method, boolean visible) {
        List<List<Annotation>> lists = visible
                ? method.findAttribute(Attributes.runtimeVisibleParameterAnnotations()).map(a -> a.parameterAnnotations()).orElse(List.of())
                : method.findAttribute(Attributes.runtimeInvisibleParameterAnnotations()).map(a -> a.parameterAnnotations()).orElse(List.of());
        return lists.stream().map(list -> list.stream().map(annotation -> annotation(annotation, visible)).toList()).toList();
    }

    private static RecordComponent component(RecordComponentInfo component) {
        Optional<GenericType> generic = component.findAttribute(Attributes.signature())
                .flatMap(attribute -> parseType(attribute.signature().stringValue()));
        return new RecordComponent(component.name().stringValue(), JvmType.parse(component.descriptor().stringValue()), generic,
                annotations(component));
    }

    /**
     * The flags an {@code InnerClasses} entry records, ignoring bits not defined there: Kotlin writes
     * {@code ACC_SUPER} into some entries, which {@link InnerClassInfo#flags()} rejects.
     */
    private static Set<AccessFlag> innerFlags(int mask) {
        Set<AccessFlag> flags = EnumSet.noneOf(AccessFlag.class);
        for (AccessFlag flag : AccessFlag.values()) {
            if (flag.locations().contains(AccessFlag.Location.INNER_CLASS) && (mask & flag.mask()) != 0) {
                flags.add(flag);
            }
        }
        return flags;
    }

    private static Nesting nesting(ClassModel model, TypeName name) {
        Optional<TypeName> outer = Optional.empty();
        Optional<String> simpleName = Optional.empty();
        boolean isStatic = true;
        Optional<Set<AccessFlag>> flags = Optional.empty();
        Optional<InnerClassInfo> self = model.findAttribute(Attributes.innerClasses()).flatMap(attribute -> attribute.classes().stream()
                .filter(info -> typeName(info.innerClass()).equals(name))
                .findFirst());
        if (self.isPresent()) {
            outer = self.get().outerClass().map(ClassReader::typeName);
            simpleName = self.get().innerName().map(entry -> entry.stringValue());
            isStatic = self.get().has(AccessFlag.STATIC) || model.flags().has(AccessFlag.INTERFACE);
            flags = Optional.of(innerFlags(self.get().flagsMask()));
        }
        Optional<TypeName> enclosingClass = Optional.empty();
        Optional<MethodKey> enclosingMethod = Optional.empty();
        var enclosing = model.findAttribute(Attributes.enclosingMethod());
        if (enclosing.isPresent()) {
            enclosingClass = Optional.of(typeName(enclosing.get().enclosingClass()));
            enclosingMethod = enclosing.get().enclosingMethod()
                    .map(method -> new MethodKey(method.name().stringValue(), method.type().stringValue()));
        }
        Optional<TypeName> nestHost = model.findAttribute(Attributes.nestHost()).map(attribute -> typeName(attribute.nestHost()));
        if (self.isEmpty() && enclosing.isEmpty() && nestHost.isEmpty()) {
            return Nesting.TOP_LEVEL;
        }
        return new Nesting(outer, simpleName, isStatic, enclosingClass, enclosingMethod, nestHost, flags);
    }

    static List<AnnotationInfo> annotations(AttributedElement element) {
        List<AnnotationInfo> annotations = new ArrayList<>();
        element.findAttribute(Attributes.runtimeVisibleAnnotations())
                .ifPresent(attribute -> attribute.annotations().forEach(annotation -> annotations.add(annotation(annotation, true))));
        element.findAttribute(Attributes.runtimeInvisibleAnnotations())
                .ifPresent(attribute -> attribute.annotations().forEach(annotation -> annotations.add(annotation(annotation, false))));
        return annotations;
    }

    private static AnnotationInfo annotation(Annotation annotation, boolean visible) {
        Map<String, AnnotationValue> values = new LinkedHashMap<>();
        for (AnnotationElement element : annotation.elements()) {
            values.put(element.name().stringValue(), value(element.value()));
        }
        return new AnnotationInfo(descriptorType(annotation.className().stringValue()), new java.util.TreeMap<>(values), visible);
    }

    private static AnnotationValue value(java.lang.classfile.AnnotationValue value) {
        return switch (value) {
            case java.lang.classfile.AnnotationValue.OfString string -> new AnnotationValue.Str(string.stringValue());
            case java.lang.classfile.AnnotationValue.OfConstant constant -> new AnnotationValue.Prim(constant.resolvedValue());
            case java.lang.classfile.AnnotationValue.OfEnum constant ->
                    new AnnotationValue.EnumConst(descriptorType(constant.className().stringValue()), constant.constantName().stringValue());
            case java.lang.classfile.AnnotationValue.OfClass type -> new AnnotationValue.ClassLit(JvmType.parse(type.className().stringValue()));
            case java.lang.classfile.AnnotationValue.OfAnnotation nested -> new AnnotationValue.Nested(annotation(nested.annotation(), true));
            case java.lang.classfile.AnnotationValue.OfArray array ->
                    new AnnotationValue.Arr(array.values().stream().map(ClassReader::value).toList());
        };
    }

    private static Optional<GenericType> parseType(String signature) {
        try {
            return Optional.of(generic(Signature.parseFrom(signature)));
        } catch (IllegalArgumentException malformed) {
            return Optional.empty();
        }
    }

    private static List<GenericType.Parameter> parameters(List<Signature.TypeParam> parameters) {
        return parameters.stream().map(parameter -> {
            List<GenericType> bounds = new ArrayList<>();
            parameter.classBound().ifPresent(bound -> bounds.add(generic(bound)));
            parameter.interfaceBounds().forEach(bound -> bounds.add(generic(bound)));
            return new GenericType.Parameter(parameter.identifier(), bounds);
        }).toList();
    }

    static GenericType generic(Signature signature) {
        return switch (signature) {
            case Signature.BaseTypeSig base -> new GenericType.Primitive(new JvmType.Primitive(base.baseType()));
            case Signature.TypeVarSig variable -> new GenericType.Variable(variable.identifier());
            case Signature.ArrayTypeSig array -> new GenericType.ArrayOf(generic(array.componentSignature()));
            case Signature.ClassTypeSig type -> declared(type);
        };
    }

    private static GenericType.Declared declared(Signature.ClassTypeSig type) {
        String className = type.className();
        // An inner class of a generic class is written Outer<H>.Inner: keep Outer<H>, whose H the inner class's methods may return.
        Optional<GenericType.Declared> outer = Optional.empty();
        if (type.outerType().isPresent() && className.indexOf('/') < 0) {
            GenericType.Declared enclosing = declared(type.outerType().get());
            className = enclosing.name().internalName() + "$" + className;
            outer = Optional.of(enclosing);
        }
        List<GenericType> arguments = type.typeArgs().stream().map(argument -> switch (argument) {
            case Signature.TypeArg.Unbounded unbounded -> new GenericType.Wildcard(GenericType.Wildcard.Bound.UNBOUNDED, Optional.empty());
            case Signature.TypeArg.Bounded bounded -> switch (bounded.wildcardIndicator()) {
                case NONE -> generic(bounded.boundType());
                case EXTENDS -> new GenericType.Wildcard(GenericType.Wildcard.Bound.EXTENDS, Optional.of(generic(bounded.boundType())));
                case SUPER -> new GenericType.Wildcard(GenericType.Wildcard.Bound.SUPER, Optional.of(generic(bounded.boundType())));
            };
        }).toList();
        return new GenericType.Declared(TypeName.ofInternal(className), arguments, outer);
    }

    static TypeName typeName(ClassEntry entry) {
        return TypeName.ofInternal(entry.asInternalName());
    }

    /** {@code Lorg/springframework/stereotype/Component;} → {@code org.springframework.stereotype.Component}. */
    private static TypeName descriptorType(String descriptor) {
        return TypeName.ofInternal(descriptor.substring(1, descriptor.length() - 1));
    }
}
