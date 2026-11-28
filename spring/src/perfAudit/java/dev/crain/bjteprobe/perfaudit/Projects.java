package dev.crain.bjteprobe.perfaudit;

import dev.crain.bjteprobe.classfile.Inputs;
import dev.crain.bjteprobe.cli.ClasspathFile;
import dev.crain.bjteprobe.code.input.Input;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.Fixtures;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.SequencedSet;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;
import javax.tools.ToolProvider;

/**
 * The projects the harness scans, by name:
 * <ul>
 * <li>{@code small}: a few pure-Java files, compiled here;</li>
 * <li>{@code synthetic:N}: N generated classes;</li>
 * <li>{@code fixture:boot-4.2}: a fixture generation's main source set, with its libraries, and
 * {@code fixture:boot-4.2-reactive} (or any other source set's name after the generation) for another of its source
 * sets as a scan of its own;</li>
 * <li>{@code corpus:<name>}: an external corpus, one scan per {@code <name>.classpath} file in the directory the
 * {@code perfaudit.corpus} system property names ({@code -PperfAudit.corpus=<dir>}), in {@code bprobe}'s
 * {@code .classpath} format ({@code classes=}, {@code resources=} and {@code lib=} lines, read by the cli's
 * {@link ClasspathFile}); and {@code corpus:all}, every file's application as one scan with the union of their
 * libraries.</li>
 * </ul>
 * With no corpus, the harness runs on the fixture matrix.
 */
final class Projects {
    private Projects() {
    }

    /** What to scan, and the names queries use in it. */
    record Project(String name, String kind, List<Path> application, List<Path> libraries, boolean spring, Anchors anchors) {
        Input input() {
            Inputs.Builder builder = Inputs.builder();
            application.forEach(builder::application);
            if (!libraries.isEmpty()) {
                libraries.forEach(builder::library);
                builder.librariesComplete(true);
            }
            return builder.build();
        }

        Project named(String other) {
            return new Project(other, kind, application, libraries, spring, anchors);
        }
    }

    /**
     * Names in the project that queries pick out: a class's simple name, for the selective joins; and for the
     * spring shapes, a flow (subject and sink) that exists there.
     */
    record Anchors(String simpleName, Optional<String> flowSubject, Optional<String> flowSink) {
    }

    static Path out() {
        return Path.of(System.getProperty("perfaudit.out", "build/perf-audit"));
    }

    /** The fixture generations, oldest first. */
    static final List<String> GENERATIONS = List.of("boot-2.7", "boot-3.5", "boot-4.2");

    static Project named(String name) {
        String[] parts = name.split(":", 2);
        return switch (parts[0]) {
            case "small" -> small();
            case "synthetic" -> synthetic(Integer.parseInt(parts[1]));
            case "fixture" -> fixture(parts[1]);
            case "corpus" -> corpus(parts[1]);
            default -> throw new IllegalArgumentException("No project " + name + "; projects are small, synthetic:N, fixture:<generation>[-<source set>], "
                    + "corpus:<name> and corpus:all");
        };
    }

    /**
     * The real projects a run measures by default: each scan of the corpus and the corpus as one scan when there is a
     * corpus; the fixture generations otherwise.
     */
    static List<String> real() {
        List<String> names = corpusNames();
        if (names.isEmpty()) {
            return GENERATIONS.stream().map(generation -> "fixture:" + generation).toList();
        }
        List<String> all = new ArrayList<>(names.stream().map(name -> "corpus:" + name).toList());
        if (names.size() > 1) {
            all.add("corpus:all");
        }
        return all;
    }

    // ---- small: a few pure-Java files, no Spring ----

