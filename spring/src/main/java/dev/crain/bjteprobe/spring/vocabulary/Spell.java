package dev.crain.bjteprobe.spring.vocabulary;

import dev.crain.bjteprobe.code.AnnotationValue;
import dev.crain.bjteprobe.core.Candidate;
import dev.crain.bjteprobe.core.Component;
import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.core.VersionRange;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.AttrSym;
import dev.crain.bjteprobe.query.schema.ListType;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.spring.spel.Spel;
import java.util.ArrayList;
import java.util.List;

/** Short forms for writing vocabulary tables. */
final class Spell {
    private Spell() {
    }

    static Candidate always(String name, Component component) {
        return new Candidate(name, component, VersionRange.ALL);
    }

    static Candidate since(String name, Component component, String version) {
        return new Candidate(name, component, VersionRange.atLeast(version));
    }

    static Candidate before(String name, Component component, String version) {
        return new Candidate(name, component, VersionRange.below(version));
    }

    /** {@code [from,to)}; with {@link #before}, for a name dropped and brought back (listed once per range). */
    static Candidate between(String name, Component component, String from, String to) {
        return new Candidate(name, component, VersionRange.between(from, to));
    }

    static Symbol.TypeSym type(String id, Candidate... candidates) {
        return new Symbol.TypeSym(id, List.of(candidates));
    }

    /** A type that moved package (or was renamed) at {@code version} of {@code component}. */
    static Symbol.TypeSym moved(String id, Component component, String version, String before, String after) {
        return type(id, before(before, component, version), since(after, component, version));
    }

    static Symbol.MethodSym method(String id, Symbol.TypeSym owner, Candidate... candidates) {
        return new Symbol.MethodSym(id, owner, List.of(candidates));
    }

    /**
     * A SpEL attribute of an annotation, read as {@code reading} says, with one candidate per name it has had. Its
     * spellings are a method symbol with the id {@code owner.name}, since an annotation's attributes are its methods.
     */
    static AttrSym<Spel> spel(Symbol.TypeSym owner, String name, Spel.Reading reading, Candidate... spellings) {
        return AttrSym.of(method(owner.id() + "." + name, owner, spellings), name, Spel.TYPE, AnnotationValue.class,
                value -> value instanceof AnnotationValue.Str text ? new Spel(text.value(), reading) : null);
    }

    /**
     * An {@code int} attribute of an annotation, as an {@code Int}, with one candidate per name it has had. Its
     * spellings are a method symbol with the id {@code owner.name}, as {@link #spel}'s are.
     */
    static AttrSym<Long> integer(Symbol.TypeSym owner, String name, Candidate... spellings) {
        return AttrSym.of(method(owner.id() + "." + name, owner, spellings), name, Prim.INT, AnnotationValue.class,
                value -> value instanceof AnnotationValue.Prim number && number.value() instanceof Integer n ? (long) n : null);
    }

    /** A {@code boolean} attribute of an annotation, as a {@code Bool}, with one candidate per name it has had. */
    static AttrSym<Tri> bool(Symbol.TypeSym owner, String name, Candidate... spellings) {
        return AttrSym.of(method(owner.id() + "." + name, owner, spellings), name, Prim.BOOL, AnnotationValue.class,
                value -> value instanceof AnnotationValue.Prim flag && flag.value() instanceof Boolean b ? Tri.of(b) : null);
    }

    /** A {@code String} attribute of an annotation, as a {@code String}, with one candidate per name it has had. */
    static AttrSym<String> text(Symbol.TypeSym owner, String name, Candidate... spellings) {
        return AttrSym.of(method(owner.id() + "." + name, owner, spellings), name, Prim.STRING, AnnotationValue.class,
                value -> value instanceof AnnotationValue.Str text ? text.value() : null);
    }

    /**
     * A {@code String[]} attribute of an annotation, as a {@code List<String>} (a single value written without braces
     * is a list of one), with one candidate per name it has had.
     */
    static AttrSym<List<String>> strings(Symbol.TypeSym owner, String name, Candidate... spellings) {
        return AttrSym.of(method(owner.id() + "." + name, owner, spellings), name, ListType.of(Prim.STRING), AnnotationValue.class,
                Spell::strings);
    }

    /**
     * An enum or enum array attribute of an annotation, as its constants' names ({@code @RequestMapping}'s
     * {@code method}, {@code ["GET", "POST"]}; a single constant written without braces is a list of one), with one
     * candidate per name it has had.
     */
    static AttrSym<List<String>> enums(Symbol.TypeSym owner, String name, Candidate... spellings) {
        return AttrSym.of(method(owner.id() + "." + name, owner, spellings), name, ListType.of(Prim.STRING), AnnotationValue.class,
                Spell::enumNames);
    }

    private static List<String> enumNames(AnnotationValue value) {
        List<AnnotationValue> values = value instanceof AnnotationValue.Arr array ? array.values() : List.of(value);
        List<String> names = new ArrayList<>();
        for (AnnotationValue each : values) {
            if (!(each instanceof AnnotationValue.EnumConst constant)) {
                return null;
            }
            names.add(constant.name());
        }
        return List.copyOf(names);
    }

    private static List<String> strings(AnnotationValue value) {
        List<AnnotationValue> values = value instanceof AnnotationValue.Arr array ? array.values() : List.of(value);
        List<String> texts = new ArrayList<>();
        for (AnnotationValue each : values) {
            if (!(each instanceof AnnotationValue.Str text)) {
                return null;
            }
            texts.add(text.value());
        }
        return List.copyOf(texts);
    }
}
