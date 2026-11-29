package dev.crain.bjteprobe.dataflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.crain.bjteprobe.classfile.ClassFileCodeIndex;
import dev.crain.bjteprobe.classfile.Inputs;
import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.input.Input;
import dev.crain.bjteprobe.code.ir.FieldRef;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Tri;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@link FlowSearch} on object graphs with cycles (JPA entities that refer to each other: an owner holds its pets, a
 * pet its owner), compiled when the test runs: a library sink, and the application that passes the objects to it.
 */
class FlowSearchTest {
    private static final Map<String, String> LIBRARY = Map.of(
            "lib/Db.java", """
                    package lib;
                    public class Db {
                        public void query(Object value) { }
                        public void save(Object value) { }
                    }
                    """,
            "lib/Repo.java", """
                    package lib;
                    public interface Repo<T> {
                        java.util.List<T> all();
                    }
                    """);

    private static final Map<String, String> APPLICATION = Map.of(
            "app/Form.java", """
                    package app;
                    public class Form {
                        public String query;
                    }
                    """,
            "app/Owner.java", """
                    package app;
                    public class Owner {
                        public String name;
                        public Pet pet;
                        public Owner() { }
                        public Owner(String name) {
                            this.name = name;
                            this.pet = new Pet(this);
                        }
                    }
                    """,
            "app/Pet.java", """
                    package app;
                    import java.util.List;
                    public class Pet {
                        public Owner owner;
                        public List<Owner> owners;
                        public Pet() { }
                        public Pet(Owner owner) { this.owner = owner; }
                    }
                    """,
            "app/Node.java", """
                    package app;
                    public class Node {
                        public String label;
                        public Node child;
                        public Node(String label, int depth) {
                            this.label = label;
                            if (depth > 0) {
                                this.child = new Node(label + "/", depth - 1);
                            }
                        }
                    }
                    """,
            "app/Entry.java", """
                    package app;
                    import java.util.List;
                    import lib.Db;
                    import lib.Repo;
                    // Parameter sources and return sinks: a string entering by entry's second parameter reaches Db#query
                    // through a helper; forms returns what a library's repository gives, a list of Forms.
                    public class Entry {
                        public void entry(Db db, String q, String other) {
                            helper(db, q);
                            db.save(other);
                        }
                        void helper(Db db, String s) {
                            db.query("select " + s);
                        }
                        public List<Form> forms(FormRepo repo) {
                            return repo.all();
                        }
                    }
                    """,
            "app/FormRepo.java", """
                    package app;
                    // As a Spring Data repository: all() is declared List<T> in the library's Repo.
                    public interface FormRepo extends lib.Repo<Form> {
                    }
                    """,
            "app/Service.java", """
                    package app;
                    import java.util.ArrayList;
                    import java.util.List;
                    import lib.Db;
                    public class Service {
                        // The constructors make the cycle: the owner's pet points back at the owner.
                        public void byConstructor(Db db, Form form) {
                            db.query(new Owner(form.query));
                        }
                        // This method makes it, through a list: the owner holds the pet, the pet a list holding the owner.
                        public void byWrites(Db db, Form form) {
                            Owner owner = new Owner();
                            Pet pet = new Pet();
                            List<Owner> owners = new ArrayList<>();
                            owner.name = form.query;
                            owner.pet = pet;
                            pet.owners = owners;
                            owners.add(owner);
                            db.query(owner);
                        }
                        // The same cycle, given to a call nothing models: it is read too, to say a flow may hide there.
                        public void bySave(Db db, Form form) {
                            db.save(new Owner(form.query));
                        }
                        // No cycle, but the constructor's own object nests again and again, each time a new value.
                        public void byTree(Db db, Form form) {
                            db.query(new Node(form.query, 3));
                        }
                    }
                    """);

    @TempDir
    static Path dir;

    private static Input input;
    private static CodeIndex index;

    @BeforeAll
    static void compile() throws IOException {
        Path library = javac("lib", LIBRARY, List.of());
        Path application = javac("app", APPLICATION, List.of(library));
        input = Inputs.builder().application(application).library(library).librariesComplete(true).build();
        index = ClassFileCodeIndex.of(input);
    }

    @AfterAll
    static void close() {
        input.close();
    }

