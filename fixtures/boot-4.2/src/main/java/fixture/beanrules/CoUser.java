package fixture.beanrules;

import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * list: both; iterable and byNumber: null (Spring unwraps neither an Iterable nor a Map without String keys);
 * sorted: null on 5.3 (only a Map itself is unwrapped), both from 6.1 (its fallback for other Map interfaces).
 */
@Component
public class CoUser {
    @Autowired
    private List<CoFruit> list;
    @Autowired(required = false)
    private Iterable<CoFruit> iterable;
    @Autowired(required = false)
    private Map<Integer, CoFruit> byNumber;
    @Autowired(required = false)
    private SortedMap<String, CoFruit> sorted;

    public int count() {
        return list.size();
    }
}
