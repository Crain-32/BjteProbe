package dev.crain.bjteprobe.codequery;

import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.query.schema.SchemaProvider;
import dev.crain.bjteprobe.query.schema.SettingDef;

/**
 * The code built-in: code as queries see it, apart from any library's knowledge. The relations {@code type},
 * {@code method} and {@code field} ({@link CodeFacts}, over {@link CodeTypes}), what navigation reaches from them (a
 * method's parameters, the calls and field accesses in its code, its callers: {@link CodeUses}), the {@code scope} setting that decides
 * which classes they list ({@link CodeScope}), what comparing a type, method or field with a reference means
 * ({@link CodeMatchers}), the {@code callDepth} setting, how deeply dataflow over the code follows calls
 * ({@link #CALL_DEPTH}), and the {@code flowDepth} setting, how deeply {@code flow} reads objects nested in objects made
 * at the same place ({@link #FLOW_DEPTH}), and the {@code ignoreDeadCode} setting, whether code the analysis can't show
 * runs is left out ({@link Schema#IGNORE_DEAD_CODE}, defined where the Java {@code Settings} can name it), and the
 * function {@code reaches(a, b)}, whether a method's code may reach another through calls ({@link CodeFunctions}),
 * with the dispatch a domain in scope contributes ({@link DispatchContributor}).
 *
 * <p>It registers on the schema builder itself, not under a domain: with the language and the Java built-ins, these
 * are the primitives every query has without {@code with domain}. None of it is Spring knowledge; it reads class
 * files. What a domain attaches to it stays in that domain: the spring domain's {@code t.annotation} navigation, its
 * {@code has}, and its {@code Beans} scope word ({@link CodeScope#define}).
 */
public final class CodeSchema implements SchemaProvider {
    /**
     * How deeply dataflow follows nested calls: method summaries nest this deep, and {@code flow} walks this many
     * callers up from where a value is used. It bounds calls, not the scan. The dataflow engine's precision, which
     * knows nothing of Spring, so a built-in, global as {@code scope} is: {@code with callDepth 13 { ... }} needs no
     * domain, though {@code flow} itself is the spring domain's. Here, beside the code built-in, since the
     * {@code dataflow} module has no query side of its own.
     */
    public static final SettingDef<Long> CALL_DEPTH = SettingDef.atLeast("callDepth", 8, 0);

    /**
     * How deeply {@code flow} reads objects of one allocation site nested in each other on a path (a tree a constructor
     * builds, each node with new values, so none repeats): past it, the walk stops there with a {@code FLOW_CUT} that
     * names the setting, and the result is partial. A cycle (an owner's pet's owner) ends whatever it is: an object met
     * again inside itself isn't read again. At least 1, default 16 (dataflow's {@code FlowSearch.FLOW_DEPTH}). The
     * dataflow engine's precision, as {@code callDepth} is, so a built-in beside it, global and needing no domain:
     * {@code with flowDepth 32 { flow ... }}.
     */
    public static final SettingDef<Long> FLOW_DEPTH = SettingDef.atLeast("flowDepth", 16, 1);

    @Override
    public void contribute(Schema.Builder schema) {
        // ignoreDeadCode is defined in the query module, where the Java Settings name it, and is an engine setting as
        // these are.
        schema.setting(CodeScope.SETTING).setting(CALL_DEPTH).setting(FLOW_DEPTH).setting(Schema.IGNORE_DEAD_CODE)
                .relation(CodeFacts.TYPE).relation(CodeFacts.METHOD).relation(CodeFacts.FIELD)
                .strategy(CodeFacts.TYPES).strategy(CodeFacts.METHODS).strategy(CodeFacts.FIELDS)
                .matcher(CodeMatchers.TYPE).matcher(CodeMatchers.METHOD).matcher(CodeMatchers.FIELD)
                // reaches(a, b): the call graph, walked once per start (CodeFunctions).
                .function(CodeFunctions.REACHES)
                // Reached by navigation only (m.parameters, m.calls, f.reads), registered so a definition's parameter may name them.
                .type(CodeTypes.PARAMETER).type(CodeTypes.CALL_SITE).type(CodeTypes.FIELD_ACCESS)
                .type(CodeTypes.NAME_SOURCE.type()).type(CodeTypes.CALL_KIND.type()).type(CodeTypes.RECEIVER.type())
                .type(CodeTypes.ACCESS_KIND.type());
    }
}
