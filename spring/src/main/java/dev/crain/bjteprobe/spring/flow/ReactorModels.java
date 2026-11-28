package dev.crain.bjteprobe.spring.flow;

import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.dataflow.CallEffect;
import dev.crain.bjteprobe.dataflow.Containers;
import dev.crain.bjteprobe.dataflow.Dataflow;
import dev.crain.bjteprobe.dataflow.MethodModel;
import dev.crain.bjteprobe.dataflow.Val;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Reactor's Mono and Flux as containers of the values they will emit: building them, mapping over them (applying
 * the function through summaries), and blocking on them. The API used here is the same across Reactor 3.4 to 3.8
 * (Boot 2.7 to 4.x), so the names need no vocabulary.
 */
public final class ReactorModels {
    private static final String MONO = "reactor.core.publisher.Mono";
    private static final String FLUX = "reactor.core.publisher.Flux";

    private ReactorModels() {
    }

    public static List<MethodModel> all() {
        List<MethodModel> models = new ArrayList<>();
        for (String kind : List.of(MONO, FLUX)) {
            models.add(MethodModel.of(kind, Set.of("just"), (call, context) -> returning(container(kind, mergeAll(call.args())))));
            models.add(MethodModel.of(kind, Set.of("map"), (call, context) -> call.receiver().map(receiver -> returning(container(kindOf(receiver, kind),
                    context.call(call.args().getFirst(), List.of(Containers.elements(receiver)), call.site())))).orElse(Optional.empty())));
            models.add(MethodModel.of(kind, Set.of("flatMap", "concatMap", "flatMapMany", "switchMap"),
                    (call, context) -> call.receiver().map(receiver -> returning(container(call.method().name().equals("flatMapMany") ? FLUX
                            : kindOf(receiver, kind), Containers.elements(context.call(call.args().getFirst(),
                            List.of(Containers.elements(receiver)), call.site()))))).orElse(Optional.empty())));
            models.add(MethodModel.of(kind, Set.of("filter", "doOnNext", "doOnSuccess", "doOnError", "doOnEach", "log", "cache",
                    "onErrorResume", "timeout", "retry", "subscribeOn", "publishOn", "distinct", "take", "skip"),
                    (call, context) -> call.receiver().map(ReactorModels::returning).orElse(Optional.empty())));
            models.add(MethodModel.of(kind, Set.of("defaultIfEmpty"), (call, context) -> call.receiver().map(receiver -> returning(container(
                    kindOf(receiver, kind), Dataflow.merge(Containers.elements(receiver), call.args().getFirst()))))
                    .orElse(Optional.empty())));
            models.add(MethodModel.of(kind, Set.of("switchIfEmpty"), (call, context) -> call.receiver().map(receiver -> returning(container(
                    kindOf(receiver, kind), Dataflow.merge(Containers.elements(receiver),
                            Containers.elements(call.args().getFirst()))))).orElse(Optional.empty())));
            models.add(MethodModel.of(kind, Set.of("block", "blockFirst", "blockLast"), (call, context) -> call.receiver()
                    .map(receiver -> returning(Containers.elements(receiver))).orElse(Optional.empty())));
        }
        models.add(MethodModel.of(MONO, Set.of("justOrEmpty"), (call, context) -> returning(container(MONO,
                call.args().getFirst() instanceof Val.Container optional ? Containers.elements(optional) : call.args().getFirst()))));
        models.add(MethodModel.of(MONO, Set.of("fromCallable", "fromSupplier"), (call, context) -> returning(container(MONO,
                context.call(call.args().getFirst(), List.of(), call.site())))));
        models.add(MethodModel.of(FLUX, Set.of("fromIterable", "fromStream", "fromArray"), (call, context) -> returning(container(FLUX,
                Containers.elements(call.args().getFirst())))));
        models.add(MethodModel.of(FLUX, Set.of("collectList"), (call, context) -> call.receiver().map(receiver -> returning(container(MONO,
                Containers.of("java.util.List", Containers.elements(receiver))))).orElse(Optional.empty())));
        models.add(MethodModel.of(FLUX, Set.of("next", "single", "last", "elementAt"), (call, context) -> call.receiver()
                .map(receiver -> returning(container(MONO, Containers.elements(receiver)))).orElse(Optional.empty())));
        return models;
    }

    /** Mono stays Mono and Flux stays Flux, whichever type the call site names. */
    private static String kindOf(Val receiver, String fallback) {
        return receiver instanceof Val.Container container && (container.kind().binaryName().equals(MONO) || container.kind().binaryName().equals(FLUX))
                ? container.kind().binaryName()
                : fallback;
    }

    private static Val mergeAll(List<Val> args) {
        Val all = null;
        for (Val arg : args) {
            all = Dataflow.merge(all, arg instanceof Val.ArrayOf array ? Containers.elements(array) : arg);
        }
        return all != null ? all : new Val.Opaque("empty", new java.util.TreeSet<>());
    }

    private static Val.Container container(String kind, Val element) {
        return new Val.Container(TypeName.of(kind), Optional.empty(), Optional.of(element));
    }

    private static Optional<CallEffect> returning(Val value) {
        return Optional.of(CallEffect.returning(value));
    }
}
