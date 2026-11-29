package dev.crain.bjteprobe.cli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.crain.bjteprobe.core.Rendering;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The hand-written parser for exactly bprobe's flags. */
class ArgumentsTest {
    @Test
    void everyFlag() {
        Arguments parsed = Arguments.parse(new String[] {"--sources", "a.jar", "b.classpath", "dir", "--query-file", "q.query", "--output-file",
                "out.jsonl", "--output-format", "jsonl", "--path", "defs", "--path", "more", "--with", "domain spring", "--assume", "config closed",
                "--no-index"});
        assertThat(parsed.sources()).containsExactly("a.jar", "b.classpath", "dir");
        assertThat(parsed.queryFile()).contains("q.query");
        assertThat(parsed.outputFile()).contains("out.jsonl");
        assertThat(parsed.format()).isEqualTo(Arguments.Format.JSONL);
        assertThat(parsed.paths()).containsExactly("defs", "more");
        assertThat(parsed.with()).contains("domain spring");
        assertThat(parsed.assume()).contains("config closed");
        assertThat(parsed.noIndex()).isTrue();
        assertThat(parsed.tui()).isFalse();
    }

    @Test
    void defaults() {
        Arguments parsed = Arguments.parse(new String[] {"--sources", "a.jar"});
        assertThat(parsed.format()).isEqualTo(Arguments.Format.TEXT);
        assertThat(parsed.queryFile()).isEmpty();
        assertThat(parsed.outputFile()).isEmpty();
        assertThat(parsed.paths()).isEmpty();
        assertThat(parsed.with()).isEqualTo(Optional.empty());
    }

    /** --sources takes paths up to the next --flag; a lone "-" is a path, not a flag. */
    @Test
    void sourcesRunToTheNextFlag() {
        assertThat(Arguments.parse(new String[] {"--with", "flowDepth 3", "--sources", "a", "-", "b", "--output-format", "text"}).sources())
                .containsExactly("a", "-", "b");
    }

    @Test
    void helpAndVersionWinOverMistakes() {
        assertThat(Arguments.parse(new String[] {"--bogus", "--help"}).help()).isTrue();
        assertThat(Arguments.parse(new String[] {"--sources", "--version"}).version()).isTrue();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "--sources                                         | --sources needs at least one path",
            "--sources --query-file q                          | --sources needs at least one path",
            "--query-file q                                    | --sources is required",
            "--sources a --query-file                          | --query-file needs a file",
            "--sources a --query-file --with x                 | --query-file needs a file",
            "--sources a --output-file                         | --output-file needs a file",
            "--sources a --output-format                       | --output-format needs text or jsonl",
            "--sources a --output-format xml                   | --output-format is text or jsonl, not 'xml'",
            "--sources a --path                                | --path needs a directory",
            "--sources a --with                                | --with needs settings",
            "--sources a --assume                              | --assume needs assumptions",
            "--sources a --bogus                               | unknown flag --bogus",
            "-h --sources a                                    | unknown flag -h",
            "-- --sources a                                    | unexpected argument '--'",
            "stray --sources a                                 | unexpected argument 'stray'",
            "--sources a --sources b                           | --sources is given twice",
            "--sources a --query-file q --query-file r         | --query-file is given twice",
            "--sources a --output-file o --output-file p       | --output-file is given twice",
            "--sources a --output-format text --output-format text | --output-format is given twice",
            "--sources a --with x --with y                     | --with is given twice",
            "--sources a --assume x --assume y                 | --assume is given twice",
            "--sources a --no-index --no-index                 | --no-index is given twice",
            "--sources a --timeout                             | --timeout needs a number of seconds",
            "--sources a --timeout soon                        | --timeout is a number of seconds, 0 for no limit, not 'soon'",
            "--sources a --timeout -5                          | --timeout is a number of seconds, 0 for no limit, not '-5'",
            "--sources a --timeout 5 --timeout 6               | --timeout is given twice",
            "--sources a --verbosity                           | --verbosity needs short or full",
            "--sources a --verbosity loud                      | --verbosity is short or full, not 'loud'",
            "--sources a --verbosity full --verbosity short    | --verbosity is given twice",
    })
    void mistakesNameTheFlag(String args, String message) {
        assertThatThrownBy(() -> Arguments.parse(args.trim().split(" +"))).isInstanceOf(UsageException.class).hasMessageStartingWith(message);
    }

    /** --timeout is a setting for every statement, as --with gives one, after what --with says. */
    @Test
    void timeoutIsASetting() {
        assertThat(Arguments.parse(new String[] {"--sources", "a", "--timeout", "600"}).with()).contains("timeout 600");
        assertThat(Arguments.parse(new String[] {"--sources", "a", "--timeout", "0", "--with", "domain spring"}).with())
                .contains("domain spring, timeout 0");
    }

    /** --verbosity isn't a setting: it overrides how every result shows, whatever the query's own `with verbosity` says. */
    @Test
    void verbosityIsAnOverride() {
        Arguments parsed = Arguments.parse(new String[] {"--sources", "a", "--verbosity", "full"});
        assertThat(parsed.verbosity()).contains(Rendering.Verbosity.FULL);
        assertThat(parsed.with()).isEmpty();
        assertThat(Arguments.parse(new String[] {"--sources", "a"}).verbosity()).isEmpty();
    }

    @Test
    void anEmptyValueIsAMistake() {
        for (String flag : new String[] {"--query-file", "--output-file", "--output-format", "--path", "--with", "--assume"}) {
            assertThatThrownBy(() -> Arguments.parse(new String[] {"--sources", "a", flag, ""})).hasMessageStartingWith(flag + " needs ");
        }
    }

    @Test
    void anEmptySourceIsAMistake() {
        assertThatThrownBy(() -> Arguments.parse(new String[] {"--sources", ""})).hasMessage("--sources has an empty path");
    }

    /** Through Main: exit 2, one line naming the flag and the usage hint, nothing on standard output. */
    @Test
    void aMistakeExitsTwoWithOneLine(@org.junit.jupiter.api.io.TempDir Path dir) {
        Cli.Ran ran = Cli.run(dir, "", "--sources", "a", "--bogus");
        assertThat(ran.status()).isEqualTo(2);
        assertThat(ran.out()).isEmpty();
        assertThat(ran.err()).isEqualTo("bprobe: unknown flag --bogus (see bprobe --help)\n");
        assertThat(ran.err().lines().toList()).hasSize(1);
    }

    @Test
    void helpPrintsUsageAndVersionTheVersion(@org.junit.jupiter.api.io.TempDir Path dir) {
        Cli.Ran help = Cli.run(dir, "", "--help");
        assertThat(help.status()).isZero();
        assertThat(help.out()).startsWith("Usage: bprobe --sources <path>...").contains("--query-file", "--output-file", "--output-format",
                "--path", "--with", "--assume", "--timeout", "--tui", "--no-index", "--help", "--version");
        Cli.Ran version = Cli.run(dir, "", "--version");
        assertThat(version.status()).isZero();
        assertThat(version.out()).matches("bprobe \\d+\\.\\d+\\.\\d+(-SNAPSHOT)?\n"
                + "includes Lanterna \\d+\\.\\d+\\.\\d+ \\(LGPL-3\\.0\\), SnakeYAML \\d+\\.\\d+ \\(Apache-2\\.0\\); see META-INF/licenses\n");
        assertThat(List.of(help.err(), version.err())).containsOnly("");
    }
}