    static Project small() {
        Path dir = out().resolve("gen/small");
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("demo/shop/Audited.java", """
                package demo.shop;
                import java.lang.annotation.*;
                @Retention(RetentionPolicy.RUNTIME) @Target({ElementType.TYPE, ElementType.METHOD})
                public @interface Audited { String value() default ""; }
                """);
        sources.put("demo/shop/Order.java", """
                package demo.shop;
                import java.math.BigDecimal;
                import java.util.ArrayList;
                import java.util.List;
                @Audited("orders")
                public class Order {
                    private final long id;
                    private final Customer customer;
                    private final List<Line> lines = new ArrayList<>();
                    private String status = "NEW";
                    public Order(long id, Customer customer) { this.id = id; this.customer = customer; }
                    public long id() { return id; }
                    public Customer customer() { return customer; }
                    public void add(String sku, int quantity, BigDecimal price) { lines.add(new Line(sku, quantity, price)); }
                    public BigDecimal total() {
                        BigDecimal total = BigDecimal.ZERO;
                        for (Line line : lines) { total = total.add(line.price().multiply(BigDecimal.valueOf(line.quantity()))); }
                        return total;
                    }
                    @Audited public void ship() { status = "SHIPPED"; }
                    @Deprecated public String status() { return status; }
                    public record Line(String sku, int quantity, BigDecimal price) { }
                }
                """);
        sources.put("demo/shop/Customer.java", """
                package demo.shop;
                public record Customer(long id, String name, String email) {
                    public static Customer of(long id, String name) { return new Customer(id, name, name.toLowerCase() + "@example.com"); }
                    public String display() { return name + " <" + email + ">"; }
                }
                """);
        sources.put("demo/shop/OrderRepository.java", """
                package demo.shop;
                import java.util.Optional;
                public interface OrderRepository {
                    Optional<Order> find(long id);
                    void save(Order order);
                    default Order require(long id) { return find(id).orElseThrow(); }
                }
                """);
        sources.put("demo/shop/InMemoryOrders.java", """
                package demo.shop;
                import java.util.HashMap;
                import java.util.Map;
                import java.util.Optional;
                public class InMemoryOrders implements OrderRepository {
                    private final Map<Long, Order> orders = new HashMap<>();
                    @Override public Optional<Order> find(long id) { return Optional.ofNullable(orders.get(id)); }
                    @Override public void save(Order order) { orders.put(order.id(), order); }
                }
                """);
        sources.put("demo/shop/OrderService.java", """
                package demo.shop;
                import java.math.BigDecimal;
                @Audited("service")
                public class OrderService {
                    private final OrderRepository repository;
                    private long next = 1;
                    public OrderService(OrderRepository repository) { this.repository = repository; }
                    public Order open(Customer customer) { Order order = new Order(next++, customer); repository.save(order); return order; }
                    public BigDecimal checkout(long id) { Order order = repository.require(id); order.ship(); return order.total(); }
                    static String describe(Order order) { return order.customer().display() + ": " + order.total(); }
                }
                """);
        compile(dir, sources, List.of());
        return new Project("small", "small", List.of(dir.resolve("classes")), List.of(), false,
                new Anchors("Order", Optional.empty(), Optional.empty()));
    }

    // ---- synthetic: N classes with methods, fields and annotations ----

    /**
     * {@code n} classes in packages of 100: each has 3 fields, a constructor and 5 methods (one static, one calling
     * the previous class), and every 5th class and 10th method carries an annotation. Compiled once into the build
     * directory and reused.
     */
    static Project synthetic(int n) {
        Path dir = out().resolve("gen/synthetic-" + n);
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("syn/Marked.java", """
                package syn;
                import java.lang.annotation.*;
                @Retention(RetentionPolicy.RUNTIME) @Target({ElementType.TYPE, ElementType.METHOD, ElementType.FIELD})
                public @interface Marked { String value() default ""; int level() default 0; }
                """);
        sources.put("syn/Node.java", """
                package syn;
                public interface Node { long id(); String name(); }
                """);
        for (int i = 0; i < n; i++) {
            String pkg = "syn.p" + (i / 100);
            String prev = i == 0 ? "syn.Node" : "syn.p" + ((i - 1) / 100) + ".C" + (i - 1);
            StringBuilder java = new StringBuilder();
            java.append("package ").append(pkg).append(";\n");
            if (i % 5 == 0) {
                java.append("@syn.Marked(value = \"c").append(i).append("\", level = ").append(i % 3).append(")\n");
            }
            java.append("public class C").append(i).append(" implements syn.Node {\n");
            java.append("    private final long id;\n    private String name;\n    private ").append(prev).append(" previous;\n");
            java.append("    public C").append(i).append("(long id, String name) { this.id = id; this.name = name; }\n");
            java.append("    @Override public long id() { return id; }\n");
            java.append(i % 10 == 0 ? "    @syn.Marked(\"name\")\n" : "").append("    @Override public String name() { return name; }\n");
            java.append("    public void rename(String name, int times) { this.name = name.repeat(times); }\n");
            java.append("    public long link(").append(prev).append(" previous) { this.previous = previous; return previous.id() + id; }\n");
            java.append("    public static C").append(i).append(" of(long id) { return new C").append(i).append("(id, \"c\" + id); }\n");
            java.append("}\n");
            sources.put(pkg.replace('.', '/') + "/C" + i + ".java", java.toString());
        }
        compile(dir, sources, List.of());
        return new Project("synthetic:" + n, "synthetic", List.of(dir.resolve("classes")), List.of(), false,
                new Anchors("C" + (n / 2), Optional.empty(), Optional.empty()));
    }

