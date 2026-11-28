package dev.crain.bjteprobe.perfaudit;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.query.schema.Fn1;
import dev.crain.bjteprobe.query.schema.ListType;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.query.schema.SchemaProvider;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.util.List;

/**
 * The harness's own domain, {@code perfaudit}: one function returning a list, so the harness can time list selection
 * ({@code x[0]}, {@code x[0:1]}, the whole list), which no spring attribute returns. Only on the harness's class path.
 */
public final class AuditSchema implements SchemaProvider {
    /** {@code paramTypes(m)}: a method's parameter types, as Java writes their simple names. */
    static final Fn1<MethodRef, List<String>> PARAM_TYPES = Fn1.of("paramTypes", ListType.of(Prim.STRING), "method", CodeTypes.METHOD,
            (method, context) -> Fact.of(MethodTypeDesc.ofDescriptor(method.descriptor()).parameterList().stream().map(ClassDesc::displayName).toList()));

    @Override
    public void contribute(Schema.Builder schema) {
        schema.domain("perfaudit").function(PARAM_TYPES);
    }
}
