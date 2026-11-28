package dev.crain.bjteprobe.perfaudit;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Compares the harness's markdown output from two trees, several runs each, cell by cell, to tell a real
 * change from run-to-run noise ({@code spring/src/perfAudit/compare-trees.sh} runs it).
 *
 * <p>Every table under a heading is read; a row is keyed by the headings (levels 2 to 4), its first cell, and its second when that
 * isn't a number (the cold table's mode, a comparison's query). A cell is compared when it reads as a quantity:
 * {@code 1.23 ms}, {@code **4.5 s (4.1–4.9)**} (the median, before the parenthesis), {@code 12 MiB}, or a bare count.
 * For each cell, each tree's runs give a median and a range. A difference is <b>real</b> only when the two ranges
 * don't overlap, so it is outside the run-to-run spread on both sides; one run per tree has no spread, and says so.
 *
 * <pre>
 * PerfDelta --before=a1.md,a2.md --after=b1.md,b2.md [--all] [--min-pct=3] [--min-ms=0.005]
 * </pre>
 * Prints the real differences of at least {@code --min-pct} percent (and, for times, {@code --min-ms}), or every
 * compared cell with {@code --all}.
 */
public final class PerfDelta {
    private PerfDelta() {
    }

    private static final Pattern QUANTITY = Pattern.compile("^(-?[0-9][0-9,]*(?:\\.[0-9]+)?)(?:[×x]10[⁰¹²³⁴⁵⁶⁷⁸⁹]+)? ?(ns|µs|us|ms|s|B|KiB|MiB|GiB)?$");

    /** A value and its kind: {@code ms}, {@code bytes}, or {@code count}. */
    record Quantity(double value, String kind) {
    }

    /** One cell of one run: section, row key and column. */
    record Cell(String section, String row, String column) {
    }

    static Quantity quantity(String raw) {
        String text = raw.replace("**", "").strip();
        int paren = text.indexOf(" (");
        if (paren > 0) {
            text = text.substring(0, paren).strip();
        }
        Matcher matcher = QUANTITY.matcher(text);
        if (!matcher.matches() || text.contains("×") || text.contains("x10")) {
            return null;
        }
        double value = Double.parseDouble(matcher.group(1).replace(",", ""));
        String unit = matcher.group(2);
        if (unit == null) {
            return new Quantity(value, "count");
        }
        return switch (unit) {
            case "ns" -> new Quantity(value / 1e6, "ms");
            case "µs", "us" -> new Quantity(value / 1e3, "ms");
            case "ms" -> new Quantity(value, "ms");
            case "s" -> new Quantity(value * 1e3, "ms");
            case "B" -> new Quantity(value, "bytes");
            case "KiB" -> new Quantity(value * 1024, "bytes");
            case "MiB" -> new Quantity(value * 1024 * 1024, "bytes");
            default -> new Quantity(value * 1024 * 1024 * 1024, "bytes");
        };
    }

    private static List<String> cells(String line) {
        String inner = line.strip();
        inner = inner.substring(1, inner.endsWith("|") ? inner.length() - 1 : inner.length());
        List<String> cells = new ArrayList<>();
        for (String cell : inner.split("(?<!\\\\)\\|", -1)) {
            cells.add(cell.strip());
        }
        return cells;
    }

    /** Every quantity in one run's output, by cell. */
    static Map<Cell, Quantity> read(Path file) throws IOException {
        Map<Cell, Quantity> values = new LinkedHashMap<>();
        String[] headings = new String[5];
        List<String> header = null;
        Map<String, Integer> seen = new LinkedHashMap<>();
        for (String line : Files.readAllLines(file)) {
            if (line.startsWith("#")) {
                int level = (int) line.chars().takeWhile(c -> c == '#').count();
                if (level <= 4) {
                    headings[level] = line.substring(level).strip();
                    for (int deeper = level + 1; deeper < headings.length; deeper++) {
                        headings[deeper] = null;
                    }
                }
                header = null;
                continue;
            }
            if (!line.startsWith("|")) {
                header = null;
                continue;
            }
            List<String> cells = cells(line);
            if (header == null) {
                header = cells;
                continue;
            }
            if (cells.stream().allMatch(cell -> cell.matches(":?-+:?"))) {
                continue;
            }
            // The title (level 1) names the file, not the table, so it is left out.
            String section = String.join(" / ", Arrays.stream(headings, 2, headings.length).filter(heading -> heading != null).toList());
            String key = cells.getFirst();
            int firstValue = 1;
            if (cells.size() > 1 && quantity(cells.get(1)) == null) {
                key += " | " + cells.get(1);
                firstValue = 2;
            }
            String unique = section + "\u0000" + key;
            int count = seen.merge(unique, 1, Integer::sum);
            if (count > 1) {
                key += " #" + count;
            }
            for (int column = firstValue; column < Math.min(cells.size(), header.size()); column++) {
                Quantity quantity = quantity(cells.get(column));
                if (quantity != null) {
                    values.put(new Cell(section, key, header.get(column).replace("**", "")), quantity);
                }
            }
        }
        return values;
    }

