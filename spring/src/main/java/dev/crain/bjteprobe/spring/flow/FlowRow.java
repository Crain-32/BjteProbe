package dev.crain.bjteprobe.spring.flow;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.ir.FieldRef;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.Builtins;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.Prim;

/**
 * A row of {@code flow}: one way the subject may get from {@code start} to {@code end}.
 *
 * @param start  the source the subject came out of; with only a sink, the method whose code shows it reaching the sink
 * @param end    the sink; with only a source, where the value leaves analysed code (a method nothing models, a method
 *               returning it to no caller here, or one storing it in a field)
 * @param param  the sink's parameter, or -1 for a return or a field
 * @param at     where in that value the subject is: {@code arg1}, {@code arg0.salary}, {@code return[].salary}
 * @param kind   {@code DIRECT} (a copy), {@code DERIVED} (computed from it) or {@code CUT} (seen only where the analysis
 *               stopped)
 * @param field  the subject's field: the one written, or one of the class's
 * @param site   the call (or method) where the value ends
 * @param via    the method whose code connects them: where the subject was found reaching the end
 * @param origin what the subject was read from, in {@code via}'s terms: {@code p0(entry)}, {@code Repo#find()@...}
 */
public record FlowRow(MethodRef start, MethodRef end, long param, String at, String kind, FieldRef field, Location site, MethodRef via,
        String origin) {
    public static final EntityType<FlowRow> TYPE = EntityType.of("FlowRow", FlowRow.class, FlowRow::render);
    public static final Attr<FlowRow, MethodRef> START = TYPE.attr("start", CodeTypes.METHOD, FlowRow::start);
    public static final Attr<FlowRow, MethodRef> END = TYPE.attr("end", CodeTypes.METHOD, FlowRow::end);
    public static final Attr<FlowRow, Long> PARAM = TYPE.attr("param", Prim.INT, FlowRow::param);
    public static final Attr<FlowRow, String> AT = TYPE.attr("at", Prim.STRING, FlowRow::at);
    public static final Attr<FlowRow, String> KIND = TYPE.attr("kind", Prim.STRING, FlowRow::kind);
    public static final Attr<FlowRow, FieldRef> FIELD = TYPE.attr("field", CodeTypes.FIELD, FlowRow::field);
    public static final Attr<FlowRow, Location> SITE = TYPE.attr("site", Builtins.LOCATION, FlowRow::site);
    public static final Attr<FlowRow, MethodRef> VIA = TYPE.attr("via", CodeTypes.METHOD, FlowRow::via);
    public static final Attr<FlowRow, String> ORIGIN = TYPE.attr("origin", Prim.STRING, FlowRow::origin);

    /** {@code start -> end param n at arg1 DIRECT}: what a bare {@code flow} statement shows of a row. */
    public String render() {
        return CodeTypes.render(start) + " -> " + CodeTypes.render(end) + (param >= 0 ? " param " + param : "") + " at " + at + " " + kind;
    }
}
