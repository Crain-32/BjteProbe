package dev.crain.bjteprobe.dataflow;

import dev.crain.bjteprobe.code.Hierarchy;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.core.Tri;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Finds the model for a call: one for the type the call names, else one for a supertype of it. */
public final class MethodModels {
    private final Map<String, List<MethodModel>> byName = new HashMap<>();
    private final Map<String, Optional<MethodModel>> found = new HashMap<>();

    public MethodModels(List<MethodModel> models) {
        for (MethodModel model : models) {
            model.names().forEach(name -> byName.computeIfAbsent(name, ignored -> new ArrayList<>()).add(model));
        }
    }

    public Optional<MethodModel> find(Invocation invocation, Hierarchy hierarchy) {
        TypeName owner = invocation.method().owner();
        String name = invocation.method().name();
        String key = owner.binaryName() + "#" + name;
        Optional<MethodModel> known = found.get(key);
        if (known != null) {
            return known;
        }
        List<MethodModel> candidates = byName.getOrDefault(name, List.of());
        Optional<MethodModel> model = candidates.stream().filter(candidate -> candidate.owner().equals(owner)).findFirst()
                .or(() -> candidates.stream().filter(candidate -> hierarchy.isSubtype(owner, candidate.owner()) == Tri.TRUE).findFirst());
        found.put(key, model);
        return model;
    }
}