    // ---- the engine's fixtures ----

    /** {@code boot-4.2}, its main source set; {@code boot-4.2-reactive}, its {@code reactive} source set. */
    static Project fixture(String name) {
        int dash = name.lastIndexOf('-');
        boolean other = dash > 0 && name.substring(dash + 1).chars().allMatch(Character::isLetter);
        String generation = other ? name.substring(0, dash) : name;
        Fixture fixture = Fixtures.named(generation);
        Fixture.SourceSet set = other ? fixture.sourceSet(name.substring(dash + 1)) : fixture.main();
        List<Path> application = new ArrayList<>(set.classes());
        application.add(set.resources());
        List<Path> libraries = set.libraries().stream().map(Fixture.Library::path).toList();
        Anchors anchors;
        if (other) {
            anchors = new Anchors(largestClass(application), Optional.empty(), Optional.empty());
        } else {
            boolean lineage = generation.equals("boot-4.2");
            anchors = new Anchors("GreetingController", Optional.of(lineage ? "fixture.lineage.PayEntry#salary" : "fixture.web.Greeting#message"),
                    Optional.of(lineage ? "fixture.lineage.LedgerDto" : "fixture.web.Greeting"));
        }
        return new Project("fixture:" + name, "fixture", application, libraries, true, anchors);
    }

    // ---- an external corpus ----

    /** The corpus directory, when {@code perfaudit.corpus} names one. */
    static Optional<Path> corpusDir() {
        String dir = System.getProperty("perfaudit.corpus", "");
        return dir.isBlank() ? Optional.empty() : Optional.of(Path.of(dir));
    }

