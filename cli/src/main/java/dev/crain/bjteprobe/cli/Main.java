package dev.crain.bjteprobe.cli;

import dev.crain.bjteprobe.core.EngineThreads;
import dev.crain.bjteprobe.query.syntax.SourceText;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/**
 * {@code bprobe}: runs a query file on each source and prints the results (docs/cli.md). {@link #main} calls
 * {@link #run} and exits with its status: 0 it ran, 1 the query has errors, 2 a usage or I/O error, 3 an internal
 * error.
 */
public final class Main {
    /** The exit status of a run that ran. */
    public static final int OK = 0;
    /** The exit status of a query with errors, syntax or check, reported on standard error. */
    public static final int QUERY_ERRORS = 1;
    /** The exit status of a usage or I/O error ({@link UsageException}). */
    public static final int USAGE = 2;
    /** The exit status of an internal failure: a bug, reported with its stack trace. */
    public static final int INTERNAL = 3;

    private Main() {
    }

    /**
     * What a run sees of its process: where relative paths start, and whether standard input and standard output are
     * terminals ({@code --tui} needs both).
     */
    public record Environment(Path workingDirectory, boolean stdinIsTerminal, boolean stdoutIsTerminal) {
        public Environment(Path workingDirectory, boolean stdinIsTerminal) {
            this(workingDirectory, stdinIsTerminal, false);
        }

        /** The process's environment, with {@code in} a terminal only when it is {@code System.in} and one. */
        public static Environment of(InputStream in) {
            return new Environment(Path.of("").toAbsolutePath(), in == System.in && isTerminal(0), isTerminal(1));
        }

