package fixture.beanparity;

import java.util.NavigableSet;
import java.util.SortedSet;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Spring converts the fruits it collects into a TreeSet (CollectionFactory), and BpApple and BpPear aren't
 * Comparable: sorted and navigable make Spring fail to start (ClassCastException), required or not. citrus: BpLemon
 * and BpLime are Comparable, so a TreeSet of both.
 */
@Component
public class SortUser {
    @Autowired(required = false)
    private SortedSet<BpFruit> sorted;
    @Autowired(required = false)
    private NavigableSet<BpFruit> navigable;
    @Autowired
    private SortedSet<BpCitrus> citrus;

    public int count() {
        return sorted.size() + navigable.size() + citrus.size();
    }
}
