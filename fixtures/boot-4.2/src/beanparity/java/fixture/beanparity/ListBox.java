package fixture.beanparity;

import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class ListBox implements BpBox<List<BpFruit>> {
    @Override
    public String open(String what) {
        return "ListBox:" + what;
    }
}
