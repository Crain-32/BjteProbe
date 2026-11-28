package dev.crain.bjteprobe.classfile;

import dev.crain.bjteprobe.code.AnnotationInfo;
import dev.crain.bjteprobe.code.FieldInfo;
import dev.crain.bjteprobe.code.GenericType;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.Nesting;
import dev.crain.bjteprobe.code.ParamInfo;
import dev.crain.bjteprobe.code.RecordComponent;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.testkit.TreeText;
import java.lang.reflect.AccessFlag;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/** Renders types as deterministic text for golden files. */
final class IndexDump {
    private IndexDump() {
    }

    static void type(TreeText out, TypeInfo type) {
        String header = String.format(Locale.ROOT, "%s %s%s %s %s major %d (%s)", type.kind().name().toLowerCase(Locale.ROOT),
                type.name(), typeParameters(type.typeParameters()), flags(type.flags()), type.language().name().toLowerCase(Locale.ROOT),
                type.classFileMajor(), type.source());
        out.nest(header, () -> {
            type.genericSuperclass().map(GenericType::render).or(() -> type.superclass().map(Object::toString))
                    .ifPresent(superclass -> out.line("extends " + superclass));
            List<String> interfaces = type.genericInterfaces().isEmpty()
                    ? type.interfaces().stream().map(Object::toString).toList()
                    : type.genericInterfaces().stream().map(GenericType::render).toList();
            if (!interfaces.isEmpty()) {
                out.line("implements " + String.join(", ", interfaces));
            }
            if (!type.permittedSubclasses().isEmpty()) {
                out.line("permits " + type.permittedSubclasses().stream().map(Object::toString).collect(Collectors.joining(", ")));
            }
            if (type.nesting() != Nesting.TOP_LEVEL) {
                Nesting nesting = type.nesting();
                out.line("nested in %s as %s, static %s, enclosing %s#%s, nest host %s", nesting.outer().map(Object::toString).orElse("-"),
                        nesting.simpleName().orElse("(anonymous)"), nesting.isStatic(),
                        nesting.enclosingClass().map(Object::toString).orElse("-"),
                        nesting.enclosingMethod().map(Object::toString).orElse("-"), nesting.nestHost().map(Object::toString).orElse("-"));
            }
            annotations(out, type.annotations());
            for (RecordComponent component : type.recordComponents()) {
                out.nest("component " + component.name() + " " + component.genericType().map(GenericType::render).orElse(component.type().render()),
                        () -> annotations(out, component.annotations()));
            }
            for (FieldInfo field : type.fields()) {
                out.nest("field " + field.name() + " " + field.genericType().map(GenericType::render).orElse(field.type().render())
                        + " " + flags(field.flags()) + field.constantValue().map(value -> " = " + value).orElse(""), () -> annotations(out, field.annotations()));
            }
            for (MethodInfo method : type.methods()) {
                method(out, method);
            }
        });
    }

    static void method(TreeText out, MethodInfo method) {
        String generic = method.genericReturnType().map(GenericType::render).orElse(method.returnType().render());
        out.nest("method " + method.key() + typeParameters(method.typeParameters()) + " " + flags(method.flags())
                + (method.hasCode() ? "" : " no-code") + " returns " + generic
                + method.annotationDefault().map(value -> " default " + value.render()).orElse(""), () -> {
            annotations(out, method.annotations());
            for (ParamInfo param : method.params()) {
                out.nest("param " + param.name().orElse("?") + " (" + param.nameSource() + ") "
                        + param.genericType().map(GenericType::render).orElse(param.type().render()), () -> annotations(out, param.annotations()));
            }
            if (!method.exceptions().isEmpty()) {
                out.line("throws " + method.exceptions().stream().map(Object::toString).collect(Collectors.joining(", ")));
            }
        });
    }

    private static void annotations(TreeText out, List<AnnotationInfo> annotations) {
        annotations.forEach(annotation -> out.line(annotation.render() + (annotation.runtimeVisible() ? "" : " (class retention)")));
    }

    private static String typeParameters(List<GenericType.Parameter> parameters) {
        return parameters.isEmpty() ? "" : parameters.stream().map(GenericType.Parameter::render).collect(Collectors.joining(", ", "<", ">"));
    }

    static String flags(Set<AccessFlag> flags) {
        return flags.stream().map(flag -> flag.name().toLowerCase(Locale.ROOT)).sorted().collect(Collectors.joining(" ", "[", "]"));
    }
}
