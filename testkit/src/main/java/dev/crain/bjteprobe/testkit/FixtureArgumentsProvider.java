package dev.crain.bjteprobe.testkit;

import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.ArgumentsProvider;
import org.junit.jupiter.params.support.ParameterDeclarations;

final class FixtureArgumentsProvider implements ArgumentsProvider {
    @Override
    public Stream<? extends Arguments> provideArguments(ParameterDeclarations parameters, ExtensionContext context) {
        List<String> names = context.getRequiredTestMethod().isAnnotationPresent(FixtureSource.class)
                ? List.of(context.getRequiredTestMethod().getAnnotation(FixtureSource.class).value())
                : List.of();
        return Fixtures.all().stream()
                .filter(fixture -> names.isEmpty() || names.contains(fixture.name()))
                .map(Arguments::of);
    }
}
