package dev.crain.bjteprobe.classfile;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.input.Input;
import dev.crain.bjteprobe.code.ir.Body;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import dev.crain.bjteprobe.testkit.Fixtures;
import dev.crain.bjteprobe.testkit.Golden;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;

/** Lifted bodies of the fixtures' own code, as golden text, and the normalisations that make compiler shapes agree. */
class BodiesTest {
    private final List<Input> inputs = new ArrayList<>();

    @AfterEach
    void close() {
        inputs.forEach(Input::close);
    }

    private CodeIndex index(Fixture.SourceSet sourceSet) {
        var builder = Inputs.builder();
        sourceSet.classes().forEach(builder::application);
        sourceSet.libraries().forEach(library -> builder.library(library.path()));
        Input input = builder.librariesComplete(true).build();
        inputs.add(input);
        return ClassFileCodeIndex.of(input);
    }

    private static String render(CodeIndex index) {
        StringBuilder out = new StringBuilder();
        for (TypeInfo type : index.applicationTypes()) {
            for (MethodInfo method : type.methods()) {
                index.body(method.ref()).ifPresent(body -> {
                    assertThat(SsaCheck.problems(body)).as(body.render()).isEmpty();
                    out.append(body.render()).append('\n');
                });
            }
        }
        return out.toString();
    }

    @ParameterizedTest
    @FixtureSource
    void applicationBodiesMatchGolden(Fixture fixture) {
        for (Fixture.SourceSet sourceSet : fixture.sourceSets().values()) {
            CodeIndex index = index(sourceSet);
            String rendered = render(index);
            Golden.assertMatches("bodies/" + fixture.name() + "-" + sourceSet.name() + ".txt", rendered);
            assertThat(rendered).as("rendering is deterministic").isEqualTo(render(index(sourceSet)));
            assertThat(index.diagnostics()).extracting(Diagnostic::code).doesNotContain("LIFT_FAILED");
        }
    }

    /** One source, compiled at release 8 and at release 21: StringBuilder vs indy concat, access$000 vs nestmates. */
    @Test
    void releaseEightAndTwentyOneShapesLiftAlike() {
        CodeIndex old = index(Fixtures.named("boot-2.7").sourceSet("old"));
        CodeIndex modern = index(Fixtures.named("boot-4.2").main());

        String oldUrl = withoutHeader(body(old, "fixture.old.UrlBuilder", "userUrl"));
        String modernUrl = withoutHeader(body(modern, "fixture.concat.UrlBuilder", "userUrl"));
        assertThat(oldUrl).contains("concat(v2, \"/users/\", v1)").doesNotContain("StringBuilder");
        assertThat(oldUrl).isEqualTo(modernUrl.replace("fixture.concat.", "fixture.old."));

        String oldInner = withoutHeader(body(old, "fixture.old.UrlBuilder$Inner", "path"));
        String modernInner = withoutHeader(body(modern, "fixture.concat.UrlBuilder$Inner", "path"));
        assertThat(oldInner).doesNotContain("access$").contains("UrlBuilder#secret()", "getfield");
        // javac 8 calls the private method with invokespecial inside the accessor; nestmates use invokevirtual.
        assertThat(oldInner.replace("special ", "virtual ")).isEqualTo(modernInner.replace("fixture.concat.", "fixture.old."));
    }

    private static String body(CodeIndex index, String owner, String name) {
        TypeInfo type = index.type(TypeName.of(owner)).orElseThrow();
        MethodRef ref = type.methods(name).getFirst().ref();
        Body body = index.body(ref).orElseThrow();
        return body.render();
    }

    private static String withoutHeader(String rendered) {
        return rendered.substring(rendered.indexOf('\n') + 1);
    }
}
