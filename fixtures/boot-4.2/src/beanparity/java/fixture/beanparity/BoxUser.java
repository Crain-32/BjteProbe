package fixture.beanparity;

import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * A raw class inside a type argument. Spring's strict pass doesn't match RawListBox (a BpBox<List>) to a
 * BpBox<List<BpFruit>>, and finds ListBox; it matches it to a BpBox<List<?>>.
 */
@Component
public class BoxUser {
    @Autowired
    private BpBox<List<BpFruit>> box;
    @Autowired
    private List<BpBox<List<BpFruit>>> boxes;

    public String open(String what) {
        return box.open(what);
    }
}
