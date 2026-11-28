package fixture.ignores.live;

import javax.servlet.ServletContextEvent;
import javax.servlet.ServletContextListener;
import javax.servlet.annotation.WebListener;

/** Registered by @ServletComponentScan, by the annotation: no bean row names it. */
@WebListener
public class LiveWebListener implements ServletContextListener {
    @Override
    public void contextInitialized(ServletContextEvent event) {
        Makes.listener();
    }
}
