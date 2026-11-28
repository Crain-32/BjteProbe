package dev.crain.bjteprobe.dataflow;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.classfile.ClassFileCodeIndex;
import dev.crain.bjteprobe.classfile.Inputs;
import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.input.Input;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.Fixtures;
import java.util.function.Function;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A slot of an object or array that escapes into a lambda, or into a call that may write it, is not fixed. On the
 * fixtures' {@code handoff} source set, {@code fixture.handoff.escapes}: each method of {@code EscapeHelpers} returns
 * what it read, and each {@code EscapesConfig} chain gives its matcher an element. Each "not fixed" one must not read
 * {@code "/a/**"}, the value as written, since the escape may have replaced it.
 */
class EscapesTest {
    private static final String HELPERS = "fixture.handoff.escapes.EscapeHelpers";
    private static final String CONFIG = "fixture.handoff.escapes.EscapesConfig";
    private static final String SHAPES = "fixture.handoff.shapes.ShapeHelpers";
    private static final String CLOSED = "fixture.handoff.closed.ClosedHelpers";

    private record Scan(CodeIndex index, Summaries summaries) {
    }

    private static <T> T with(String generation, Function<Scan, T> read) {
        Fixture.SourceSet handoff = Fixtures.named(generation).sourceSet("handoff");
        var builder = Inputs.builder();
        handoff.classes().forEach(builder::application);
        handoff.libraries().forEach(library -> builder.library(library.path()));
        try (Input input = builder.librariesComplete(true).build()) {
            CodeIndex index = ClassFileCodeIndex.of(input);
            return read.apply(new Scan(index, Summaries.of(index)));
        }
    }

    private static String returned(Scan scan, String owner, String method) {
        var type = scan.index().type(TypeName.of(owner)).orElseThrow();
        return scan.summaries().analyze(type.methods(method).getFirst().ref()).orElseThrow().returned().orElseThrow().render();
    }

    /** What the helpers read: an element or field that escaped is not fixed, and says why; one kept to the method is. */
    @ParameterizedTest
    @ValueSource(strings = {"boot-2.7", "boot-3.5", "boot-4.2"})
    void aSlotThatEscapesIsNotFixed(String generation) {
        with(generation, scan -> {
            // A helper writes into the array: its summary says so, and the caller's element isn't fixed.
            assertThat(returned(scan, HELPERS, "helperWrites")).isEqualTo("opaque(unfixed: String[]{0: \"/a/**\"}[0] not fixed: "
                    + "EscapeHelpers#helperWrites passes it to EscapeHelpers#fill(String[]), which stores into its elements){}");
            // A helper that only reads it: fixed.
            assertThat(returned(scan, HELPERS, "helperReads")).isEqualTo("\"/a/**\"");
            assertThat(returned(scan, HELPERS, "asListWrites")).isEqualTo("opaque(unfixed: String[]{0: \"/a/**\"}[0] not fixed: "
                    + "EscapeHelpers#asListWrites passes it to Arrays#asList(Object[]), whose list writes into it){}");
            assertThat(returned(scan, HELPERS, "libraryWrites")).isEqualTo("opaque(unfixed: String[]{0: \"/a/**\"}[0] not fixed: "
                    + "EscapeHelpers#libraryWrites passes it to List#toArray(Object[]), which may write into it){}");
            // The source set has an application Consumer (fixture.handoff.closed.PathLogger), which only reads; the
            // library's may write. That one class must not make this read "/a/**" (the class hierarchy's answer).
            assertThat(returned(scan, HELPERS, "holderGiven")).isEqualTo("opaque(unfixed: new PathHolder().path not fixed: "
                    + "EscapeHelpers#holderGiven passes it to Consumer#accept(Object) (code no model or summary answers may run there), which may "
                    + "write into it){}");
            assertThat(returned(scan, HELPERS, "holderKept")).isEqualTo("\"/a/**\"");
            // An array a helper returns, written here: either, not the helper's "/a/**" alone.
            assertThat(returned(scan, HELPERS, "returnedThenWritten")).isEqualTo("oneof(\"/a/**\" | \"/b/**\")");
            // A lambda returning the array, given away; a holder reached through an unknown element; a model applying a
            // writing lambda (all not fixed, not "/a/**"); a helper logging an element (fixed).
            assertThat(returned(scan, HELPERS, "lambdaReturns")).isEqualTo("opaque(unfixed: String[]{0: \"/a/**\"}[0] not fixed: EscapeHelpers#lambdaReturns captures it in EscapeHelpers#lambda$lambdaReturns$0(String[]), which returns it){}");
            assertThat(returned(scan, HELPERS, "throughAnUnknownElement")).isEqualTo("opaque(unfixed: new PathHolder().path not fixed: EscapeHelpers#throughAnUnknownElement passes it to Consumer#accept(Object) (code no model or summary answers may run there), which may write into it){}");
            assertThat(returned(scan, HELPERS, "optionalFilterWrites")).isEqualTo("opaque(unfixed: String[]{0: \"/a/**\"}[0] not fixed: EscapeHelpers#optionalFilterWrites passes Optional{..}, which holds them, to Optional#filter(Predicate) with a function that may write into them){}");
            assertThat(returned(scan, HELPERS, "elementLogged")).isEqualTo("\"/a/**\"");
            return null;
        });
    }

