package fixture.beanparity;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Calls through an empty point's value. No bean is a BpPort: the Optional is empty, the list, array and map null, the
 * provider gives null, so each call runs nothing, whether it goes through the Optional, the provider, a for-each over
 * the list, the array or the map's values. solo: one BpSolo, the control.
 */
@Component
public class ThroughUser {
    @Autowired
    private Optional<BpPort> optional;
    @Autowired(required = false)
    private List<BpPort> list;
    @Autowired
    private ObjectProvider<BpPort> provider;
    @Autowired(required = false)
    private BpPort[] array;
    @Autowired(required = false)
    private Map<String, BpPort> map;
    @Autowired
    private Optional<BpSolo> solo;

    public String viaOptional(String what) {
        return optional.get().go(what);
    }

    public String viaList(String what) {
        return list.get(0).go(what);
    }

    public String viaEach(String what) {
        String last = what;
        for (BpPort port : list) {
            last = port.go(last);
        }
        return last;
    }

    public String viaProvider(String what) {
        return provider.getIfAvailable().go(what);
    }

    public String viaArray(String what) {
        return array[0].go(what);
    }

    public String viaMap(String what) {
        return map.get("k").go(what);
    }

    public String viaSolo(String what) {
        return solo.get().shine(what);
    }
}
