package fixture.beanparity;

import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Required collection points with no bean to collect: Spring fails to start (NoSuchBeanDefinitionException), unless
 * a library's bean, which the scan doesn't read, fits.
 */
@Component
public class ReqUser {
    @Autowired
    private List<BpGhost> ghosts;
    @Autowired
    private Map<String, BpGhost> ghostMap;
    @Autowired
    private BpGhost[] ghostArray;

    public int count() {
        return ghosts.size() + ghostMap.size() + ghostArray.length;
    }
}