    private static Path javac(String name, Map<String, String> sources, List<Path> classpath) throws IOException {
        Path out = Files.createDirectories(dir.resolve(name));
        Path src = Files.createDirectories(dir.resolve(name + "-src"));
        List<String> args = new ArrayList<>(List.of("-d", out.toString(), "-g", "-parameters", "-proc:none"));
        if (!classpath.isEmpty()) {
            args.addAll(List.of("-classpath", classpath.stream().map(Path::toString).collect(Collectors.joining(java.io.File.pathSeparator))));
        }
        for (Map.Entry<String, String> source : sources.entrySet()) {
            Path file = src.resolve(source.getKey());
            Files.createDirectories(file.getParent());
            Files.writeString(file, source.getValue());
            args.add(file.toString());
        }
        ByteArrayOutputStream errors = new ByteArrayOutputStream();
        int status = ToolProvider.getSystemJavaCompiler().run(null, null, errors, args.toArray(String[]::new));
        assertThat(status).as(errors.toString(StandardCharsets.UTF_8)).isZero();
        return out;
    }

    /** Form's fields: what the request gave. */
    private static final FlowSearch.Subject FORM = new FlowSearch.Subject() {
        @Override
        public Tri field(FieldRef field) {
            return field.owner().equals(TypeName.of("app.Form")) ? Tri.TRUE : Tri.FALSE;
        }

        @Override
        public List<FieldRef> heldBy(TypeName type) {
            return type.equals(TypeName.of("app.Form")) ? List.of(new FieldRef(type, "query", dev.crain.bjteprobe.code.JvmType.of(TypeName.of("java.lang.String"))))
                    : List.of();
        }
    };

    private static final FlowSearch.Endpoint QUERY = method -> method.owner().equals(TypeName.of("lib.Db")) && method.name().equals("query")
            ? Tri.TRUE : Tri.FALSE;

    /** Where Form's fields reach Db#query, at the default flowDepth. */
    private static FlowSearch.Result search() {
        return search(FlowSearch.FLOW_DEPTH);
    }

    /** Where Form's fields reach Db#query, reading objects of one allocation site at most {@code flowDepth} deep. */
    private static FlowSearch.Result search(int flowDepth) {
        List<MethodRef> methods = new ArrayList<>();
        for (TypeInfo type : index.applicationTypes()) {
            for (MethodInfo method : type.methods()) {
                if (method.hasCode()) {
                    methods.add(method.ref());
                }
            }
        }
        return new FlowSearch(Summaries.of(index), methods).toSink(FORM, QUERY, Optional.empty(), Optional.empty(), flowDepth);
    }

    private static List<String> hits(FlowSearch.Result result, String via) {
        return result.hits().stream().filter(hit -> hit.via().name().equals(via))
                .map(hit -> hit.at() + " " + hit.kind() + " " + hit.field().name() + " from " + hit.origin()).toList();
    }

    /**
     * An object met again inside itself (an owner's pet's owner) is not read again: everything in it is already being
     * reported at the shorter place. The search ends, finds the subject where it is, and nothing is cut, so a cycle
     * alone leaves the result complete.
     */
    @Test
    void aCycleInTheObjectGraphEnds() {
        FlowSearch.Result result = search();
        assertThat(hits(result, "byConstructor")).containsExactly("arg0.name DIRECT query from p1(form)");
        assertThat(hits(result, "byWrites")).containsExactly("arg0.name DIRECT query from p1(form)");
        assertThat(gaps(result, "byConstructor")).isEmpty();
        assertThat(gaps(result, "byWrites")).isEmpty();
        // Given to Db#save, which nothing models: the owner holds the subject, so a flow may hide there.
        assertThat(gaps(result, "bySave")).extracting(Diagnostic::code).containsExactly("FLOW_UNMODELLED");
    }

    /** Strings, followed as values: a class whose fields the search doesn't read. */
    private static final FlowSearch.Subject STRING = new FlowSearch.Subject() {
        @Override
        public Tri field(FieldRef field) {
            return Tri.FALSE;
        }

        @Override
        public List<FieldRef> heldBy(TypeName type) {
            return List.of();
        }

        @Override
        public Tri value(TypeName type) {
            return Tri.of(type.binaryName().equals("java.lang.String"));
        }
    };

    private static FlowSearch searcher() {
        List<MethodRef> methods = new ArrayList<>();
        for (TypeInfo type : index.applicationTypes()) {
            for (MethodInfo method : type.methods()) {
                if (method.hasCode()) {
                    methods.add(method.ref());
                }
            }
        }
        return new FlowSearch(Summaries.of(index), methods);
    }

