package dev.crain.bjteprobe.classfile;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.code.input.Input;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import org.junit.jupiter.params.ParameterizedTest;

class ClassFileTypeReferencesTest {
    @ParameterizedTest
    @FixtureSource
    void findsTypesInPoolsDescriptorsAndAnnotations(Fixture fixture) {
        try (Input input = Inputs.builder().application(fixture.main().classes().getFirst()).build()) {
            ClassFileTypeReferences references = ClassFileTypeReferences.of(input);
            String servlet = fixture.bootMajor() >= 3 ? "jakarta.servlet" : "javax.servlet";
            assertThat(references.referencedTypes())
                    // a parameter type, seen only in a method descriptor
                    .contains(servlet + ".http.HttpServletRequest")
                    // annotation types, seen only in RuntimeVisibleAnnotations
                    .contains("org.springframework.web.bind.annotation.GetMapping", "org.springframework.stereotype.Component")
                    // a nested type
                    .contains("org.springframework.web.reactive.function.client.WebClient$Builder")
                    // the application's own types are not references
                    .doesNotContain("fixture.web.Greeting", "fixture.FixtureApplication")
                    // string constants are not types
                    .noneMatch(type -> type.contains("users-service"));
            assertThat(references.referencingClasses().get(servlet + ".FilterChain")).containsExactly("fixture.web.AuditFilter");
        }
    }
}
