package dev.crain.bjteprobe.code.calls;

import dev.crain.bjteprobe.code.MethodRef;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * The call graph's strongly connected components ({@link Edges}): the recursion cycles, each the methods that call
 * each other, directly or through others. Found once, by Tarjan's algorithm (iterative, so a long call chain doesn't
 * exhaust the stack); a method in no cycle is a component of its own, recursive only where it calls itself.
 */
public final class Components {
    private final Map<MethodRef, Set<MethodRef>> component = new HashMap<>();
    private final Set<MethodRef> recursive = new TreeSet<>();

    private Components() {
    }

    /** The components of {@code edges}' methods. */
    public static Components of(Edges edges) {
        Components found = new Components();
        found.search(edges);
        return found;
    }

    /**
     * The recursion cycle {@code method} is in: the methods of its component, sorted, where it has more than one or the
     * method calls itself; empty for a method in no cycle (or one the edges don't list).
     */
    public Optional<Set<MethodRef>> cycle(MethodRef method) {
        return recursive.contains(method) ? Optional.of(component.get(method)) : Optional.empty();
    }

    private record Frame(MethodRef method, Iterator<MethodRef> next) {
    }

    private void search(Edges edges) {
        Map<MethodRef, Integer> index = new HashMap<>();
        Map<MethodRef, Integer> low = new HashMap<>();
        Deque<MethodRef> stack = new ArrayDeque<>();
        Set<MethodRef> onStack = new java.util.HashSet<>();
        int counter = 0;
        for (MethodRef root : edges.methods()) {
            if (index.containsKey(root)) {
                continue;
            }
            Deque<Frame> frames = new ArrayDeque<>();
            index.put(root, counter);
            low.put(root, counter++);
            stack.push(root);
            onStack.add(root);
            frames.push(new Frame(root, edges.successors(root).iterator()));
            while (!frames.isEmpty()) {
                Frame frame = frames.peek();
                if (frame.next().hasNext()) {
                    MethodRef next = frame.next().next();
                    if (!index.containsKey(next)) {
                        index.put(next, counter);
                        low.put(next, counter++);
                        stack.push(next);
                        onStack.add(next);
                        frames.push(new Frame(next, edges.successors(next).iterator()));
                    } else if (onStack.contains(next)) {
                        low.put(frame.method(), Math.min(low.get(frame.method()), index.get(next)));
                    }
                    continue;
                }
                frames.pop();
                MethodRef method = frame.method();
                if (!frames.isEmpty()) {
                    MethodRef parent = frames.peek().method();
                    low.put(parent, Math.min(low.get(parent), low.get(method)));
                }
                if (low.get(method).equals(index.get(method))) {
                    List<MethodRef> members = new ArrayList<>();
                    MethodRef popped;
                    do {
                        popped = stack.pop();
                        onStack.remove(popped);
                        members.add(popped);
                    } while (!popped.equals(method));
                    Set<MethodRef> set = Collections.unmodifiableSet(new TreeSet<>(members));
                    members.forEach(member -> component.put(member, set));
                    if (members.size() > 1 || edges.successors(method).contains(method)) {
                        recursive.addAll(members);
                    }
                }
            }
        }
    }
}
