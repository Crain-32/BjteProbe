package dev.crain.bjteprobe.cli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.Fixtures;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The .classpath format: classes=, resources= and lib= lines. */
class ClasspathFileTest {
    static final Fixture FIXTURE = Fixtures.named("boot-4.2");

    @TempDir
    Path dir;

    @Test
    void relativePathsCommentsAndBlankLines() {
        Path app = dir.resolve("app");
        Cli.write(app.resolve("build/classes/x.txt"), "");
        Cli.write(app.resolve("lib/one.jar"), "");
        Path file = Cli.write(app.resolve("conf/app.classpath"), """
                \uFEFF# the application
                classes=../build/classes

                  resources = ../build/resources
                lib=../lib/one.jar
                # end
                """);
        ClasspathFile read = ClasspathFile.read(file);
        assertThat(read.application()).containsExactly(app.resolve("build/classes"), app.resolve("build/resources"));
        assertThat(read.libraries()).containsExactly(app.resolve("lib/one.jar"));
    }

    @Test
    void classesMayJoinSeveralDirectories() {
        Path file = Cli.write(dir.resolve("a.classpath"), "classes=/x/java/main" + java.io.File.pathSeparator + "/x/kotlin/main\n");
        assertThat(ClasspathFile.read(file).application()).containsExactly(Path.of("/x/java/main"), Path.of("/x/kotlin/main"));
    }

    @Test
    void anUnknownKeyIsAnErrorWithItsLine() {
        Path file = Cli.write(dir.resolve("a.classpath"), "classes=x\nlibs=y\n");
        assertThatThrownBy(() -> ClasspathFile.read(file)).isInstanceOf(UsageException.class)
                .hasMessage(file + ":2: unknown key 'libs'; a .classpath has classes=, resources= and lib= lines");
        Path noEquals = Cli.write(dir.resolve("b.classpath"), "just a path\n");
        assertThatThrownBy(() -> ClasspathFile.read(noEquals)).hasMessageContaining(":1: expected key=path");
        Path empty = Cli.write(dir.resolve("c.classpath"), "lib=\n");
        assertThatThrownBy(() -> ClasspathFile.read(empty)).hasMessageContaining(":1: lib= has no path");
    }

    /** A missing library would make "the libraries are complete" false, so it is an error; a missing class directory is skipped, as the engine skips it. */
    @Test
    void aMissingLibraryIsAnError() {
        Path file = Cli.write(dir.resolve("a.classpath"), "classes=nowhere\nlib=missing.jar\n");
        assertThatThrownBy(() -> ClasspathFile.read(file)).hasMessage(file + ":2: no library at " + dir.resolve("missing.jar"));
        Path classesOnly = Cli.write(dir.resolve("b.classpath"), "classes=nowhere\n");
        assertThat(ClasspathFile.read(classesOnly).application()).containsExactly(dir.resolve("nowhere"));
    }

    /** With lib= lines the libraries are complete; with none the scan is classes-only. */
    @Test
    void librariesAreCompleteWhenListed() {
        try (var input = ClasspathFile.read(Cli.classpath(FIXTURE, "main", dir)).open()) {
            assertThat(input.librariesComplete()).isTrue();
        }
        Path classesOnly = Cli.write(dir.resolve("only.classpath"), "classes=" + FIXTURE.main().classes().getFirst() + "\n");
        try (var input = ClasspathFile.read(classesOnly).open()) {
            assertThat(input.librariesComplete()).isFalse();
        }
    }

    /** Through Main, a bad .classpath is a usage error before any scan loads. */
    @Test
    void throughMain() {
        Cli.write(dir.resolve("bad.classpath"), "jars=x\n");
        Cli.Ran ran = Cli.run(dir, "from type t select t.name", "--sources", "bad.classpath");
        assertThat(ran.status()).isEqualTo(2);
        assertThat(ran.err()).startsWith("bprobe: " + dir.resolve("bad.classpath") + ":1: unknown key 'jars'");
    }
}