        /**
         * Whether file descriptor {@code fd} (0 or 1) is a terminal, whatever the other one is ({@code bprobe ... > out}):
         * {@link java.io.Console#isTerminal()} wants both. Where {@code /proc} says (Linux), from the device the fd links
         * to; else from {@code sh -c 'test -t <fd>'}; else the console's answer.
         */
        static boolean isTerminal(int fd) {
            try {
                Path link = Path.of("/proc/self/fd/" + fd);
                if (Files.isSymbolicLink(link)) {
                    String target = Files.readSymbolicLink(link).toString();
                    return target.startsWith("/dev/pts/") || target.startsWith("/dev/tty") || target.equals("/dev/console");
                }
            } catch (IOException | RuntimeException e) {
                // fall back to the console
            }
            // Elsewhere (macOS), ask a shell, which inherits the file descriptor: test -t <fd>.
            try {
                ProcessBuilder test = new ProcessBuilder("sh", "-c", "test -t " + fd).redirectError(ProcessBuilder.Redirect.DISCARD);
                if (fd == 0) {
                    test.redirectInput(ProcessBuilder.Redirect.INHERIT).redirectOutput(ProcessBuilder.Redirect.DISCARD);
                } else {
                    test.redirectOutput(ProcessBuilder.Redirect.INHERIT);
                }
                return test.start().waitFor() == 0;
            } catch (IOException | RuntimeException e) {
                java.io.Console console = System.console();
                return console != null && console.isTerminal();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }

    public static void main(String[] args) {
        PrintStream out = new PrintStream(new FileOutputStream(FileDescriptor.out), false, StandardCharsets.UTF_8);
        PrintStream err = new PrintStream(new FileOutputStream(FileDescriptor.err), true, StandardCharsets.UTF_8);
        // On a thread of the engine's, whose stack is deep enough for its nesting bounds whatever -Xss says.
        int[] status = {INTERNAL};
        Throwable[] failed = new Throwable[1];
        Thread work = EngineThreads.thread("bprobe", () -> {
            try {
                status[0] = run(args, System.in, out, err);
            } catch (Throwable e) {
                failed[0] = e;
            }
        });
        work.start();
        boolean interrupted = false;
        while (true) {
            try {
                work.join();
                break;
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
        out.flush();
        err.flush();
        // What run lets through (an Error but a stack overflow) ends the JVM as it would have on the main thread.
        if (failed[0] instanceof Error error) {
            throw error;
        }
        if (failed[0] instanceof RuntimeException exception) {
            throw exception;
        }
        System.exit(status[0]);
    }

    /**
     * Runs {@code bprobe} with {@code args}, reading the query from {@code in} when no {@code --query-file} is given,
     * and returns the exit status; the environment is the process's.
     */
    public static int run(String[] args, InputStream in, PrintStream out, PrintStream err) {
        return run(args, in, out, err, Environment.of(in));
    }

    /** As {@link #run(String[], InputStream, PrintStream, PrintStream)}, in {@code environment}. */
    public static int run(String[] args, InputStream in, PrintStream out, PrintStream err, Environment environment) {
        try {
            return new Main.Run(Arguments.parse(args), in, out, err, environment).run();
        } catch (UsageException e) {
            usage(err, e);
            return USAGE;
        } catch (RuntimeException | StackOverflowError e) {
            err.println("bprobe: internal error: " + e);
            e.printStackTrace(err);
            return INTERNAL;
        } finally {
            out.flush();
            err.flush();
        }
    }

    /** One invocation. */
    private static final class Run {
        private final Arguments arguments;
        private final InputStream in;
        private final PrintStream out;
        private final PrintStream err;
        private final Environment environment;

        Run(Arguments arguments, InputStream in, PrintStream out, PrintStream err, Environment environment) {
            this.arguments = arguments;
            this.in = in;
            this.out = out;
            this.err = err;
            this.environment = environment;
        }

        int run() {
            if (arguments.help()) {
                write(out, Arguments.USAGE);
                return OK;
            }
            if (arguments.version()) {
                write(out, "bprobe " + version() + "\n" + notices() + "\n");
                return OK;
            }
            if (arguments.tui()) {
                return Tui.main(arguments, environment);
            }
            Path cwd = environment.workingDirectory();
            List<Source> sources = Source.all(arguments.sources(), cwd);
            List<Path> paths = new ArrayList<>();
            for (String path : arguments.paths()) {
                Path dir = resolve(cwd, path, "--path");
                if (!Files.isDirectory(dir)) {
                    throw new UsageException("--path: no such directory: " + path);
                }
                paths.add(dir);
            }
            SourceText text;
            Path queryDirectory;
            if (arguments.queryFile().isPresent()) {
                String name = arguments.queryFile().get();
                Path file = resolve(cwd, name, "--query-file");
                text = new SourceText(name, readQuery(file, name));
                queryDirectory = file.toAbsolutePath().getParent();
            } else {
                if (environment.stdinIsTerminal()) {
                    throw new UsageException("no query: give --query-file, or pipe the query to standard input");
                }
                text = new SourceText("<stdin>", readStdin());
                queryDirectory = cwd;
            }
            QueryDocument document = QueryDocument.of(text, arguments.with(), arguments.assume());
            QueryLibrary library = new QueryLibrary(queryDirectory, paths);
            if (arguments.outputFile().isPresent()) {
                // Opening the output truncates it: it must not be anything this run reads.
                Path target = resolve(cwd, arguments.outputFile().get(), "--output-file");
                List<Path> inputs = new ArrayList<>();
                arguments.queryFile().ifPresent(name -> inputs.add(resolve(cwd, name, "--query-file")));
                for (Source source : sources) {
                    inputs.addAll(source.files());
                }
                for (Path input : inputs) {
                    if (sameFile(target, input)) {
                        throw new UsageException("--output-file: " + arguments.outputFile().get() + " is " + input
                                + ", which this run reads");
                    }
                }
            }
            try (Output output = Output.open(arguments.outputFile(), cwd, out)) {
                return run(document, library, sources, output);
            }
        }

        private int run(QueryDocument document, QueryLibrary library, List<Source> sources, Output output) {
            return ScanRun.run(document, library, sources.stream().map(ScanRun.Target::of).toList(), arguments.format(), arguments.verbosity(),
                    output, err, ScanRun.Listener.NONE);
        }

        private String readQuery(Path file, String name) {
            if (Files.isDirectory(file)) {
                throw new UsageException("--query-file: " + name + " is a directory");
            }
            try {
                return decode(Files.readAllBytes(file), name);
            } catch (NoSuchFileException e) {
                throw new UsageException("--query-file: no such file: " + name);
            } catch (IOException e) {
                throw new UsageException("--query-file: cannot read " + name + ": " + reason(e));
            }
        }

        private String readStdin() {
            try {
                return decode(in.readAllBytes(), "standard input");
            } catch (IOException e) {
                throw new UsageException("cannot read standard input: " + reason(e));
            }
        }
    }

    /** A usage or I/O error, as the command reports it: one line on standard error. */
    static void usage(PrintStream err, UsageException e) {
        err.println("bprobe: " + e.getMessage() + " (see bprobe --help)");
    }

    private static boolean sameFile(Path a, Path b) {
        try {
            return Files.exists(a) && Files.exists(b) ? Files.isSameFile(a, b) : a.toAbsolutePath().normalize().equals(b.toAbsolutePath().normalize());
        } catch (IOException e) {
            return false;
        }
    }

    static Path resolve(Path cwd, String path, String flag) {
        try {
            return cwd.resolve(path);
        } catch (InvalidPathException e) {
            throw new UsageException(flag + ": not a path: '" + path + "'");
        }
    }

    /** UTF-8, strictly: a malformed file is an I/O error rather than text with replacement characters. A BOM is dropped. */
    static String decode(byte[] bytes, String name) throws IOException {
        try {
            String text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
            return text.startsWith("\uFEFF") ? text.substring(1) : text;
        } catch (CharacterCodingException e) {
            throw new UsageException(name + " is not UTF-8 text");
        }
    }

    /** An I/O failure in a few words: {@code no such file}, {@code permission denied}, or the exception's message. */
    static String reason(Throwable e) {
        return switch (e) {
            case NoSuchFileException missing -> "no such file";
            case AccessDeniedException denied -> "permission denied";
            case FileSystemException other when other.getReason() != null -> other.getReason();
            case null -> "unknown error";
            default -> e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        };
    }

    static String version() {
        try (InputStream in = Main.class.getResourceAsStream("version.properties")) {
            Properties properties = new Properties();
            if (in != null) {
                properties.load(in);
            }
            return properties.getProperty("version", "unknown");
        } catch (IOException e) {
            return "unknown";
        }
    }

    /**
     * The libraries the executable includes, with their licenses:
     * {@code includes Lanterna 3.1.5 (LGPL-3.0), SnakeYAML 2.7 (Apache-2.0); see META-INF/licenses}. The versions are
     * read from the libraries' own {@code META-INF/maven/.../pom.properties}, so they are those of the classes bundled.
     */
    static String notices() {
        return "includes Lanterna " + libraryVersion("com.googlecode.lanterna", "lanterna") + " (LGPL-3.0), SnakeYAML "
                + libraryVersion("org.yaml", "snakeyaml") + " (Apache-2.0); see META-INF/licenses";
    }

    private static String libraryVersion(String group, String artifact) {
        try (InputStream in = Main.class.getClassLoader().getResourceAsStream("META-INF/maven/" + group + "/" + artifact + "/pom.properties")) {
            Properties properties = new Properties();
            if (in != null) {
                properties.load(in);
            }
            return properties.getProperty("version", "unknown");
        } catch (IOException e) {
            return "unknown";
        }
    }

    static void write(OutputStream out, String text) {
        try {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
