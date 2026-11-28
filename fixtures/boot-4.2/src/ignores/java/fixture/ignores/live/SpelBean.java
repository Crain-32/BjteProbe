package fixture.ignores.live;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** SpEL's T(..) names a class Spring loads to call its static method. */
@Component
public class SpelBean {
    @Value("#{T(fixture.ignores.live.SpelUtil).val()}")
    private String value;
}