    /** An element a lambda replaces, from an array and from a list. */
    @ParameterizedTest
    @ValueSource(strings = {"boot-2.7", "boot-3.5", "boot-4.2"})
    void anElementALambdaReplacesIsNotFixed(String generation) {
        with(generation, scan -> {
            Summaries summaries = scan.summaries();
            var type = scan.index().type(TypeName.of(CONFIG)).orElseThrow();
            Function<String, String> matcher = method -> summaries.analyze(type.methods(method).getFirst().ref()).orElseThrow().calls().stream()
                    .filter(call -> call.invocation().method().name().equals("securityMatcher") || call.invocation().method().name().equals("antMatcher"))
                    .map(call -> call.invocation().args().getFirst().render()).findFirst().orElseThrow();
            assertThat(matcher.apply("patternElementChain")).contains("unfixed: String[]{0: \"/a/**\"}[0] not fixed: EscapesConfig#patternElementChain "
                    + "captures it in EscapesConfig#lambda$patternElementChain$0(String[]), which stores into its elements");
            assertThat(matcher.apply("patternListElementChain")).contains("unfixed: an element of new ArrayList() not fixed: "
                    + "EscapesConfig#patternListElementChain captures it in EscapesConfig#lambda$patternListElementChain$0(List), which writes its elements");
            // A lambda that only reads the array: the element is what was written.
            assertThat(matcher.apply("patternElementReadChain")).doesNotContain("unfixed").contains("\"/a/**\"");
            return null;
        });
    }

    /**
     * {@code collect(Collectors.toList())} is a mutable list, so what is added to it is in it (the add is not dropped);
     * {@code toUnmodifiableList()} stays an immutable container.
     */
    @ParameterizedTest
    @ValueSource(strings = {"boot-2.7", "boot-3.5", "boot-4.2"})
    void aCollectedListIsMutable(String generation) {
        with(generation, scan -> {
            Summaries summaries = scan.summaries();
            var type = scan.index().type(TypeName.of(HELPERS)).orElseThrow();
            Flow collected = summaries.analyze(type.methods("collected").getFirst().ref()).orElseThrow();
            Val list = collected.returned().orElseThrow();
            assertThat(list.render()).isEqualTo("new ArrayList()");
            assertThat(collected.fieldOf(list, "[]").map(Val::render)).hasValue("oneof(\"/a/**\" | \"/b/**\")");
            assertThat(returned(scan, HELPERS, "streamToList")).isEqualTo("List{\"/a/**\"}");
            return null;
        });
    }

