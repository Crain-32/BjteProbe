package fixture.qualified;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

/**
 * Not modelled: @Qualifier("quiet") matches bean hush only if Spring reads the class of its object, QuietPump, rather
 * than its declared type, Pump, which depends on whether it was made before (AnnotationUtils on getType). UNKNOWN,
 * saying so. Optional, so Spring starts either way.
 */
@Component
public class Well {
    @Autowired(required = false)
    @Qualifier("quiet")
    private Pump pump;

    public void draw(String what) {
        pump.pump(what);
    }
}
