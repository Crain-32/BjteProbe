package fixture.beanrules;

import org.springframework.stereotype.Component;

/** A strict match for {@code RawBox<RawApple>}: Spring's first pass finds it, so its fallback pass never runs. */
@Component
public class RawAppleBox implements RawBox<RawApple> {
    @Override
    public String open(String what) {
        return "RawAppleBox:" + what;
    }
}
