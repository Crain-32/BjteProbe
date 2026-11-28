package fixture.beanrules;

import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/** Raw: a match only in Spring's fallback pass, so @Primary decides nothing where the strict pass found a bean. */
@SuppressWarnings("rawtypes")
@Primary
@Component
public class RawRawBox implements RawBox {
    @Override
    public String open(String what) {
        return "RawRawBox:" + what;
    }
}
