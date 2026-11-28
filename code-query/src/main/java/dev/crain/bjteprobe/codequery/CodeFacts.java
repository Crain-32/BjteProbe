package dev.crain.bjteprobe.codequery;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.FieldInfo;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.ir.FieldRef;
import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.query.schema.Extraction;
import dev.crain.bjteprobe.query.schema.FactStrategy;
import dev.crain.bjteprobe.query.schema.RelationDef;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.BiConsumer;

/**
 * The code relations: the classes in scope ({@code type}), their methods and constructors ({@code method}) and their
 * fields ({@code field}). Which classes is the {@code scope} setting's ({@link CodeScope}): the application's by
 * default, the whole classpath under {@code All}. Each relation has a strategy of its own, so listing the classes
 * of {@code All} doesn't read every class file the way listing their methods must.
 */
public final class CodeFacts {
    public static final RelationDef<TypeName> TYPE = RelationDef.of("type", CodeTypes.TYPE);
    /** Declared methods and constructors, in class file order; not static initialisers, bridges or other compiler-made methods. */
    public static final RelationDef<MethodRef> METHOD = RelationDef.of("method", CodeTypes.METHOD);
    /** Declared fields, in class file order. */
    public static final RelationDef<FieldRef> FIELD = RelationDef.of("field", CodeTypes.FIELD);

    static final FactStrategy TYPES = FactStrategy.of("code.types", Applicability.ALWAYS, List.of(TYPE), List.of(CodeScope.SETTING),
            extraction -> eachType(extraction, false, (type, info) -> extraction.add(TYPE, Fact.of(type))));

    static final FactStrategy METHODS = FactStrategy.of("code.methods", Applicability.ALWAYS, List.of(METHOD), List.of(CodeScope.SETTING),
            extraction -> eachType(extraction, true, (type, info) -> {
                for (MethodInfo method : info.orElseThrow().methods()) {
                    if (CodeTypes.listed(method)) {
                        extraction.add(METHOD, Fact.of(method.ref()));
                    }
                }
            }));

    static final FactStrategy FIELDS = FactStrategy.of("code.fields", Applicability.ALWAYS, List.of(FIELD), List.of(CodeScope.SETTING),
            extraction -> eachType(extraction, true, (type, info) -> {
                for (FieldInfo field : info.orElseThrow().fields()) {
                    extraction.add(FIELD, Fact.of(CodeTypes.field(type, field)));
                }
            }));

    private CodeFacts() {
    }

    /**
     * Each class in scope, read when {@code read} (a class that can't be read is left out, and the rows are partial),
     * after a diagnostic for anything the scope names that the classpath doesn't have. For any relation that lists
     * the classes in scope, as the code relations do; its strategy must declare {@link CodeScope#SETTING}.
     */
    public static void eachType(Extraction extraction, boolean read, BiConsumer<TypeName, Optional<TypeInfo>> each) {
        Optional<CodeIndex> index = extraction.scan().facet(CodeIndex.class);
        if (index.isEmpty()) {
            extraction.diagnose(Diagnostic.warning("NO_CODE_INDEX", "The scan has no code index, so it lists no code", Location.NOWHERE));
            extraction.partial();
            return;
        }
        CodeScope scope = extraction.setting(CodeScope.SETTING);
        for (String unmatched : scope.unmatched(index.get())) {
            extraction.diagnose(Diagnostic.warning("SCOPE_UNMATCHED", "The scope names " + unmatched + ", but the classpath has no class there",
                    Location.NOWHERE));
        }
        List<TypeName> unreadable = new ArrayList<>();
        for (TypeName type : scope.types(index.get(), extraction)) {
            // A cancellation check site: each class in scope. Under scope All the code relations read the whole
            // classpath, which is one strategy's extraction: without this check it would be the longest stretch a
            // cancel waits for.
            dev.crain.bjteprobe.core.Cancellation.check();
            Optional<TypeInfo> info = read ? index.get().type(type) : Optional.empty();
            if (read && info.isEmpty()) {
                unreadable.add(type);
                continue;
            }
            each.accept(type, info);
        }
        if (!unreadable.isEmpty()) {
            extraction.diagnose(Diagnostic.warning("UNREADABLE_CLASSES", unreadable.size() + " classes in scope can't be read, so their members "
                    + "are missing; the first is " + unreadable.getFirst(), Location.NOWHERE));
            extraction.partial();
        }
    }
}
