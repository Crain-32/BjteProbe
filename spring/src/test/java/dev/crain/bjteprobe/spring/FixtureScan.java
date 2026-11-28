package dev.crain.bjteprobe.spring;

import dev.crain.bjteprobe.classfile.ClassFileCodeIndex;
import dev.crain.bjteprobe.classfile.ClassFileTypeReferences;
import dev.crain.bjteprobe.classfile.Inputs;
import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.input.Input;
import dev.crain.bjteprobe.code.vocabulary.ClasspathVocabulary;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Platform;
import dev.crain.bjteprobe.core.Scan;
import dev.crain.bjteprobe.core.Vocabulary;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.schema.FunctionContext;
import dev.crain.bjteprobe.query.schema.RelationDef;
import dev.crain.bjteprobe.query.schema.Rows;
import dev.crain.bjteprobe.spring.platform.SpringPlatform;
import dev.crain.bjteprobe.testkit.Fixture;
import java.util.List;
import java.util.Map;

/** A whole scan of one fixture's main source set, as the Spring tests need it. Close it to release the input. */
public record FixtureScan(Input input, Platform platform, CodeIndex index, Vocabulary vocabulary, Scan scan) implements AutoCloseable {
    /** Application classes and resources, plus every library jar when {@code withLibraries}; the scan is named after the fixture. */
    public static FixtureScan of(Fixture fixture, boolean withLibraries) {
        return of(fixture, fixture.main(), fixture.name() + (withLibraries ? "" : "-classes-only"), withLibraries);
    }

    /**
     * One source set's classes and resources as an application of its own, with its libraries: a standalone source set
     * ({@code reactive}, a WebFlux-only application) is scanned so. The scan is named {@code <fixture>-<sourceSet>}.
     */
    public static FixtureScan of(Fixture fixture, String sourceSet) {
        return of(fixture, fixture.sourceSet(sourceSet), fixture.name() + "-" + sourceSet, true);
    }

    private static FixtureScan of(Fixture fixture, Fixture.SourceSet sourceSet, String name, boolean withLibraries) {
        Inputs.Builder builder = Inputs.builder();
        sourceSet.classes().forEach(builder::application);
        builder.application(sourceSet.resources());
        if (withLibraries) {
            sourceSet.libraries().forEach(library -> builder.library(library.path()));
            builder.librariesComplete(true);
        }
        return of(name, builder.build());
    }

    public static FixtureScan of(String name, Input input) {
        Platform platform = SpringPlatform.detect(input, ClassFileTypeReferences.of(input));
        CodeIndex index = ClassFileCodeIndex.of(input);
        Vocabulary vocabulary = new ClasspathVocabulary(platform, index);
        return new FixtureScan(input, platform, index, vocabulary, Scan.of(name, platform, vocabulary, Map.of(CodeIndex.class, index)));
    }

    /** A relation's rows with no assumptions. */
    public <T> Rows<T> relation(RelationDef<T> relation) {
        return Queries.rows(scan, relation);
    }

    public <T> List<Fact<T>> rows(RelationDef<T> relation) {
        return relation(relation).facts();
    }

    /** Facts and functions for Java code, with no assumptions. */
    public FunctionContext facts() {
        return Queries.context(scan);
    }

    @Override
    public void close() {
        input.close();
    }
}
