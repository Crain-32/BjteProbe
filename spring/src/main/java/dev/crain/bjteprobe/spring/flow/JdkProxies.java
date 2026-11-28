package dev.crain.bjteprobe.spring.flow;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.core.Scan;
import dev.crain.bjteprobe.dataflow.Val;
import dev.crain.bjteprobe.spring.annotations.AnnotationFacts;
import dev.crain.bjteprobe.spring.vocabulary.SpringAop;
import java.lang.reflect.AccessFlag;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * JDK proxies as dataflow sees them: a {@code Proxy.newProxyInstance(loader, interfaces, handler)} call, and the
 * {@code InvocationHandler#invoke} every call on the proxy runs. What {@code targets(c)} ({@link Proxies}) and the
 * bean-aware call resolution of {@link SpringFlow}'s summaries ({@link BeanAwareResolver}) share, so both reach the
 * same handler.
 */
final class JdkProxies {
    private static final String INVOKE = "(Ljava/lang/Object;Ljava/lang/reflect/Method;[Ljava/lang/Object;)Ljava/lang/Object;";

    private final CodeIndex index;
    private final Set<String> proxyNames;
    private final Set<String> handlerNames;

    JdkProxies(CodeIndex index, Scan scan) {
        this.index = index;
        this.proxyNames = AnnotationFacts.names(SpringAop.PROXY, scan);
        this.handlerNames = AnnotationFacts.names(SpringAop.INVOCATION_HANDLER, scan);
    }

    /** Whether a value is what {@code Proxy.newProxyInstance} returns. */
    boolean isCreation(Val value) {
        return value instanceof Val.Call call && call.method().name().equals("newProxyInstance") && proxyNames.contains(call.method().owner().binaryName());
    }

    /**
     * What a JDK proxy runs: {@code InvocationHandler#invoke} of the handler {@code Proxy.newProxyInstance} was given,
     * an object made there or else any application implementation.
     */
    List<MethodRef> handlers(Val.Call creation) {
        Val handler = creation.args().size() > 2 ? creation.args().get(2) : null;
        Set<TypeName> types = new TreeSet<>();
        if (handler instanceof Val.Obj object) {
            types.add(object.type());
        } else if (handler instanceof Val.OneOf oneOf) {
            oneOf.options().stream().filter(Val.Obj.class::isInstance).forEach(option -> types.add(((Val.Obj) option).type()));
        }
        if (types.isEmpty()) {
            handlerNames.forEach(name -> types.addAll(index.hierarchy().applicationSubtypes(TypeName.of(name))));
        }
        TreeSet<MethodRef> targets = new TreeSet<>();
        for (TypeName type : types) {
            index.type(type).filter(info -> !info.isInterface() && !info.is(AccessFlag.ABSTRACT)).flatMap(info -> info.methods().stream()
                    .filter(method -> method.ref().name().equals("invoke") && method.hasCode() && method.ref().descriptor().equals(INVOKE))
                    .findFirst()).ifPresent(method -> targets.add(method.ref()));
        }
        return List.copyOf(targets);
    }
}
