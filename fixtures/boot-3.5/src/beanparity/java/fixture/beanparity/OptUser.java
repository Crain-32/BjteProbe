package fixture.beanparity;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Spring unwraps a collection, map or array inside an Optional (createOptionalDependency resolves a nested descriptor
 * through doResolveDependency), and a bounded wildcard element by its bound. Spring injects both fruits into each
 * (Optional[ArrayList[BpApple, BpPear]], ...).
 */
@Component
public class OptUser {
    @Autowired
    private Optional<List<BpFruit>> list;
    @Autowired(required = false)
    private Optional<Set<BpFruit>> set;
    @Autowired
    private Optional<Map<String, BpFruit>> map;
    @Autowired
    private Optional<BpFruit[]> array;
    @Autowired
    private List<? extends BpFruit> bounded;
    @Autowired
    private Map<String, ? extends BpFruit> boundedMap;

    public int count() {
        return list.map(List::size).orElse(0) + set.map(Set::size).orElse(0) + map.map(Map::size).orElse(0) + array.map(all -> all.length).orElse(0)
                + bounded.size() + boundedMap.size();
    }
}
