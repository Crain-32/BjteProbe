package dev.crain.bjteprobe.query.eval;

import java.util.AbstractMap;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * The variables a binding loop has bound: one variable on top of those bound before it, which it shares instead of
 * copying, so binding a row costs one small object whatever the depth. A name bound again hides the outer one, as a
 * map's {@code put} would. Read-only.
 *
 * <p>Frames are looked up by name, rather than by slots the checker assigns, so the plan doesn't change.
 */
final class Env extends AbstractMap<String, Object> {
    private final String name;
    private final Object value;
    private final Map<String, Object> outer;

    private Env(String name, Object value, Map<String, Object> outer) {
        this.name = name;
        this.value = value;
        this.outer = outer;
    }

    /** {@code outer} with {@code name} bound to {@code value}. */
    static Map<String, Object> bind(Map<String, Object> outer, String name, Object value) {
        return new Env(name, value, outer);
    }

    @Override
    public Object get(Object key) {
        Map<String, Object> at = this;
        while (at instanceof Env env) {
            if (env.name.equals(key)) {
                return env.value;
            }
            at = env.outer;
        }
        return at.get(key);
    }

    @Override
    public boolean containsKey(Object key) {
        Map<String, Object> at = this;
        while (at instanceof Env env) {
            if (env.name.equals(key)) {
                return true;
            }
            at = env.outer;
        }
        return at.containsKey(key);
    }

    /** Every variable once, the nearest binding of each; built on demand, since evaluation only looks names up. */
    @Override
    public Set<Entry<String, Object>> entrySet() {
        Deque<Env> frames = new ArrayDeque<>();
        Map<String, Object> at = this;
        while (at instanceof Env env) {
            frames.push(env);
            at = env.outer;
        }
        Map<String, Object> all = new LinkedHashMap<>(at);
        frames.forEach(frame -> all.put(frame.name, frame.value));
        return Collections.unmodifiableMap(all).entrySet();
    }
}