    /**
     * The call-site index built in steps (cli-index: a prime that stops between two methods, then a use that carries
     * on) is the index built in one go, and so are the searches over it; a step that's asked to stop after each method
     * reads one method a step.
     */
    @Test
    void anIndexBuiltInStepsIsTheIndexBuiltAtOnce() {
        FlowSearch whole = searcher();
        FlowSearch stepped = searcher();
        assertThat(stepped.indexedMethods()).isZero();
        int steps = 0;
        while (!stepped.index(() -> true)) {
            steps++;
            assertThat(stepped.indexedMethods()).isEqualTo(steps);
        }
        assertThat(steps + 1).isEqualTo(stepped.methodCount());
        long before = FlowSearch.indexedByThisThread();
        assertThat(stepped.index(() -> true)).isTrue();
        assertThat(FlowSearch.indexedByThisThread()).isEqualTo(before);
        for (TypeInfo type : index.applicationTypes()) {
            for (MethodInfo method : type.methods()) {
                assertThat(stepped.calls(method.ref())).isEqualTo(whole.calls(method.ref()));
            }
        }
        // Stopped part way, then used: the use builds the rest.
        FlowSearch half = searcher();
        assertThat(half.index(() -> true)).isFalse();
        assertThat(half.toSink(FORM, QUERY, Optional.empty(), Optional.empty(), FlowSearch.FLOW_DEPTH))
                .isEqualTo(whole.toSink(FORM, QUERY, Optional.empty(), Optional.empty(), FlowSearch.FLOW_DEPTH));
        assertThat(half.indexedMethods()).isEqualTo(half.methodCount());
    }

    /**
     * A method whose reading throws: a use of the index throws, then keeps the index as far as it got. A prime's step
     * that throws leaves the method to the next use, which throws as it would have with no prime: a failed prime must not
     * mark the index complete, or the statement after it would answer from a partial index without the exception.
     */
    @Test
    void aMethodThatThrowsIsLeftToTheNextUse() {
        CallResolver cha = new ChaResolver(index, Summaries.Options.DEFAULTS.maxTargets());
        CallResolver throwing = invocation -> {
            if (invocation.method().name().equals("query")) {
                throw new IllegalStateException("no resolution for " + invocation.method());
            }
            return cha.targets(invocation);
        };
        MethodRef entry = index.applicationTypes().stream().flatMap(type -> type.methods().stream()).map(MethodInfo::ref)
                .filter(method -> method.name().equals("entry")).findFirst().orElseThrow();

        FlowSearch used = searcher(throwing);
        assertThatThrownBy(() -> used.calls(entry)).isInstanceOf(IllegalStateException.class);
        assertThat(used.indexedMethods()).isEqualTo(used.methodCount());
        assertThat(used.calls(entry)).isNotNull();

        FlowSearch primed = searcher(throwing);
        assertThatThrownBy(() -> primed.index(() -> false)).isInstanceOf(IllegalStateException.class);
        assertThat(primed.indexedMethods()).isLessThan(primed.methodCount());
        assertThatThrownBy(() -> primed.calls(entry)).isInstanceOf(IllegalStateException.class);
        assertThat(primed.indexedMethods()).isEqualTo(primed.methodCount());
    }

    private static FlowSearch searcher(CallResolver resolver) {
        List<MethodRef> methods = new ArrayList<>();
        for (TypeInfo type : index.applicationTypes()) {
            for (MethodInfo method : type.methods()) {
                if (method.hasCode()) {
                    methods.add(method.ref());
                }
            }
        }
        return new FlowSearch(new Summaries(index, resolver, JdkModels.all(), Summaries.Options.DEFAULTS), methods);
    }

    /**
     * A source of parameters: a value entering entry by its second parameter (index 1) is followed up from Db#query's
     * argument, through the helper, to that parameter. Its third doesn't reach the sink; and with the first chosen
     * instead, nothing does.
     */
    @Test
    void aParameterIsASource() {
        FlowSearch.Parameters q = (method, index) -> Tri.of(method.name().equals("entry") && index == 1);
        FlowSearch.Result result = searcher().toSink(STRING, QUERY, Optional.empty(), q, FlowSearch.FLOW_DEPTH);
        assertThat(result.hits()).extracting(hit -> hit.start().name() + " " + hit.at() + " " + hit.kind() + " " + hit.via().name() + " " + hit.origin()
                + " " + hit.field()).containsExactly("entry arg0 DERIVED entry p1(q) null");
        FlowSearch.Parameters db = (method, index) -> Tri.of(method.name().equals("entry") && index == 0);
        assertThat(searcher().toSink(STRING, QUERY, Optional.empty(), db, FlowSearch.FLOW_DEPTH).hits()).isEmpty();
        // A source alone: where the second and third parameters go, up to where they leave analysed code; shorter routes
        // first.
        FlowSearch.Parameters both = (method, index) -> Tri.of(method.name().equals("entry") && index >= 1);
        assertThat(searcher().fromParameters(STRING, both, FlowSearch.FLOW_DEPTH).hits())
                .extracting(hit -> hit.end().owner().simpleName() + "#" + hit.end().name() + " " + hit.at() + " " + hit.origin())
                .containsExactlyInAnyOrder("Db#query arg0 p1(q)", "Db#save arg0 p2(other)");
        assertThat(searcher().fromParameters(STRING, both, FlowSearch.FLOW_DEPTH).hits()).extracting(hit -> hit.route().size())
                .isSorted();
    }

