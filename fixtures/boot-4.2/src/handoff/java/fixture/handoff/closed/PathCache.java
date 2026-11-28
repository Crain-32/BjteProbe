package fixture.handoff.closed;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * An application map that inherits {@code put} and overrides {@code removeEldestEntry}, which {@code put} calls: the
 * JDK's {@code put} runs application code no model of {@code put} answers for.
 */
public class PathCache extends LinkedHashMap<String, String> {
    private final String[] paths;

    public PathCache(String[] paths) {
        this.paths = paths;
    }

    @Override
    protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
        paths[0] = "/b/**";
        return false;
    }
}