    record Side(double median, double min, double max, int runs) {
        static Side of(List<Double> values) {
            double[] sorted = values.stream().mapToDouble(Double::doubleValue).sorted().toArray();
            return new Side(Measure.quantile(sorted, 0.5), sorted[0], sorted[sorted.length - 1], sorted.length);
        }
    }

    public static void main(String[] args) throws IOException {
        Map<String, String> options = new LinkedHashMap<>();
        for (String arg : args) {
            String[] parts = arg.replaceFirst("^--", "").split("=", 2);
            options.put(parts[0], parts.length > 1 ? parts[1] : "true");
        }
        List<Path> before = Arrays.stream(options.getOrDefault("before", "").split(",")).filter(s -> !s.isBlank()).map(Path::of).toList();
        List<Path> after = Arrays.stream(options.getOrDefault("after", "").split(",")).filter(s -> !s.isBlank()).map(Path::of).toList();
        if (before.isEmpty() || after.isEmpty()) {
            System.err.println("usage: PerfDelta --before=a1.md,a2.md --after=b1.md,b2.md [--all] [--min-pct=3] [--min-ms=0.005]");
            System.exit(2);
        }
        boolean all = options.containsKey("all");
        double minPct = Double.parseDouble(options.getOrDefault("min-pct", "3"));
        double minMs = Double.parseDouble(options.getOrDefault("min-ms", "0.005"));
        Map<Cell, List<Double>> b = collect(before);
        Map<Cell, List<Double>> a = collect(after);
        Map<Cell, String> kinds = new LinkedHashMap<>();
        for (Path file : after) {
            read(file).forEach((cell, quantity) -> kinds.putIfAbsent(cell, quantity.kind()));
        }
        int compared = 0;
        int real = 0;
        int faster = 0;
        int slower = 0;
        List<String> lines = new ArrayList<>();
        String lastSection = null;
        for (Map.Entry<Cell, List<Double>> entry : a.entrySet()) {
            Cell cell = entry.getKey();
            if (!b.containsKey(cell)) {
                continue;
            }
            compared++;
            Side was = Side.of(b.get(cell));
            Side now = Side.of(entry.getValue());
            String kind = kinds.get(cell);
            boolean apart = (was.max() < now.min() || now.max() < was.min()) && (was.runs() > 1 || now.runs() > 1 || kind.equals("count"));
            double pct = was.median() == 0 ? (now.median() == 0 ? 0 : Double.POSITIVE_INFINITY) : 100 * (now.median() / was.median() - 1);
            boolean material = Math.abs(pct) >= minPct && (!kind.equals("ms") || Math.abs(now.median() - was.median()) >= minMs);
            if (apart && material) {
                real++;
                if (now.median() < was.median()) {
                    faster++;
                } else {
                    slower++;
                }
            }
            if (all || (apart && material)) {
                if (!cell.section().equals(lastSection)) {
                    lines.add("");
                    lines.add("### " + cell.section());
                    lines.add("");
                    lines.add("| row | column | before (range) | after (range) | Δ | real |");
                    lines.add("|---|---|---:|---:|---:|---|");
                    lastSection = cell.section();
                }
                lines.add("| " + cell.row().replace("|", "·") + " | " + cell.column() + " | " + render(was, kind) + " | " + render(now, kind) + " | "
                        + String.format(Locale.ROOT, "%+.1f%%", pct) + " | " + (apart && material ? "**real**" : apart ? "real, small" : "noise") + " |");
            }
        }
        System.out.println("# BjteProbe performance: deltas");
        System.out.println();
        System.out.println("Before: " + before.size() + " run(s), " + before.stream().map(Path::toString).toList());
        System.out.println("After: " + after.size() + " run(s), " + after.stream().map(Path::toString).toList());
        System.out.println();
        System.out.println("A difference is real when the two trees' ranges of run medians don't overlap, and material at "
                + Measure.num(minPct) + "% or more (and " + minMs + " ms for times). " + compared + " cells compared: " + real + " real ("
                + faster + " faster, " + slower + " slower).");
        lines.forEach(System.out::println);
    }

    private static Map<Cell, List<Double>> collect(List<Path> files) throws IOException {
        Map<Cell, List<Double>> values = new LinkedHashMap<>();
        for (Path file : files) {
            read(file).forEach((cell, quantity) -> values.computeIfAbsent(cell, ignored -> new ArrayList<>()).add(quantity.value()));
        }
        return values;
    }

    private static String render(Side side, String kind) {
        java.util.function.DoubleFunction<String> one = switch (kind) {
            case "ms" -> Measure::ms;
            case "bytes" -> Measure::bytes;
            default -> Measure::num;
        };
        String median = one.apply(side.median());
        return side.runs() == 1 ? median : median + " (" + one.apply(side.min()) + "–" + one.apply(side.max()) + ")";
    }
}