    /**
     * A sink's return: Form's field reaches forms' return as the elements of the list a library's repository gives,
     * read from its declared {@code List<T>}, T bound to Form by the application's {@code FormRepo extends Repo<Form>}.
     */
    @Test
    void aReturnIsASink() {
        FlowSearch.Endpoint forms = method -> Tri.of(method.name().equals("forms"));
        FlowSearch.Endpoint all = method -> Tri.of(method.name().equals("all"));
        FlowSearch.Result result = searcher().toReturn(FORM, forms, Optional.of(all), Optional.empty(), FlowSearch.FLOW_DEPTH);
        assertThat(result.hits()).extracting(hit -> hit.start().name() + " -> " + hit.end().name() + " " + hit.param() + " " + hit.at() + " "
                + hit.kind() + " " + hit.field().name()).containsExactly("all -> forms -1 return[].query DIRECT query");
    }

    private static List<Diagnostic> gaps(FlowSearch.Result result, String in) {
        return result.gaps().stream().filter(gap -> gap.at().render().contains("#" + in + "(")).toList();
    }

    /**
     * An object whose constructor builds another of its own kind from what it was given (a tree) nests a new value each
     * time, so no object repeats. The search stops where one allocation site nests deeper than {@code flowDepth} (by
     * default {@link FlowSearch#FLOW_DEPTH}, 16), and says so, naming the setting: the result is partial, FLOW_CUT at
     * that sink.
     */
    @Test
    void anEverDeeperObjectIsCutAndSaysSo() {
        assertThat(FlowSearch.FLOW_DEPTH).isEqualTo(16);
        assertTreeCutAt(search(), FlowSearch.FLOW_DEPTH);
    }

    /**
     * {@code flowDepth} moves the cut: lowered, the walk stops sooner; raised, it reads deeper. A cycle ends whatever
     * it is, since an object met again inside itself isn't read again, so the cycles are complete even at 1.
     */
    @Test
    void flowDepthRaisesAndLowersTheCut() {
        assertTreeCutAt(search(4), 4);
        assertTreeCutAt(search(32), 32);
        FlowSearch.Result shallowest = search(1);
        assertTreeCutAt(shallowest, 1);
        assertThat(hits(shallowest, "byConstructor")).containsExactly("arg0.name DIRECT query from p1(form)");
        assertThat(gaps(shallowest, "byConstructor")).isEmpty();
        assertThat(gaps(shallowest, "byWrites")).isEmpty();
        assertThatThrownBy(() -> search(0)).isInstanceOf(IllegalArgumentException.class).hasMessage("flowDepth is at least 1, not 0");
    }

    /** The tree's labels: the new Node's, then one for each node its constructor nests, {@code depth} deep; then FLOW_CUT. */
    private static void assertTreeCutAt(FlowSearch.Result result, int depth) {
        List<String> tree = hits(result, "byTree");
        assertThat(tree).hasSize(1 + depth).contains("arg0.label DIRECT query from p1(form)",
                "arg0" + ".child".repeat(depth) + ".label DERIVED query from p1(form)");
        assertThat(tree).noneMatch(hit -> hit.startsWith("arg0" + ".child".repeat(depth + 1)));
        assertThat(result.complete()).isFalse();
        assertThat(gaps(result, "byTree")).extracting(Diagnostic::code).containsExactly("FLOW_CUT");
        assertThat(gaps(result, "byTree")).extracting(Diagnostic::message).singleElement().asString()
                .contains("Db#query's parameter 0").contains("Node#<init>").contains("nest more than flowDepth " + depth + " deep");
    }
}
