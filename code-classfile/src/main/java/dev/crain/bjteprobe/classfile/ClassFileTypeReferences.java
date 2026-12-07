package dev.crain.bjteprobe.classfile;

import dev.crain.bjteprobe.code.input.ClassSource;
import dev.crain.bjteprobe.code.input.Input;
import dev.crain.bjteprobe.code.input.Origin;
import dev.crain.bjteprobe.code.input.TypeReferences;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.PoolEntry;
import java.lang.classfile.constantpool.StringEntry;
import java.lang.classfile.constantpool.Utf8Entry;
import java.util.Collections;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads application class files' constant pools for the types they mention: class entries, and object types inside
 * descriptors and generic signatures (which is how annotation, parameter and field types appear). String constants
 * are skipped. Types the application defines itself are left out.
 */
public final class ClassFileTypeReferences implements TypeReferences {
    /** An object type inside a descriptor or signature: {@code Ljakarta/servlet/Filter;} or {@code Ljava/util/List<}. */
    private static final Pattern OBJECT_TYPE = Pattern.compile("L([\\w$]+(?:/[\\w$]+)+)[;<]");

    private final SortedMap<String, SortedSet<String>> referencing;

    private ClassFileTypeReferences(SortedMap<String, SortedSet<String>> referencing) {
        this.referencing = referencing;
    }

    public static ClassFileTypeReferences of(Input input) {
        Set<String> defined = new HashSet<>();
        input.sources(Origin.APPLICATION).forEach(source -> defined.addAll(source.classNames()));
        TreeMap<String, SortedSet<String>> referencing = new TreeMap<>();
        ClassFile reader = ClassFile.of();
        for (ClassSource source : input.sources(Origin.APPLICATION)) {
            for (String className : source.classNames()) {
                Optional<byte[]> bytes = source.classBytes(className);
                if (bytes.isEmpty()) {
                    continue;
                }
                ClassModel model;
                try {
                    model = reader.parse(bytes.get());
                } catch (IllegalArgumentException unreadable) {
                    // The code index reports unreadable classes; references just skip them.
                    continue;
                }
                String binaryName = className.replace('/', '.');
                for (String referenced : referencedInternalNames(model)) {
                    if (!defined.contains(referenced)) {
                        referencing.computeIfAbsent(referenced.replace('/', '.'), key -> new TreeSet<>()).add(binaryName);
                    }
                }
            }
        }
        referencing.replaceAll((type, classes) -> Collections.unmodifiableSortedSet(classes));
        return new ClassFileTypeReferences(Collections.unmodifiableSortedMap(referencing));
    }

    static Set<String> referencedInternalNames(ClassModel model) {
        Set<Utf8Entry> strings = new HashSet<>();
        for (PoolEntry entry : model.constantPool()) {
            if (entry instanceof StringEntry string) {
                strings.add(string.utf8());
            }
        }
        Set<String> names = new HashSet<>();
        for (PoolEntry entry : model.constantPool()) {
            if (entry instanceof ClassEntry classEntry) {
                String name = classEntry.asInternalName();
                if (name.startsWith("[")) {
                    addObjectTypes(name, names);
                } else {
                    names.add(name);
                }
            } else if (entry instanceof Utf8Entry utf8 && !strings.contains(utf8)) {
                addObjectTypes(utf8.stringValue(), names);
            }
        }
        return names;
    }

    private static void addObjectTypes(String descriptor, Set<String> names) {
        if (descriptor.indexOf('L') < 0) {
            return;
        }
        Matcher matcher = OBJECT_TYPE.matcher(descriptor);
        while (matcher.find()) {
            names.add(matcher.group(1));
        }
    }

    @Override
    public SortedSet<String> referencedTypes() {
        return Collections.unmodifiableSortedSet(new TreeSet<>(referencing.keySet()));
    }

    @Override
    public SortedMap<String, SortedSet<String>> referencingClasses() {
        return referencing;
    }
}