    /** The corpus's scans: the {@code .classpath} files' names without the extension, sorted. */
    static List<String> corpusNames() {
        Optional<Path> dir = corpusDir();
        if (dir.isEmpty()) {
            return List.of();
        }
        if (!Files.isDirectory(dir.get())) {
            throw new IllegalArgumentException("perfaudit.corpus: no directory " + dir.get());
        }
        try (Stream<Path> files = Files.list(dir.get())) {
            return files.map(file -> file.getFileName().toString()).filter(file -> file.endsWith(".classpath"))
                    .map(file -> file.substring(0, file.length() - ".classpath".length())).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * One {@code .classpath} file's scan, or {@code all}: every file's application as one scan, with the union of
     * their libraries. The anchors come from an optional {@code <name>.anchors} file beside it ({@code type=}, a class's
     * simple name; {@code flowSubject=} a field as {@code pkg.Type#field}, and {@code flowSink=} a type whose
     * constructors are the sink); without one, the anchor type is the application's largest class and the flow shape
     * is skipped. For {@code all}, the first file's anchors.
     */
    static Project corpus(String name) {
        List<String> names = name.equals("all") ? corpusNames() : List.of(name);
        if (names.isEmpty()) {
            throw new IllegalArgumentException("corpus:" + name + " needs -PperfAudit.corpus=<dir>, a directory of .classpath files");
        }
        Path dir = corpusDir().orElseThrow();
        List<Path> application = new ArrayList<>();
        SequencedSet<Path> libraries = new LinkedHashSet<>();
        for (String one : names) {
            ClasspathFile file = ClasspathFile.read(dir.resolve(one + ".classpath"));
            file.application().stream().filter(Files::exists).forEach(application::add);
            libraries.addAll(file.libraries());
        }
        Properties declared = new Properties();
        Path anchorsFile = dir.resolve(names.getFirst() + ".anchors");
        if (Files.isRegularFile(anchorsFile)) {
            try (var reader = Files.newBufferedReader(anchorsFile)) {
                declared.load(reader);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        String type = declared.getProperty("type", "").isBlank() ? largestClass(application) : declared.getProperty("type").strip();
        Optional<String> subject = Optional.ofNullable(declared.getProperty("flowSubject")).map(String::strip).filter(s -> !s.isEmpty());
        Optional<String> sink = Optional.ofNullable(declared.getProperty("flowSink")).map(String::strip).filter(s -> !s.isEmpty());
        if (subject.isPresent() != sink.isPresent()) {
            throw new IllegalArgumentException(anchorsFile + ": flowSubject and flowSink go together");
        }
        return new Project("corpus:" + name, "corpus", application, List.copyOf(libraries), true, new Anchors(type, subject, sink));
    }

    /**
     * The simple name of the largest top-level class file in {@code application} (directories and jars), a stand-in
     * for the class with the most members; {@code Object} when there is none.
     */
    static String largestClass(List<Path> application) {
        String best = "Object";
        long size = -1;
        for (Path entry : application) {
            if (Files.isDirectory(entry)) {
                try (Stream<Path> files = Files.walk(entry)) {
                    for (Path file : files.filter(Files::isRegularFile).toList()) {
                        String simple = simpleName(file.getFileName().toString());
                        long length = Files.size(file);
                        if (simple != null && (length > size || length == size && simple.compareTo(best) < 0)) {
                            best = simple;
                            size = length;
                        }
                    }
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            } else if (Files.isRegularFile(entry) && entry.toString().endsWith(".jar")) {
                try (JarFile jar = new JarFile(entry.toFile())) {
                    for (JarEntry file : jar.stream().toList()) {
                        String simple = simpleName(file.getName().substring(file.getName().lastIndexOf('/') + 1));
                        if (simple != null && (file.getSize() > size || file.getSize() == size && simple.compareTo(best) < 0)) {
                            best = simple;
                            size = file.getSize();
                        }
                    }
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        }
        return best;
    }

    private static String simpleName(String file) {
        if (!file.endsWith(".class") || file.contains("$") || file.equals("module-info.class") || file.equals("package-info.class")) {
            return null;
        }
        return file.substring(0, file.length() - ".class".length());
    }

    // ---- compiling generated sources ----

    /** Compiles {@code sources} into {@code dir/classes} with javac, once: a marker file records that it was done. */
    static void compile(Path dir, Map<String, String> sources, List<Path> classpath) {
        Path classes = dir.resolve("classes");
        Path marker = dir.resolve("compiled-" + Integer.toHexString(sources.hashCode()));
        if (Files.exists(marker)) {
            return;
        }
        try {
            Path src = dir.resolve("src");
            List<String> args = new ArrayList<>(List.of("-d", classes.toString(), "-encoding", "UTF-8", "-parameters", "-g", "-nowarn",
                    "-proc:none", "--release", "21"));
            if (!classpath.isEmpty()) {
                args.add("-cp");
                args.add(String.join(java.io.File.pathSeparator, classpath.stream().map(Path::toString).toList()));
            }
            for (Map.Entry<String, String> source : sources.entrySet()) {
                Path file = src.resolve(source.getKey());
                Files.createDirectories(file.getParent());
                Files.writeString(file, source.getValue());
                args.add(file.toString());
            }
            Files.createDirectories(classes);
            ByteArrayOutputStream errors = new ByteArrayOutputStream();
            int status = ToolProvider.getSystemJavaCompiler().run(null, null, errors, args.toArray(String[]::new));
            if (status != 0) {
                throw new IllegalStateException("javac failed for " + dir + ":\n" + errors.toString(StandardCharsets.UTF_8));
            }
            Files.writeString(marker, "");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