    /**
     * The four shapes and a map's views, on {@code fixture.handoff.shapes.ShapeHelpers}. Each "not fixed" one must not
     * read {@code "/a/**"}, the value as written; the controls (fixed) do.
     */
    @ParameterizedTest
    @ValueSource(strings = {"boot-2.7", "boot-3.5", "boot-4.2"})
    void theFourShapesAndTheMapViews(String generation) {
        with(generation, scan -> {
            // List.of(p, q) is of(E, E): the list holds the arrays, and whoever gets it may write into them.
            assertThat(returned(scan, SHAPES, "listOfArraysGiven")).isEqualTo("opaque(unfixed: String[]{0: \"/a/**\"}[0] not fixed: "
                    + "ShapeHelpers#listOfArraysGiven passes List{..}, which holds it, to ShapesLibrary#any(Object), which may write into it){}");
            // List.of(p) is of(E...): the list holds p's strings.
            assertThat(returned(scan, SHAPES, "listOfVarargs")).isEqualTo("\"/a/**\"");
            // A collector's function that writes its argument; one that only reads.
            assertThat(returned(scan, SHAPES, "toMapWrites")).isEqualTo("opaque(unfixed: new ShapeHolder().path not fixed: "
                    + "ShapeHelpers#toMapWrites passes Stream{new ShapeHolder()}, which holds them, to Stream#collect(Collector) with a function that may write "
                    + "into them){}");
            assertThat(returned(scan, SHAPES, "toMapReads")).isEqualTo("\"/a/**\"");
            // A helper's throw carries the caller's array to the caller's handler.
            assertThat(returned(scan, SHAPES, "thrownByHelper")).isEqualTo("opaque(unfixed: String[]{0: \"/a/**\"}[0] not fixed: "
                    + "ShapeHelpers#thrownByHelper passes it to ShapeHelpers#thrower(String[]), which throws new PathsThrown(p0(paths)), which holds it, "
                    + "to a handler that may write into it){}");
            // The map's views write through: setValue writes into the map; an iterator's remove, or a view given away, unfixes it.
            assertThat(returned(scan, SHAPES, "entrySetValue")).isEqualTo("oneof(\"/a/**\" | \"/b/**\")");
            assertThat(returned(scan, SHAPES, "valuesIteratorRemove")).isEqualTo("opaque(unfixed: an element of new HashMap() not fixed: "
                    + "ShapeHelpers#valuesIteratorRemove calls Iterator#remove() on new HashMap().values().iterator(), which holds it, which may write into it){}");
            assertThat(returned(scan, SHAPES, "keySetGiven")).isEqualTo("opaque(unfixed: an element of new HashMap() not fixed: "
                    + "ShapeHelpers#keySetGiven passes new HashMap().keySet(), which holds it, to ShapesLibrary#any(Object), which may write into it){}");
            assertThat(returned(scan, SHAPES, "valuesRead")).isEqualTo("\"/a/**\"");
            // toArray() copies the arrays out; a thrown parameter element; a collector's supplier.
            assertThat(returned(scan, SHAPES, "listOfToArrayGiven")).startsWith("opaque(unfixed: String[]{0: \"/a/**\"}[0] not fixed: "
                    + "ShapeHelpers#listOfToArrayGiven copies it out with List#toArray()");
            assertThat(returned(scan, SHAPES, "thrownRowOfParameter")).startsWith("opaque(unfixed: String[]{0: \"/a/**\"}[0] not fixed: "
                    + "ShapeHelpers#thrownRowOfParameter passes it to ShapeHelpers#throwFirstRow(String[][]), which throws");
            assertThat(returned(scan, SHAPES, "toCollectionCaptured")).startsWith("opaque(unfixed: new ShapeHolder().path not fixed: "
                    + "ShapeHelpers#toCollectionCaptured captures new ArrayList(), which holds it, in ShapeHelpers#lambda$toCollectionCaptured$0(List), which returns it");
            return null;
        });
    }

