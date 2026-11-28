package dev.crain.bjteprobe.cli;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import dev.crain.bjteprobe.classfile.ClassFileCodeIndex;
import dev.crain.bjteprobe.classfile.ClassFileTypeReferences;
import dev.crain.bjteprobe.classfile.Inputs;
import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.input.Input;
import dev.crain.bjteprobe.code.vocabulary.ClasspathVocabulary;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Platform;
import dev.crain.bjteprobe.core.Scan;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.query.schema.QType;
import dev.crain.bjteprobe.query.schema.UnionType;
import dev.crain.bjteprobe.query.syntax.Problem;
import dev.crain.bjteprobe.query.text.Library;
import dev.crain.bjteprobe.spring.platform.SpringPlatform;
import dev.crain.bjteprobe.testkit.Fixture;
import java.io.IOException;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * The same runs as {@link GoldensTest}, in jsonl. Every line parses with an independent parser (Gson, strict), and for
 * each statement the row count, each row's truth and completeness, the diagnostic codes and each value equal the
 * in-process {@link Result}'s, from a scan built here as {@code FixtureScan.of} builds it (not through the CLI's
 * loader).
 */
class JsonlGoldensTest {
    @TempDir
    static Path classpaths;

    static Stream<GoldensTest.Golden> goldens() {
        return GoldensTest.goldens();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("goldens")
    void jsonlAgreesWithTheResults(GoldensTest.Golden golden) {
        Path source = golden.classpath(classpaths);
        Cli.Ran ran = Cli.run(GoldensTest.QUERIES, "", "--sources", source.toString(), "--query-file", golden.query() + ".query",
                "--output-format", "jsonl");
        assertThat(ran.err()).isEmpty();
        assertThat(ran.status()).isZero();
        List<JsonObject> lines = parse(ran.out());

        try (InProcess scan = InProcess.of(golden.fixture(), golden.sourceSet(), golden.scan())) {
            String name = golden.query() + ".query";
            Queries.Ran expected = Queries.run(name, read(GoldensTest.QUERIES.resolve(name)), scan.scan(), LIBRARY);
            check(lines, expected, scan.scan(), golden.scan());
        }
    }

    /** Each line is one strict JSON object, and the output ends with a line break. */
    static List<JsonObject> parse(String out) {
        assertThat(out).endsWith("\n");
        List<JsonObject> lines = new ArrayList<>();
        for (String line : out.substring(0, out.length() - 1).split("\n", -1)) {
            JsonReader reader = new JsonReader(new StringReader(line));
            reader.setStrictness(Strictness.STRICT);
            JsonElement element = JsonParser.parseReader(reader);
            assertThat(element.isJsonObject()).as(line).isTrue();
            lines.add(element.getAsJsonObject());
        }
        return lines;
    }

    static void check(List<JsonObject> lines, Queries.Ran expected, Scan scan, String scanName) {
        assertThat(lines).allSatisfy(line -> assertThat(line.get("scan").getAsString()).isEqualTo(scanName));
        int at = 0;
        for (Problem warning : expected.warnings()) {
            JsonObject line = lines.get(at++);
            assertThat(line.get("kind").getAsString()).isEqualTo("warning");
            assertThat(line.get("code").getAsString()).isEqualTo(warning.code());
            assertThat(line.get("message").getAsString()).isEqualTo(warning.message());
        }
        for (int index = 0; index < expected.results().size(); index++) {
            Result result = expected.results().get(index);
            JsonObject statement = lines.get(at++);
            assertThat(statement.get("kind").getAsString()).isEqualTo("statement");
            assertThat(statement.get("index").getAsInt()).isEqualTo(index);
            assertThat(statement.get("query").getAsString()).isEqualTo(result.query());
            for (Map.Entry<String, String> setting : result.settings().entrySet()) {
                assertThat(statement.getAsJsonObject("settings").get(setting.getKey()).getAsString()).isEqualTo(setting.getValue());
            }
            assertThat(statement.getAsJsonObject("settings").size()).isEqualTo(result.settings().size());
            assertThat(statement.getAsJsonObject("configurations").keySet())
                    .containsExactlyElementsOf(result.configurations().stream().map(configured -> configured.name()).toList());
            List<Fact<?>> rows = new ArrayList<>();
            List<List<Object>> values = new ArrayList<>();
            switch (result) {
                case Result.Table table -> {
                    assertThat(strings(statement.getAsJsonArray("columns"))).isEqualTo(table.columns());
                    for (Fact<List<Object>> row : table.rows()) {
                        rows.add(row);
                        values.add(row.value());
                    }
                }
                case Result.Truth truth -> {
                    rows.add(truth.answer());
                    values.add(List.of(truth.answer().value().name()));
                }
            }
            for (int r = 0; r < rows.size(); r++) {
                JsonObject row = lines.get(at++);
                Fact<?> fact = rows.get(r);
                assertThat(row.get("kind").getAsString()).isEqualTo("row");
                assertThat(row.get("index").getAsInt()).isEqualTo(index);
                assertThat(row.get("truth").getAsString()).isEqualTo(fact.truth().name());
                assertThat(row.get("completeness").getAsString()).isEqualTo(fact.completeness().name().toLowerCase());
                assertThat(row.get("ambiguous").getAsBoolean()).isEqualTo(fact.ambiguous());
                assertThat(row.getAsJsonArray("evidence")).hasSize(fact.evidence().size());
                assertThat(row.getAsJsonArray("assumptions")).hasSize(fact.assumptions().size());
                JsonArray json = row.getAsJsonArray("values");
                assertThat(json).hasSize(values.get(r).size());
                for (int c = 0; c < json.size(); c++) {
                    Object value = values.get(r).get(c);
                    if (result instanceof Result.Table table) {
                        assertValue(json.get(c), table.types().get(c), value);
                    } else {
                        assertThat(json.get(c).getAsString()).isEqualTo(value);
                    }
                }
            }
            JsonObject summary = lines.get(at++);
            assertThat(summary.get("kind").getAsString()).isEqualTo("summary");
            assertThat(summary.get("index").getAsInt()).isEqualTo(index);
            assertThat(summary.get("rows").getAsInt()).isEqualTo(rows.size());
            assertThat(summary.get("completeness").getAsString()).isEqualTo(result.completeness().name().toLowerCase());
            List<String> codes = new ArrayList<>();
            summary.getAsJsonArray("diagnostics").forEach(diagnostic -> codes.add(diagnostic.getAsJsonObject().get("code").getAsString()));
            assertThat(codes).isEqualTo(result.diagnostics().stream().map(Diagnostic::code).toList());
        }
        assertThat(at).as("lines").isEqualTo(lines.size());
    }

    /**
     * A value against the in-process one: UNKNOWN is null, a Bool native, a string or number itself, a constant its
     * name, a list an array, and an entity an object whose text is what the text format prints.
     */
    static void assertValue(JsonElement json, QType<?> type, Object value) {
        if (value == null || value == Tri.UNKNOWN) {
            assertThat(json.isJsonNull()).as(String.valueOf(json)).isTrue();
            return;
        }
        switch (value) {
            case Tri tri -> assertThat(json.getAsBoolean()).isEqualTo(tri == Tri.TRUE);
            case String text -> assertThat(json.getAsString()).isEqualTo(text);
            case Long number -> assertThat(json.getAsLong()).isEqualTo(number);
            case Enum<?> constant -> assertThat(json.getAsString()).isEqualTo(constant.name());
            case List<?> list -> {
                JsonArray array = json.getAsJsonArray();
                assertThat(array).hasSize(list.size());
                QType<?> element = ((dev.crain.bjteprobe.query.schema.ListType<?>) UnionType.memberOf(type, value)).element();
                for (int i = 0; i < list.size(); i++) {
                    assertValue(array.get(i), element, list.get(i));
                }
            }
            default -> {
                JsonObject entity = json.getAsJsonObject();
                assertThat(entity.get("text").getAsString()).isEqualTo(type.renderObject(value));
                assertThat(entity.get("id").getAsString()).matches("[^:]+:[0-9a-f]{16}");
            }
        }
    }

    private static List<String> strings(JsonArray array) {
        List<String> out = new ArrayList<>();
        array.forEach(element -> out.add(element.getAsString()));
        return out;
    }

    /** The spring query files, by name, as spring's QueryFile.LIBRARY reads them. */
    static final Library LIBRARY = file -> {
        Path path = GoldensTest.QUERIES.resolve(file);
        return Files.isRegularFile(path) ? Optional.of(read(path)) : Optional.empty();
    };

    static String read(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A fixture scan built as spring's FixtureScan.of builds it, independently of the CLI's loader. */
    record InProcess(Input input, Scan scan) implements AutoCloseable {
        static InProcess of(Fixture fixture, String sourceSet, String name) {
            Fixture.SourceSet set = fixture.sourceSet(sourceSet);
            Inputs.Builder builder = Inputs.builder();
            set.classes().forEach(builder::application);
            builder.application(set.resources());
            set.libraries().forEach(library -> builder.library(library.path()));
            builder.librariesComplete(true);
            Input input = builder.build();
            Platform platform = SpringPlatform.detect(input, ClassFileTypeReferences.of(input));
            CodeIndex index = ClassFileCodeIndex.of(input);
            return new InProcess(input, Scan.of(name, platform, new ClasspathVocabulary(platform, index), Map.of(CodeIndex.class, index)));
        }

        @Override
        public void close() {
            input.close();
        }
    }
}
