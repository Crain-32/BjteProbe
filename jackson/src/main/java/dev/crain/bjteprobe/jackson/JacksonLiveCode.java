package dev.crain.bjteprobe.jackson;

import dev.crain.bjteprobe.code.AnnotationInfo;
import dev.crain.bjteprobe.code.AnnotationValue;
import dev.crain.bjteprobe.code.FieldInfo;
import dev.crain.bjteprobe.code.GenericType;
import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.ParamInfo;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.input.Origin;
import dev.crain.bjteprobe.code.ir.Block;
import dev.crain.bjteprobe.code.ir.Body;
import dev.crain.bjteprobe.code.ir.Expr;
import dev.crain.bjteprobe.code.ir.Stmt;
import dev.crain.bjteprobe.code.ir.Var;
import dev.crain.bjteprobe.codequery.JavaBeans;
import dev.crain.bjteprobe.codequery.LiveCode;
import dev.crain.bjteprobe.codequery.LiveCodeContributor;
import dev.crain.bjteprobe.core.Symbol;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * The {@code jackson} domain's {@code ignoreDeadCode} rules (what a library calls by reflection is the library's
 * domain's rule), found through {@code META-INF/services/dev.crain.bjteprobe.codequery.LiveCodeContributor} and run
 * where the {@code jackson} domain is in scope, or a domain that includes it ({@code spring}).
 *
 * <p><b>A type Jackson reads or writes</b> ({@link #bound}): Jackson makes it (any constructor, a {@code @JsonCreator}
 * factory, a static {@code valueOf}/{@code fromString}), calls its setters, getters and record accessors and any method
 * a Jackson annotation marks, and whatever then runs on the object (a map key's {@code toString}); so it is made whole,
 * with its application subtypes (a polymorphic reader's), and so are its properties' types, the type arguments of their
 * signatures ({@code List<LDto>}) and its fields' types ({@link JavaBeans}). Which types those are, the library that
 * hands them to Jackson says, through {@link #bound}: the spring domain passes a handler's {@code @RequestBody} and
 * response types. Jackson's own: a class literal given to a mapper
 * ({@code mapper.readValue(json, Dto.class)}), and a {@code TypeReference}'s type argument.
 *
 * <p><b>Classes Jackson makes by annotation:</b> each class value of {@code @JsonSerialize}, {@code @JsonDeserialize}
 * ({@code using}, {@code as}, {@code builder}, ...), {@code @JsonSubTypes}, {@code @JsonTypeIdResolver},
 * {@code @JsonNaming}, ... on a reached class or its members is made (every method of it reached); and the nested
 * classes of a Boot {@code @JsonComponent} ({@code @JacksonComponent} on Boot 4), which Boot's module makes.
 */
public final class JacksonLiveCode implements LiveCodeContributor {
    @Override
    public String domain() {
        return JacksonSchema.DOMAIN;
    }

    @Override
    public void contribute(LiveCode.Round round) {
        Set<String> classAnnotations = names(round, JacksonVocabulary.CLASS_ANNOTATIONS);
        Set<String> components = round.names(JacksonVocabulary.JSON_COMPONENT);
        Set<String> typeReferences = round.names(JacksonVocabulary.TYPE_REFERENCE);
        for (TypeName name : round.classesSince()) {
            Optional<TypeInfo> found = round.index().type(name);
            if (found.isEmpty()) {
                continue;
            }
            TypeInfo type = found.get();
            for (AnnotationInfo annotation : annotations(type)) {
                if (classAnnotations.contains(annotation.type().binaryName())) {
                    annotation.values().values().forEach(value -> classes(value, round));
                }
            }
            if (type.annotations().stream().anyMatch(annotation -> components.contains(annotation.type().binaryName()))) {
                round.index().applicationTypes().stream().filter(info -> info.nesting().outer().filter(name::equals).isPresent())
                        .forEach(info -> round.made(info.name()));
            }
            type.genericSuperclass().filter(superclass -> superclass instanceof GenericType.Declared declared
                    && typeReferences.contains(declared.name().binaryName())).ifPresent(superclass ->
                            ((GenericType.Declared) superclass).arguments().forEach(argument -> bound(round, argument)));
        }
        Set<String> mappers = names(round, JacksonVocabulary.MAPPERS);
        for (MethodRef method : round.reachedSince()) {
            round.index().body(method).ifPresent(body -> mapperCalls(body, mappers, round));
        }
    }

    /**
     * A type Jackson reads or writes, as a library that uses Jackson hands it over (spring's message converters): what
     * Jackson runs of it, and of the types its properties hold, is reached.
     */
    public static void bound(LiveCode.Round round, GenericType type) {
        Set<String> members = names(round, JacksonVocabulary.MEMBER_ANNOTATIONS);
        JavaBeans.bind(round, type, method -> creator(method) || method.annotations().stream().anyMatch(annotation -> members.contains(annotation.type().binaryName())));
    }

    /** {@link #bound(LiveCode.Round, GenericType)} for an erased type. */
    public static void bound(LiveCode.Round round, TypeName type) {
        bound(round, GenericType.raw(type));
    }

    /** A static factory Jackson finds by name: {@code valueOf(x)}, or {@code fromString(s)}. */
    private static boolean creator(MethodInfo method) {
        return method.isStatic() && method.params().size() == 1 && (method.name().equals("valueOf") || method.name().equals("fromString"));
    }

    private static void mapperCalls(Body body, Set<String> mappers, LiveCode.Round round) {
        for (Block block : body.blocks()) {
            for (Stmt statement : block.statements()) {
                Expr expr = statement instanceof Stmt.Assign assign ? assign.expr() : statement instanceof Stmt.Eval eval ? eval.expr() : null;
                if (expr instanceof Expr.Invoke call && mappers.contains(call.method().owner().binaryName())) {
                    for (Var argument : call.args()) {
                        if (body.definition(argument).orElse(null) instanceof Expr.ClassConst constant) {
                            JvmType type = constant.type();
                            while (type instanceof JvmType.Array array) {
                                type = array.component();
                            }
                            if (type instanceof JvmType.Reference reference) {
                                bound(round, reference.name());
                            }
                        }
                    }
                }
            }
        }
    }

    private static List<AnnotationInfo> annotations(TypeInfo type) {
        List<AnnotationInfo> all = new ArrayList<>(type.annotations());
        for (MethodInfo method : type.methods()) {
            all.addAll(method.annotations());
            for (ParamInfo param : method.params()) {
                all.addAll(param.annotations());
            }
        }
        for (FieldInfo field : type.fields()) {
            all.addAll(field.annotations());
        }
        return all;
    }

    private static void classes(AnnotationValue value, LiveCode.Round round) {
        switch (value) {
            case AnnotationValue.ClassLit literal -> {
                if (literal.type() instanceof JvmType.Reference reference && round.index().origin(reference.name()) == Origin.APPLICATION) {
                    round.made(reference.name());
                }
            }
            case AnnotationValue.Nested nested -> nested.annotation().values().values().forEach(each -> classes(each, round));
            case AnnotationValue.Arr array -> array.values().forEach(each -> classes(each, round));
            default -> {
            }
        }
    }

    private static Set<String> names(LiveCode.Round round, List<? extends Symbol> symbols) {
        Set<String> names = new HashSet<>();
        symbols.forEach(symbol -> names.addAll(round.names(symbol)));
        return names;
    }
}