    /**
     * Library calls fail closed, a JDK model yields to an application override, and the five shapes, on
     * {@code fixture.handoff.closed.ClosedHelpers}. {@code immutableValues} must return: the for-each's {@code hasNext()}
     * on the JDK's iterator must not read as the application's {@code EndlessCursor}'s {@code true}, which would leave the
     * method's end unreached. Each "not fixed" one must not return {@code "/a/**"}, the value as written; the controls
     * (fixed) do.
     */
    @ParameterizedTest
    @ValueSource(strings = {"boot-2.7", "boot-3.5", "boot-4.2"})
    void libraryCallsFailClosed(String generation) {
        with(generation, scan -> {
            // A for-each over Map.of(..).values() runs the JDK's iterator, whose loop ends: the write into p is read.
            assertThat(returned(scan, CLOSED, "immutableValues")).isEqualTo("oneof(\"/a/**\" | \"/b/**\")");
            // PathMap's values() override runs, made here or given to a helper.
            assertThat(returned(scan, CLOSED, "overriddenValues")).isEqualTo("opaque(unfixed: String[]{0: \"/a/**\"}[0] not fixed: "
                    + "ClosedHelpers#overriddenValues passes it to PathMap#values(), which stores into its elements){}");
            assertThat(returned(scan, CLOSED, "overrideThroughParameter")).isEqualTo("opaque(unfixed: String[]{0: \"/a/**\"}[0] not fixed: "
                    + "ClosedHelpers#overrideThroughParameter passes it to ClosedHelpers#count(Map), which calls Map#values() (code no model or summary "
                    + "answers may run there) on new PathMap(String[]{0: \"/a/**\"}), which holds it, which may write into it){}");
            // Copy constructors are shallow: the copy's elements are the source's.
            assertThat(returned(scan, CLOSED, "copiedList")).isEqualTo("oneof(\"/a/**\" | \"/b/**\")");
            assertThat(returned(scan, CLOSED, "copiedForEach")).isEqualTo("oneof(\"/a/**\" | \"/b/**\")");
            assertThat(returned(scan, CLOSED, "copiedMap")).isEqualTo("oneof(\"/a/**\" | \"/b/**\")");
            assertThat(returned(scan, CLOSED, "copiedStrings")).isEqualTo("\"/a/**\"");
            // keySet(V) isn't keySet(): no model answers it, so the map escapes there.
            assertThat(returned(scan, CLOSED, "keySetDefault")).isEqualTo("opaque(unfixed: an element of new ConcurrentHashMap() not fixed: "
                    + "ClosedHelpers#keySetDefault calls ConcurrentHashMap#keySet(Object) on it, which may write into it){}");
            // What the callee kept in the caller's holder and threw escapes to the caller's handler.
            assertThat(returned(scan, CLOSED, "thrownKept")).isEqualTo("opaque(unfixed: String[]{0: \"/a/**\"}[0] not fixed: "
                    + "ClosedHelpers#thrownKept passes it to ClosedHelpers#keepAndThrow(PathsHolder), which throws new KeptThrown(String[]{0: \"/a/**\"}), "
                    + "which holds it, to its caller, whose handler may write into it){}");
            // A library's consumer: PathLogger only reads, but a library class may run there.
            assertThat(returned(scan, CLOSED, "librarySink")).isEqualTo("opaque(unfixed: String[]{0: \"/a/**\"}[0] not fixed: "
                    + "ClosedHelpers#librarySink passes it to Consumer#accept(Object) (code no model or summary answers may run there), which may "
                    + "write into it){}");
            assertThat(returned(scan, CLOSED, "knownSink")).isEqualTo("\"/a/**\"");
            return null;
        });
    }
}
