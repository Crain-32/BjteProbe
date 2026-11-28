package fixture.beanparity;

import java.util.List;
import org.springframework.stereotype.Component;

/** A raw List as its type argument. */
@SuppressWarnings("rawtypes")
@Component
public class RawListBox implements BpBox<List> {
    @Override
    public String open(String what) {
        return "RawListBox:" + what;
    }
}
