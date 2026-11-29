package dev.crain.bjteprobe.cli;

import dev.crain.bjteprobe.core.Rendering;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * bprobe's command line, parsed by hand: about ten flags, each spelled out ({@code --sources a b --query-file q}).
 * {@code --sources} takes every argument up to the next {@code --flag}; {@code --path} may repeat; every other flag
 * may be given once. A mistake is a {@link UsageException} naming the flag.
 */
public record Arguments(List<String> sources, Optional<String> queryFile, Optional<String> outputFile, Format format, List<String> paths,
        Optional<String> with, Optional<String> assume, Optional<Rendering.Verbosity> verbosity, boolean tui, boolean noIndex, boolean help,
        boolean version) {

    public Arguments {
        sources = List.copyOf(sources);
        paths = List.copyOf(paths);
    }

    /** The output formats: {@code text} is what the goldens print, {@code jsonl} one JSON object per line. */
    public enum Format {
        TEXT, JSONL;

        static Format of(String text) {
            return switch (text) {
                case "text" -> TEXT;
                case "jsonl" -> JSONL;
                default -> throw new UsageException("--output-format is text or jsonl, not '" + text + "'");
            };
        }
    }

    public static final String USAGE = """
            Usage: bprobe --sources <path>... [options]

            Runs a query file on each source and prints the results.

              --sources <path>...      what to scan, one scan per path, in order:
                                         a Spring Boot jar or war (with its libraries),
                                         a .classpath file (classes=, resources= and lib= lines),
                                         or a class directory or plain jar (classes only)
                                       each scan is named by the file's stem (employee-service.jar -> employee-service)
              --query-file <file>      the query file; without it, the query is read from standard input
              --output-file <file>     where to write the output; without it, standard output
              --output-format <fmt>    text (the default) or jsonl
              --path <dir>             where `import def ... from "f.query"` looks after the query file's directory
                                         (the working directory for standard input); may be repeated
              --with '<settings>'      settings for every statement: --with 'domain spring, flowDepth 32'
              --assume '<assumptions>' assumptions for every statement: --assume 'profiles("prod"), config closed'
              --timeout <seconds>      how long each statement may run before it stops with the rows it has
                                         (default 60, 0 for no limit); the same as --with 'timeout <seconds>'
              --verbosity <level>      how call sites and places print: short (the default) or full;
                                         overrides the query's own `with verbosity`
              --tui                    the full-screen front end
              --no-index               with --tui, no background call-site indexing
              --help                   this text
              --version                the version

            Exit status: 0 it ran, 1 the query has errors, 2 a usage or I/O error, 3 an internal error.
            """;

    /** Parses {@code args}; {@code --help} or {@code --version} anywhere wins over every other flag and mistake. */
    public static Arguments parse(String[] args) {
        for (String arg : args) {
            if (arg.equals("--help")) {
                return new Arguments(List.of(), Optional.empty(), Optional.empty(), Format.TEXT, List.of(), Optional.empty(), Optional.empty(),
                        Optional.empty(), false, false, true, false);
            }
        }
        for (String arg : args) {
            if (arg.equals("--version")) {
                return new Arguments(List.of(), Optional.empty(), Optional.empty(), Format.TEXT, List.of(), Optional.empty(), Optional.empty(),
                        Optional.empty(), false, false, false, true);
            }
        }
        List<String> sources = null;
        String queryFile = null;
        String outputFile = null;
        String format = null;
        List<String> paths = new ArrayList<>();
        String with = null;
        String assume = null;
        String timeout = null;
        String verbosity = null;
        boolean tui = false;
        boolean noIndex = false;
        int i = 0;
        while (i < args.length) {
            String flag = args[i++];
            switch (flag) {
                case "--sources" -> {
                    once(sources, flag);
                    sources = new ArrayList<>();
                    while (i < args.length && !isFlag(args[i])) {
                        String source = args[i++];
                        if (source.isEmpty()) {
                            throw new UsageException("--sources has an empty path");
                        }
                        sources.add(source);
                    }
                    if (sources.isEmpty()) {
                        throw new UsageException("--sources needs at least one path");
                    }
                }
                case "--query-file" -> queryFile = once(queryFile, flag, value(args, i++, flag, "a file"));
                case "--output-file" -> outputFile = once(outputFile, flag, value(args, i++, flag, "a file"));
                case "--output-format" -> format = once(format, flag, value(args, i++, flag, "text or jsonl"));
                case "--path" -> paths.add(value(args, i++, flag, "a directory"));
                case "--with" -> with = once(with, flag, value(args, i++, flag, "settings, such as 'domain spring, flowDepth 32'"));
                case "--assume" -> assume = once(assume, flag, value(args, i++, flag, "assumptions, such as 'profiles(\"prod\"), config closed'"));
                case "--timeout" -> timeout = once(timeout, flag, value(args, i++, flag, "a number of seconds, such as 600"));
                case "--verbosity" -> verbosity = once(verbosity, flag, value(args, i++, flag, "short or full"));
                case "--tui" -> tui = once(tui, flag);
                case "--no-index" -> noIndex = once(noIndex, flag);
                default -> throw new UsageException(isFlag(flag) || (flag.startsWith("-") && flag.length() > 1 && !flag.equals("--")) ? "unknown flag " + flag
                        : "unexpected argument '" + flag + "'; paths to scan follow --sources");
            }
        }
        if (sources == null && !tui) {
            throw new UsageException("--sources is required");
        }
        if (timeout != null) {
            if (!timeout.matches("[0-9]{1,18}")) {
                throw new UsageException("--timeout is a number of seconds, 0 for no limit, not '" + timeout + "'");
            }
            // A setting for every statement, as --with gives them: a timeout --with sets too is a DUPLICATE_SETTING there.
            String setting = "timeout " + Long.parseLong(timeout);
            with = with == null ? setting : with + ", " + setting;
        }
        Optional<Rendering.Verbosity> shown = Optional.empty();
        if (verbosity != null) {
            shown = Optional.of(switch (verbosity) {
                case "short" -> Rendering.Verbosity.SHORT;
                case "full" -> Rendering.Verbosity.FULL;
                default -> throw new UsageException("--verbosity is short or full, not '" + verbosity + "'");
            });
        }
        return new Arguments(sources == null ? List.of() : sources, Optional.ofNullable(queryFile), Optional.ofNullable(outputFile),
                format == null ? Format.TEXT : Format.of(format), paths, Optional.ofNullable(with), Optional.ofNullable(assume), shown, tui,
                noIndex, false, false);
    }

    /** A flag: {@code --} and a letter. A lone {@code -} or {@code --} is a value (a path). */
    private static boolean isFlag(String arg) {
        return arg.startsWith("--") && arg.length() > 2;
    }

    private static String value(String[] args, int index, String flag, String what) {
        if (index >= args.length || isFlag(args[index]) || args[index].isEmpty()) {
            throw new UsageException(flag + " needs " + what);
        }
        return args[index];
    }

    private static <T> T once(T previous, String flag, T value) {
        once(previous, flag);
        return value;
    }

    private static void once(Object previous, String flag) {
        if (previous != null) {
            throw new UsageException(flag + " is given twice");
        }
    }

    private static boolean once(boolean previous, String flag) {
        if (previous) {
            throw new UsageException(flag + " is given twice");
        }
        return true;
    }
}
