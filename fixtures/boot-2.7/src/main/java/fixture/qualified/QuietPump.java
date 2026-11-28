package fixture.qualified;

import org.springframework.beans.factory.annotation.Qualifier;

/** Not a component: PumpConfig#hush makes it, as a Pump. Its class carries the qualifier; its bean's declared type doesn't. */
@Qualifier("quiet")
public class QuietPump implements Pump {
    @Override
    public void pump(String what) {
        System.out.println("quiet " + what);
    }
}
