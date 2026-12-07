package dev.crain.bjteprobe.dataflow;

import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.code.ir.Block;
import dev.crain.bjteprobe.code.ir.Body;
import dev.crain.bjteprobe.code.ir.Expr;
import dev.crain.bjteprobe.code.ir.FieldRef;
import dev.crain.bjteprobe.code.ir.Phi;
import dev.crain.bjteprobe.code.ir.Stmt;
import dev.crain.bjteprobe.code.ir.Terminator;
import dev.crain.bjteprobe.code.ir.Var;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Tri;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Intraprocedural dataflow over a lifted {@link Body}, in the style of sparse conditional constant propagation:
 * only blocks reachable from the entry are evaluated, and a branch whose condition is a known constant makes only
 * one successor reachable. Passes run in reverse postorder until nothing changes.
 *
 * <p>Bounds, so every method reaches a fixpoint:
 * <ul>
 *   <li>a merge of more than {@link #MAX_OPTIONS} alternatives becomes {@link Val.Opaque};</li>
 *   <li>a phi that has changed more than {@link #WIDEN_AFTER} times is widened to {@link Val.Opaque};</li>
 *   <li>the parts of a value nested deeper than {@link #MAX_DEPTH}, or as deep as needed to keep it within
 *       {@link #MAX_SIZE} parts, become {@link Val.Cut}, keeping the top.</li>
 * </ul>
 * Each keeps the {@link Source}s of what it replaces.
 *
 * <p>The heap is flow-insensitive and keyed by allocation site: arrays track what is stored at constant indices
 * (varargs), and objects what is stored in each field, by this method or by the calls it makes ({@link Calls}
 * report their writes). Reading a field of an allocated object gives what was stored, merged with what its
 * constructor put there.
 *
 * <p>A slot of an object or array that escapes into a lambda, or into a call that may write it, is not fixed
 * ({@link Escapes}). The method's escapes are found as it goes: a lambda or method reference capturing a value its code
 * may write into ({@link Calls#captured}), a call nothing answers given it (one that only reads it,
 * {@link Escapes#readsReceiver}, aside), a call whose summary says it escapes there ({@link CallEffect#escapes}), and a
 * store of it into an object or array the method didn't allocate, or a static field. Each escaping value makes the
 * allocations it is or holds escape ({@link Escapes#reach}), for the whole method (the heap is flow-insensitive), and a
 * read of their slots is an unfixed opaque value saying why: {@code String[]{0: "/a/**"}[0] not fixed:
 * Probe#patternElement captures it in Probe#lambda$patternElement$0(String[]), which stores into its elements}. The set
 * is found again each pass, and only grows after {@link #MONOTONE_AFTER} passes, so the fixpoint still ends.
 */
public final class Dataflow {
    /** The most alternatives a {@link Val.OneOf} holds. */
    public static final int MAX_OPTIONS = 8;
    /** How many times a phi, an array or an object's field may change before it is widened to {@link Val.Opaque}. */
    public static final int WIDEN_AFTER = 3;
    /** The deepest a value may nest ({@link Val#depth()}). */
    public static final int MAX_DEPTH = 16;
    /** The most parts a value may have, counting shared parts each time. */
    public static final int MAX_SIZE = 256;
    private static final int MAX_PASSES = 100;
    /** How a store into an object the method didn't allocate starts its escape's reason ({@link Summaries} reads it). */
    static final String STORES = "stores it in ";
    /** The reason of a value thrown out of the method ({@link #thrownOut}): {@link Summaries} reads it, as it reads a return. */
    static final String THROWN_OUT = "throws it to its caller, whose handler may write into it";

    private record ArrayState(SortedMap<Integer, Val> elements, Optional<Val> anyIndex) {
    }

    private final Body body;
    private final List<Val> params;
    private final Calls calls;
    private final Map<Var, Val> values = new HashMap<>();
    private final Map<Var, Integer> phiChanges = new HashMap<>();
    private final Map<Site, Integer> arrayChanges = new HashMap<>();
    /** Variables assigned a new array, by allocation site: stores find their array even if its value was cut. */
    private final Map<Var, Site> allocations = new HashMap<>();
    private final Set<Integer> executable = new TreeSet<>();
    private final Set<Long> edges = new HashSet<>();
    private Map<Site, ArrayState> arrays = new HashMap<>();
    private Map<Site, ArrayState> nextArrays = new HashMap<>();
    private Map<Site, SortedMap<String, Val>> objects = new HashMap<>();
    private Map<Site, SortedMap<String, Val>> nextObjects = new HashMap<>();
    private final Map<String, Integer> fieldChanges = new HashMap<>();
    /**
     * The allocation sites that escaped, with why: what a read of one of their slots says. Found again each
     * pass from that pass's values, as they are (a first pass's are rough: its element reads don't see the stores yet);
     * past {@link #MONOTONE_AFTER} passes it only grows, so the fixpoint still ends.
     */
    private Map<Site, String> unfixed = new HashMap<>();
    private static final int MONOTONE_AFTER = 20;
    /** The values this pass let escape, with why (a phrase whose subject is this method). */
    private Map<Val, String> escapes = new java.util.LinkedHashMap<>();
    /**
     * The values this pass threw out of the method, where no handler of its own catches them: they escape to the caller
     * (its summary keeps those that reach it), not in this method's heap, which the throw ends.
     */
    private Map<Val, String> thrownOut = new java.util.LinkedHashMap<>();
    private final List<Diagnostic> diagnostics = new ArrayList<>();
    private boolean changed;
    /** What changed in the current pass, for the NO_FIXPOINT diagnostic. */
    private final List<String> changes = new ArrayList<>();
    private Val returned;
    private List<CallFact> callFacts = new ArrayList<>();
    private List<FieldWrite> writes = new ArrayList<>();

    private Dataflow(Body body, List<Val> params, Calls calls) {
        this.body = body;
        this.params = List.copyOf(params);
        this.calls = calls;
    }

    /** Analyses {@code body} with unknown parameters and no call models. */
    public static Flow analyze(Body body) {
        return analyze(body, entryValues(body), Calls.UNKNOWN);
    }

    /**
     * Analyses {@code body} starting from {@code params} (one per {@link Body#params()}, {@code this} first for
     * instance methods), asking {@code calls} what calls return.
     */
    public static Flow analyze(Body body, List<Val> params, Calls calls) {
        if (params.size() != body.params().size()) {
            throw new IllegalArgumentException(body.method() + " takes " + body.params().size() + " values, got " + params.size());
        }
        return new Dataflow(body, params, calls).run();
    }

    /** {@code this} (for instance methods) and one {@link Val.Param} per declared parameter, named where known. */
    public static List<Val> entryValues(Body body) {
        int declared = JvmType.parameters(body.method().descriptor()).size();
        boolean instance = body.params().size() == declared + 1;
        List<Val> entry = new ArrayList<>();
        for (int i = 0; i < body.params().size(); i++) {
            if (instance && i == 0) {
                entry.add(new Val.This());
            } else {
                int index = instance ? i - 1 : i;
                entry.add(new Val.Param(index, Optional.ofNullable(body.names().get(body.params().get(i)))));
            }
        }
        return entry;
    }

    // ---- Fixpoint ----

    private Flow run() {
        if (body.blocks().isEmpty()) {
            return new Flow(body, new TreeMap<>(), Optional.empty(), List.of(), List.of(), new TreeMap<>(), new TreeSet<>(),
                    body.diagnostics(), List.of());
        }
        for (int i = 0; i < params.size(); i++) {
            values.put(body.params().get(i), params.get(i));
        }
        for (Block block : body.blocks()) {
            for (Stmt statement : block.statements()) {
                if (statement instanceof Stmt.Assign assign && assign.expr() instanceof Expr.NewArray) {
                    allocations.put(assign.target(), site(assign));
                }
            }
        }
        executable.add(0);
        int passes = 0;
        do {
            changed = false;
            changes.clear();
            returned = null;
            callFacts = new ArrayList<>();
            writes = new ArrayList<>();
            escapes = new java.util.LinkedHashMap<>();
            thrownOut = new java.util.LinkedHashMap<>();
            nextArrays = new HashMap<>();
            nextObjects = new HashMap<>();
            for (Block block : body.blocks()) {
                if (executable.contains(block.id())) {
                    // A cancellation check site: each block of each pass, so a slow fixpoint stops within one block's work.
                    dev.crain.bjteprobe.core.Cancellation.check();
                    visit(block);
                }
            }
            Map<Site, ArrayState> widened = widenArrays(arrays, nextArrays);
            if (!widened.equals(arrays)) {
                arrays = widened;
                changed = true;
                changes.add("arrays");
            }
            Map<Site, SortedMap<String, Val>> widenedObjects = widenObjects(objects, nextObjects);
            if (!widenedObjects.equals(objects)) {
                objects = widenedObjects;
                changed = true;
                changes.add("objects");
            }
            escaped(passes >= MONOTONE_AFTER);
            passes++;
        } while (changed && passes < MAX_PASSES);
        if (changed) {
            diagnostics.add(Diagnostic.warning("NO_FIXPOINT", "Dataflow stopped after " + MAX_PASSES + " passes; still changing: "
                    + changes.stream().limit(3).toList(),
                    Location.member(body.method().owner().binaryName(), body.method().key().render())));
        }
        SortedMap<Var, Val> finalValues = new TreeMap<>(values);
        List<Diagnostic> all = new ArrayList<>(body.diagnostics());
        all.addAll(diagnostics);
        Map<Val, String> out = new java.util.LinkedHashMap<>(escapes);
        thrownOut.forEach(out::putIfAbsent);
        return new Flow(body, finalValues, Optional.ofNullable(returned), callFacts, writes, new TreeMap<>(objects), new TreeSet<>(executable),
                all, out.entrySet().stream().map(escape -> new CallEffect.Escape(escape.getKey(), escape.getValue())).toList());
    }

    /** Marks what this pass's escaping values are or hold as escaped, against the heap as it now is. */
    private void escaped(boolean grow) {
        Map<Site, String> next = new HashMap<>();
        if (grow) {
            next.putAll(unfixed);
        }
        if (escapes.isEmpty()) {
            if (!next.keySet().equals(unfixed.keySet())) {
                changed = true;
                changes.add("escaped " + next.keySet());
            }
            unfixed = next;
            return;
        }
        Map<Site, List<Val>> stored = new HashMap<>();
        arrays.forEach((site, state) -> {
            List<Val> elements = new ArrayList<>(state.elements().values());
            state.anyIndex().ifPresent(elements::add);
            stored.put(site, elements);
        });
        TreeMap<Site, SortedMap<String, Val>> heap = new TreeMap<>(objects);
        String who = StaticFields.who(body.method());
        for (Map.Entry<Val, String> escape : escapes.entrySet()) {
            if (!Escapes.mayHold(escape.getKey())) {
                continue;
            }
            for (Site site : Escapes.reach(escape.getKey(), heap, stored)) {
                next.putIfAbsent(site, who + " " + Escapes.through(escape.getValue(), escape.getKey(), site));
            }
        }
        if (!next.keySet().equals(unfixed.keySet())) {
            changed = true;
            changes.add("escaped " + next.keySet().stream().map(Site::render).sorted().toList());
        }
        unfixed = next;
    }

    /** {@code value} escapes, by {@code why} (a phrase whose subject is this method): what it is or holds is not fixed. */
    private void escape(Val value, String why) {
        if (Escapes.relevant(value)) {
            escapes.putIfAbsent(value, why);
        }
    }

    /** Whether a store into {@code base} is into objects this method's heap tracks: each one it may be was allocated. */
    private static boolean allocated(Val base) {
        return base instanceof Val.Obj || base instanceof Val.OneOf oneOf && oneOf.options().stream().allMatch(Val.Obj.class::isInstance);
    }

    private void visit(Block block) {
        for (Phi phi : block.phis()) {
            Val merged = null;
            for (Map.Entry<Integer, Var> input : phi.inputs().entrySet()) {
                if (edges.contains(edge(input.getKey(), block.id()))) {
                    merged = merge(merged, values.get(input.getValue()));
                }
            }
            if (merged != null) {
                setPhi(phi.target(), merged);
            }
        }
        for (Stmt statement : block.statements()) {
            execute(statement);
        }
        switch (block.terminator()) {
            case Terminator.Goto go -> follow(block.id(), go.target());
            case Terminator.Branch branch -> {
                Val left = values.get(branch.left());
                Val right = branch.right().map(values::get).orElse(null);
                if (left != null && (branch.right().isEmpty() || right != null)) {
                    Tri taken = Conditions.decide(branch.condition(), left, Optional.ofNullable(right));
                    if (taken != Tri.FALSE) {
                        follow(block.id(), branch.ifTrue());
                    }
                    if (taken != Tri.TRUE) {
                        follow(block.id(), branch.ifFalse());
                    }
                }
            }
            case Terminator.Switch sw -> {
                Val key = values.get(sw.key());
                if (key instanceof Val.Const constant && constant.value() instanceof Integer number) {
                    follow(block.id(), sw.cases().getOrDefault(number, sw.defaultTarget()));
                } else if (key != null) {
                    sw.cases().values().forEach(target -> follow(block.id(), target));
                    follow(block.id(), sw.defaultTarget());
                }
            }
            case Terminator.Return ret -> ret.value().map(values::get).ifPresent(value -> returned = cap(merge(returned, value)));
            case Terminator.Throw thrown -> {
                Val value = values.get(thrown.exception());
                if (value != null) {
                    thrown(cap(value), !block.exceptionSuccessors().isEmpty());
                }
            }
        }
        block.exceptionSuccessors().forEach(handler -> follow(block.id(), handler));
    }

    /**
     * A {@code throw}: an escape and a hand-off, so what the thrown object holds escapes. The handler that catches it
     * reads it as an opaque caught value ({@link Expr.Caught}), and may write into what it holds ({@code catch (Box b)
     * { b.arr[0] = "/b/**"; }}). Where a handler of this method may catch it ({@code local}), the thrown value escapes
     * here, so what it is or holds reads as not fixed after the catch. Either way, what it holds of its caller's values
     * (a parameter, {@code this}, a static, or what they lead to) escapes to the caller (the summary's
     * {@link CallEffect#escapes}), where a caller's handler may catch it: {@code thrower(p)} then {@code catch (Box b)
     * { b.arr[0] = .. }} unfixes the caller's {@code p}. A throw no handler of this method catches ends it, so nothing
     * after it here reads what the catcher writes. Were a throw neither, both would read {@code p[0]} as written, a
     * wrong TRUE.
     */
    private void thrown(Val value, boolean local) {
        if (local) {
            escape(value, "throws it, to a handler that may write into it");
        } else if (Escapes.relevant(value)) {
            // What this method made and threw, where its caller can reach it too (stored in a holder the caller gave, a
            // list, a map, returned), escapes to the caller with it: bothHolder(h) does h.paths = p; throw new Box(p),
            // and the caller's handler writes b.arr[0], which is h.paths[0]. The summary keeps the escape only where an
            // allocation it holds reaches the caller. Were only the caller's own values in it to escape, h.paths[0]
            // would read as written.
            thrownOut.putIfAbsent(value, THROWN_OUT);
        }
        List<Val> held = new ArrayList<>();
        callersIn(value, held, new HashSet<>(), 0);
        for (Val caller : held) {
            escape(caller, value.equals(caller) ? "throws it, to a handler that may write into it"
                    : "throws " + value.render() + ", which holds it, to a handler that may write into it");
        }
    }

    /** The caller's values {@code value} is or holds: what an object was made with or stored, an array's elements, options. */
    private void callersIn(Val value, List<Val> found, Set<Site> opened, int depth) {
        if (depth > MAX_DEPTH) {
            return;
        }
        switch (value) {
            case Val.Param ignored -> found.add(value);
            case Val.This ignored -> found.add(value);
            case Val.Static ignored -> found.add(value);
            case Val.Field ignored -> found.add(value);
            // What the dataflow merged or read past its bounds keeps its sources (throw new Box(g[0]), g a parameter; a
            // merge of more than eight values): a caller's value among them escapes with it.
            case Val.Opaque opaque -> {
                if (opaque.sources().stream().anyMatch(Dataflow::callers)) {
                    found.add(value);
                }
            }
            case Val.Cut cut -> {
                if (cut.sources().stream().anyMatch(Dataflow::callers)) {
                    found.add(value);
                }
            }
            case Val.Obj made -> {
                if (opened.add(made.site())) {
                    made.args().forEach(arg -> callersIn(arg, found, opened, depth + 1));
                    objects.getOrDefault(made.site(), new TreeMap<>()).values().forEach(field -> callersIn(field, found, opened, depth + 1));
                }
            }
            case Val.ArrayOf array -> {
                if (opened.add(array.site())) {
                    withStored(array).elements().values().forEach(element -> callersIn(element, found, opened, depth + 1));
                    withStored(array).anyIndex().ifPresent(element -> callersIn(element, found, opened, depth + 1));
                }
            }
            case Val.OneOf options -> options.options().forEach(option -> callersIn(option, found, opened, depth + 1));
            case Val.Container container -> {
                container.key().ifPresent(key -> callersIn(key, found, opened, depth + 1));
                container.element().ifPresent(element -> callersIn(element, found, opened, depth + 1));
            }
            default -> {
            }
        }
    }

    private static boolean callers(Source source) {
        Source root = source instanceof Source.Path path ? path.root() : source;
        return root instanceof Source.Param || root instanceof Source.This || root instanceof Source.Static;
    }

    private static long edge(int from, int to) {
        return ((long) from << 32) | (to & 0xffffffffL);
    }

    private void follow(int from, int to) {
        if (edges.add(edge(from, to))) {
            changed = true;
            changes.add("edge b" + from + "->b" + to);
        }
        if (executable.add(to)) {
            changed = true;
        }
    }

    private void set(Var var, Val value) {
        Val capped = cap(value);
        if (!capped.equals(values.get(var))) {
            values.put(var, capped);
            changed = true;
            changes.add(var + " = " + capped.render());
        }
    }

    /** Phis are where loops feed values back, so they are where widening happens. */
    private void setPhi(Var var, Val value) {
        Val old = values.get(var);
        Val next = cap(value);
        if (next.equals(old)) {
            return;
        }
        if (old != null && phiChanges.merge(var, 1, Integer::sum) > WIDEN_AFTER) {
            TreeSet<Source> sources = new TreeSet<>(old.sources());
            sources.addAll(next.sources());
            next = new Val.Opaque(WIDENED, sources);
            if (next.equals(old)) {
                return;
            }
        }
        values.put(var, next);
        changed = true;
        changes.add(var + " = " + next.render() + " (phi)");
    }

    private static final String WIDENED = "widened";
    private static final String TOO_MANY = "more than " + MAX_OPTIONS + " values";

    /**
     * Merges two values: the lattice's join, named {@code merge} so that "join" means only the query term. {@code null}
     * is "no value yet" (an unreached path). An approximation (widened, or too many alternatives) absorbs whatever is
     * merged into it, so it can't grow back into a long list. Two values a domain models ({@link Val.Domain}) are one
     * when the domain merges them ({@link DomainValue#merge}); otherwise they are alternatives, as other values are.
     */
    public static Val merge(Val a, Val b) {
        if (a == null) {
            return b;
        }
        if (b == null || a.equals(b)) {
            return a;
        }
        if (a instanceof Val.Domain one && b instanceof Val.Domain two) {
            Optional<DomainValue> merged = one.value().merge(two.value());
            if (merged.isPresent()) {
                return new Val.Domain(merged.get());
            }
        }
        if (isApproximation(a) || isApproximation(b)) {
            TreeSet<Source> sources = new TreeSet<>(a.sources());
            sources.addAll(b.sources());
            return new Val.Opaque(((Val.Opaque) (isApproximation(a) ? a : b)).why(), sources);
        }
        TreeSet<Val> options = new TreeSet<>();
        for (Val value : List.of(a, b)) {
            if (value instanceof Val.OneOf oneOf) {
                options.addAll(oneOf.options());
            } else {
                options.add(value);
            }
        }
        if (options.size() > MAX_OPTIONS) {
            TreeSet<Source> sources = new TreeSet<>();
            options.forEach(option -> sources.addAll(option.sources()));
            return new Val.Opaque(TOO_MANY, sources);
        }
        return options.size() == 1 ? options.first() : new Val.OneOf(options);
    }

    private static boolean isApproximation(Val value) {
        return value instanceof Val.Opaque opaque && (opaque.why().equals(WIDENED) || opaque.why().equals(TOO_MANY));
    }

    private static Val cap(Val value) {
        Val capped = value.depth() > MAX_DEPTH ? Vals.truncate(value, MAX_DEPTH) : value;
        for (int depth = Math.min(capped.depth(), MAX_DEPTH) - 1; depth >= 1 && Vals.size(capped, MAX_SIZE) > MAX_SIZE; depth--) {
            capped = Vals.truncate(capped, depth);
        }
        return capped;
    }

    // ---- Statements ----

    private Site site(Stmt statement) {
        return new Site(body.method(), statement.bci(), statement.line());
    }

    private void execute(Stmt statement) {
        switch (statement) {
            case Stmt.Assign assign -> {
                Val value = evaluate(assign.expr(), site(assign));
                if (value != null) {
                    set(assign.target(), value);
                }
            }
            case Stmt.Eval eval -> evaluate(eval.expr(), site(eval));
            case Stmt.PutField put -> {
                Val base = values.get(put.base());
                Val value = values.get(put.value());
                if (base != null && value != null) {
                    writes.add(new FieldWrite(site(put), Optional.of(base), put.field(), cap(value)));
                    storeField(base, put.field(), cap(value));
                    if (!allocated(base)) {
                        escape(cap(value), STORES + put.field().owner().simpleName() + "." + put.field().name());
                    }
                }
            }
            case Stmt.PutStatic put -> {
                Val value = values.get(put.value());
                if (value != null) {
                    writes.add(new FieldWrite(site(put), Optional.empty(), put.field(), cap(value)));
                    escape(cap(value), "stores it in " + put.field().owner().simpleName() + "." + put.field().name());
                }
            }
            case Stmt.ArrayPut put -> {
                Val array = values.get(put.array());
                Val index = values.get(put.index());
                Val value = values.get(put.value());
                Site allocation = allocations.containsKey(put.array()) ? allocations.get(put.array())
                        : array instanceof Val.ArrayOf known ? known.site() : null;
                if (allocation != null && index != null && value != null) {
                    store(allocation, index, cap(value));
                } else if (allocation == null && array != null && value != null) {
                    escape(cap(value), "stores it in an array");
                    escape(array, "stores into its elements");
                }
            }
        }
    }

    /**
     * Arrays are where values can feed back without a phi (an element computed from the array itself), so an array
     * whose contents keep changing is widened like a phi: everything stored in it becomes one opaque element.
     */
    private Map<Site, ArrayState> widenArrays(Map<Site, ArrayState> previous, Map<Site, ArrayState> next) {
        Map<Site, ArrayState> result = new HashMap<>(next);
        for (Map.Entry<Site, ArrayState> entry : next.entrySet()) {
            ArrayState old = previous.get(entry.getKey());
            if (old == null || old.equals(entry.getValue())) {
                continue;
            }
            boolean alreadyWidened = old.elements().isEmpty() && old.anyIndex().filter(Dataflow::isApproximation).isPresent();
            if (!alreadyWidened && arrayChanges.merge(entry.getKey(), 1, Integer::sum) <= WIDEN_AFTER) {
                continue;
            }
            TreeSet<Source> sources = new TreeSet<>();
            for (ArrayState state : List.of(old, entry.getValue())) {
                state.elements().values().forEach(element -> sources.addAll(element.sources()));
                state.anyIndex().ifPresent(element -> sources.addAll(element.sources()));
            }
            result.put(entry.getKey(), new ArrayState(new TreeMap<>(), Optional.of(new Val.Opaque(WIDENED, sources))));
        }
        return result;
    }

    /** Objects' fields are widened like phis, field by field. */
    private Map<Site, SortedMap<String, Val>> widenObjects(Map<Site, SortedMap<String, Val>> previous, Map<Site, SortedMap<String, Val>> next) {
        Map<Site, SortedMap<String, Val>> result = new HashMap<>();
        for (Map.Entry<Site, SortedMap<String, Val>> entry : next.entrySet()) {
            SortedMap<String, Val> old = previous.getOrDefault(entry.getKey(), new TreeMap<>());
            SortedMap<String, Val> fields = new TreeMap<>(entry.getValue());
            for (Map.Entry<String, Val> field : entry.getValue().entrySet()) {
                Val before = old.get(field.getKey());
                if (before == null || before.equals(field.getValue())) {
                    continue;
                }
                String key = entry.getKey().render() + "#" + entry.getKey().bci() + "." + field.getKey();
                if (isApproximation(before) || fieldChanges.merge(key, 1, Integer::sum) > WIDEN_AFTER) {
                    TreeSet<Source> sources = new TreeSet<>(before.sources());
                    sources.addAll(field.getValue().sources());
                    fields.put(field.getKey(), new Val.Opaque(WIDENED, sources));
                }
            }
            result.put(entry.getKey(), fields);
        }
        return result;
    }

    /** Stores into a field of an allocated object (each one, if it may be several). */
    private void storeField(Val base, FieldRef field, Val value) {
        switch (base) {
            case Val.Obj obj -> nextObjects.computeIfAbsent(obj.site(), ignored -> new TreeMap<>()).merge(field.name(), value, Dataflow::merge);
            case Val.OneOf oneOf -> oneOf.options().forEach(option -> storeField(option, field, value));
            default -> {
            }
        }
    }

    /** A field read: what was stored in an allocated object, what its constructor put there, or the symbolic read. */
    private Val readField(Val base, FieldRef field) {
        switch (base) {
            case Val.Container container when field.equals(Containers.ELEMENTS) -> {
                return Containers.elements(container);
            }
            case Val.Container container when field.equals(Containers.KEYS) -> {
                return Containers.keys(container);
            }
            case Val.ArrayOf array when field.equals(Containers.ELEMENTS) -> {
                return Containers.elements(array);
            }
            case Val.Obj obj -> {
                Val stored = objects.getOrDefault(obj.site(), new TreeMap<>()).get(field.name());
                // What its constructor put there, read against this heap (a JDK copy constructor's elements are its
                // source's, whatever the source holds here).
                Val initial = calls.field(obj, field).map(this::resolve).orElse(null);
                Val known = merge(initial, stored);
                String escaped = unfixed.get(obj.site());
                if (escaped != null) {
                    // What it may hold: what was stored, or what the object was made with; not the object itself.
                    return Escapes.unfixed(Escapes.slot(obj, field), escaped, Escapes.without(known == null ? obj.sources() : known.sources(), obj.site()));
                }
                if (known != null) {
                    return known;
                }
            }
            case Val.OneOf oneOf -> {
                Val all = null;
                for (Val option : oneOf.options()) {
                    all = merge(all, readField(option, field));
                }
                return all;
            }
            default -> {
            }
        }
        return new Val.Field(base, field);
    }

    /** {@code value} with its field reads of known objects replaced by what they hold. */
    private Val resolve(Val value) {
        return Vals.transform(value, node -> node instanceof Val.Field read ? readField(read.base(), read.field()) : node);
    }

    private void store(Site array, Val index, Val value) {
        ArrayState state = nextArrays.getOrDefault(array, new ArrayState(new TreeMap<>(), Optional.empty()));
        SortedMap<Integer, Val> elements = new TreeMap<>(state.elements());
        Optional<Val> anyIndex = state.anyIndex();
        if (index instanceof Val.Const constant && constant.value() instanceof Integer position) {
            elements.merge(position, value, Dataflow::merge);
        } else {
            anyIndex = Optional.of(merge(anyIndex.orElse(null), value));
        }
        nextArrays.put(array, new ArrayState(elements, anyIndex));
    }

    /** The expression's value, or {@code null} while an operand has none yet. */
    private Val evaluate(Expr expr, Site site) {
        return switch (expr) {
            case Expr.Const constant -> new Val.Const(constant.value(), constant.type());
            case Expr.ClassConst constant -> new Val.ClassLit(constant.type());
            case Expr.OtherConst constant -> new Val.Opaque("constant " + constant.description(), new TreeSet<>());
            case Expr.Invoke invoke -> invoke(invoke, site);
            case Expr.New allocation -> {
                List<Val> args = all(allocation.args());
                yield args == null ? null : new Val.Obj(allocation.type(), allocation.constructor(), args, site);
            }
            case Expr.NewArray array -> {
                List<Val> lengths = all(array.lengths());
                if (lengths == null) {
                    yield null;
                }
                if (lengths.size() != 1) {
                    yield new Val.Opaque("multi-dimensional array", sourcesOf(lengths));
                }
                ArrayState state = arrays.getOrDefault(site, new ArrayState(new TreeMap<>(), Optional.empty()));
                yield new Val.ArrayOf(array.component(), site, state.elements(), state.anyIndex());
            }
            case Expr.GetField get -> {
                Val base = values.get(get.base());
                yield base == null ? null : readField(base, get.field());
            }
            case Expr.GetStatic get -> new Val.Static(get.field());
            case Expr.ArrayGet get -> {
                Val array = values.get(get.array());
                Val index = values.get(get.index());
                yield array == null || index == null ? null : element(array, index);
            }
            case Expr.Op op -> {
                List<Val> inputs = all(op.inputs());
                yield inputs == null ? null : Operators.apply(op.operator(), inputs);
            }
            case Expr.Cast cast -> values.get(cast.value());
            case Expr.InstanceOf check -> {
                Val value = values.get(check.value());
                yield value == null ? null : new Val.Opaque("instanceof", value.sources());
            }
            case Expr.FnRef fn -> {
                List<Val> captured = all(fn.captured());
                if (captured == null) {
                    yield null;
                }
                Val.Fn made = new Val.Fn(fn.iface(), fn.method(), fn.impl(), fn.kind(), captured);
                if (!captured.isEmpty()) {
                    calls.captured(made).forEach(escape -> escape(escape.value() instanceof Val.Field ? resolve(escape.value()) : escape.value(), escape.why()));
                }
                yield made;
            }
            case Expr.Concat concat -> concat(concat);
            case Expr.Caught ignored -> new Val.Opaque("caught", new TreeSet<>(Set.of(new Source.Caught(site))));
            case Expr.Opaque opaque -> {
                if (opaque.reason().equals("undefined")) {
                    yield null; // a slot no path assigns: never read on a real path
                }
                List<Val> inputs = all(opaque.inputs());
                yield inputs == null ? null : new Val.Opaque(opaque.reason(), sourcesOf(inputs));
            }
        };
    }

    private Val invoke(Expr.Invoke invoke, Site site) {
        Optional<Val> receiver = Optional.empty();
        if (invoke.receiver().isPresent()) {
            Val value = values.get(invoke.receiver().get());
            if (value == null) {
                return null;
            }
            receiver = Optional.of(value);
        }
        List<Val> args = all(invoke.args());
        if (args == null) {
            return null;
        }
        Invocation invocation = new Invocation(site, invoke.kind(), invoke.method(), receiver, args);
        boolean isVoid = JvmType.returnType(invoke.method().descriptor()).equals(JvmType.VOID);
        Optional<CallEffect> effect = calls.apply(calls.modelled(invocation) ? unfixedArrays(invocation) : invocation);
        if (effect.isPresent() && effect.get() == CallEffect.BOTTOM) {
            // No summary yet for what it runs (a recursion cycle's first round): no value yet, as code not reached.
            return null;
        }
        boolean cut = effect.isPresent() && effect.get().writes().isEmpty() && effect.get().result().filter(Val.Cut.class::isInstance).isPresent();
        // Library calls fail closed: a call that may also run code nothing answers (a library class's method, beside the
        // overrides whose summaries answer it) is read as both.
        boolean partial = effect.isPresent() && effect.get().partial();
        if (effect.isEmpty() || cut || partial) {
            // Code the analysis doesn't see: it may write into what it is given, unless it only reads it.
            String target = Escapes.signature(invoke.method()) + (cut ? " (past the depth the code is read to)"
                    : partial ? " (code no model or summary answers may run there)" : "");
            receiver.filter(value -> !Escapes.readsReceiver(invoke.method()))
                    .ifPresent(value -> escape(value, "calls " + target + " on it, which may write into it"));
            if (receiver.isPresent() && Escapes.copiesOut(invoke.method())) {
                // toArray() and clone() only read their receiver, but give out a shallow copy: its elements are the
                // receiver's own, so whoever gets the copy may write into them (List.of(p, q).toArray()).
                Val held = resolve(Containers.elements(receiver.get()));
                escape(held, "copies it out with " + target + ", which gives it to code that may write into it");
            }
            for (int i = 0; i < args.size(); i++) {
                if (!Escapes.readsArgument(invoke.method(), i)) {
                    escape(args.get(i), "passes it to " + target + ", which may write into it");
                }
            }
        }
        if (effect.isPresent() && !cut) {
            if (calls.modelled(invocation) && appliesWriter(invoke.method(), args)) {
                // A model applies the function to its receiver's contents and arguments (or drops it, as Optional.filter
                // does), and keeps only its result: what it writes is lost, so they escape. A collector's functions
                // count as given.
                String target = "passes them to " + Escapes.signature(invoke.method()) + " with a function that may write into them";
                receiver.ifPresent(value -> escape(value, target));
                args.stream().filter(arg -> !(arg instanceof Val.Fn)).forEach(arg -> escape(arg, target));
            }
            effect.get().escapes().forEach(escape -> escape(escape.value() instanceof Val.Field ? resolve(escape.value()) : escape.value(), escape.why()));
        }
        Val result = null;
        if (effect.isPresent()) {
            for (CallEffect.Write write : effect.get().writes()) {
                Val base = cap(resolve(write.base()));
                Val value = cap(resolve(write.value()));
                writes.add(new FieldWrite(site, Optional.of(base), write.field(), value));
                storeField(base, write.field(), value);
            }
            if (!isVoid) {
                result = effect.get().result().map(value -> cap(resolve(value))).orElse(null);
            }
        }
        if (!isVoid && (result == null || partial)) {
            result = cap(merge(result, new Val.Call(invoke.method(), invocation.receiver(), args, site)));
        }
        callFacts.add(new CallFact(invocation, Optional.ofNullable(result)));
        return result;
    }

    /**
     * Whether a modelled call is given a function that may write what it is applied to: a lambda or method reference
     * whose code may write its parameters ({@link Calls#writesParameters}), or a collector or function made from such a
     * one, whose functions are applied to the stream's elements as such a lambda is.
     * {@code stream.collect(Collectors.toMap(x -> "k", x -> { x.path = "/b/**"; return x; }))} applies the value mapper
     * to the stream's elements, so they escape; so do {@code mapping}'s mapper, {@code groupingBy}'s classifier,
     * {@code partitioningBy}'s predicate, {@code collectingAndThen}'s finisher (applied to the collection that holds
     * them), {@code filtering}, {@code flatMapping}, {@code reducing}'s operator, a downstream collector's, and
     * {@code Collector.of}'s. Read through {@link #COMBINATORS}' calls (their arguments, recursively); a collector or
     * function argument the code doesn't show (a parameter, a field, another library's call) may write, so it counts as
     * a writer.
     */
    private boolean appliesWriter(dev.crain.bjteprobe.code.MethodRef method, List<Val> args) {
        List<JvmType> declared = JvmType.parameters(method.descriptor());
        for (int i = 0; i < args.size(); i++) {
            if (writer(args.get(i), i < declared.size() ? declared.get(i) : null, 0)) {
                return true;
            }
        }
        return false;
    }

    /** The owners of the calls {@link #appliesWriter} reads through: the JDK's collectors and function combinators. */
    private static final Set<String> COMBINATORS = Set.of("java.util.stream.Collectors", "java.util.stream.Collector", "java.util.function.Function",
            "java.util.function.UnaryOperator", "java.util.function.BinaryOperator", "java.util.function.Predicate", "java.util.function.BiFunction",
            "java.util.function.Consumer", "java.util.function.BiConsumer", "java.util.Comparator", "java.util.Map$Entry");

    private boolean writer(Val arg, JvmType declared, int depth) {
        if (arg instanceof Val.Fn fn) {
            return calls.writesParameters(fn);
        }
        if (!(declared instanceof JvmType.Reference reference) || !functional(reference.name().binaryName())) {
            return false;
        }
        if (arg instanceof Val.Call made && COMBINATORS.contains(made.method().owner().binaryName()) && depth < MAX_DEPTH) {
            List<JvmType> parameters = JvmType.parameters(made.method().descriptor());
            for (int i = 0; i < made.args().size(); i++) {
                if (writer(made.args().get(i), i < parameters.size() ? parameters.get(i) : null, depth + 1)) {
                    return true;
                }
            }
            return made.receiver().filter(receiver -> writer(receiver, JvmType.of(made.method().owner()), depth + 1)).isPresent();
        }
        return !(arg instanceof Val.Const);
    }

    /** Whether a parameter of this type is given a function or a collector: one a model may apply. */
    private static boolean functional(String type) {
        return type.equals("java.util.stream.Collector") || type.equals("java.util.Comparator")
                || type.startsWith("java.util.function.") && !type.endsWith("Supplier"); // a supplier is given nothing to write
    }

    /**
     * An element read. An array a callee built and returned holds what it was built with, and what this method stored
     * into it. One that escaped reads as not fixed.
     */
    private Val element(Val array, Val index) {
        if (array instanceof Val.ArrayOf built) {
            Val.ArrayOf known = withStored(built);
            String escaped = unfixed.get(known.site());
            if (escaped != null) {
                // What it may hold: what was stored at that index, or anywhere; not the array itself.
                return Escapes.unfixed(Escapes.element(built, index), escaped, Escapes.without(written(known, index).sources(), known.site()));
            }
            return written(known, index);
        }
        TreeSet<Source> sources = new TreeSet<>(array.sources());
        sources.addAll(index.sources());
        return new Val.Opaque("array element", sources);
    }

    /** What an element read of {@code known} gives, as written: the element at a known index, else every one stored. */
    private static Val written(Val.ArrayOf known, Val index) {
        if (index instanceof Val.Const constant && constant.value() instanceof Integer position && known.anyIndex().isEmpty()
                && known.elements().containsKey(position)) {
            return known.elements().get(position);
        }
        Val all = known.anyIndex().orElse(null);
        for (Val element : known.elements().values()) {
            all = merge(all, element);
        }
        if (all != null) {
            return all;
        }
        TreeSet<Source> sources = new TreeSet<>(known.sources());
        sources.addAll(index.sources());
        return new Val.Opaque("array element", sources);
    }

    /** {@code array} with what this method stored into it at its allocation site, where that isn't in the value already. */
    private Val.ArrayOf withStored(Val.ArrayOf array) {
        ArrayState stored = arrays.get(array.site());
        if (stored == null || stored.elements().equals(array.elements()) && stored.anyIndex().equals(array.anyIndex())) {
            return array;
        }
        TreeMap<Integer, Val> elements = new TreeMap<>(array.elements());
        stored.elements().forEach((position, element) -> elements.merge(position, element, Dataflow::merge));
        Optional<Val> anyIndex = Optional.ofNullable(merge(array.anyIndex().orElse(null), stored.anyIndex().orElse(null)));
        return new Val.ArrayOf(array.component(), array.site(), elements, anyIndex);
    }

    /**
     * {@code invocation}, with each array argument that escaped holding a not-fixed element in place of what was written
     * ({@code List.of(paths)} reads it), for a model that answers it. A summary's code reads a parameter's elements as
     * opaque already, and the call's own record (and its gap, where nothing answers it) keeps the arguments as written.
     */
    private Invocation unfixedArrays(Invocation invocation) {
        if (unfixed.isEmpty()) {
            return invocation;
        }
        List<Val> args = new ArrayList<>(invocation.args());
        boolean changedAny = false;
        for (int i = 0; i < args.size(); i++) {
            if (args.get(i) instanceof Val.ArrayOf array && unfixed.containsKey(array.site())) {
                Val element = Escapes.unfixed("an element of " + array.render(), unfixed.get(array.site()), array.sources());
                args.set(i, new Val.ArrayOf(array.component(), array.site(), new TreeMap<>(), Optional.of(element)));
                changedAny = true;
            }
        }
        return changedAny ? new Invocation(invocation.site(), invocation.kind(), invocation.method(), invocation.receiver(), args) : invocation;
    }

    private Val concat(Expr.Concat concat) {
        List<Val.Concat.Part> parts = new ArrayList<>();
        for (Expr.Concat.Part part : concat.parts()) {
            switch (part) {
                case Expr.Concat.Literal literal -> parts.add(new Val.Concat.Text(literal.text()));
                case Expr.Concat.Value value -> {
                    Val val = values.get(value.value());
                    if (val == null) {
                        return null;
                    }
                    parts.add(new Val.Concat.Value(val));
                }
            }
        }
        return Vals.concat(parts);
    }

    /** The values of {@code vars}, or {@code null} if any has none yet. */
    private List<Val> all(List<Var> vars) {
        List<Val> result = new ArrayList<>(vars.size());
        for (Var var : vars) {
            Val value = values.get(var);
            if (value == null) {
                return null;
            }
            result.add(value);
        }
        return result;
    }

    private static SortedSet<Source> sourcesOf(List<Val> vals) {
        TreeSet<Source> sources = new TreeSet<>();
        vals.forEach(value -> sources.addAll(value.sources()));
        return sources;
    }
}
