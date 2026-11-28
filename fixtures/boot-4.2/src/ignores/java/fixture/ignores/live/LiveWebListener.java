package fixture.ignores.live;

import jakarta.servlet.ServletContextEvent;
import jakarta.servlet.ServletContextListener;
import jakarta.servlet.annotation.WebListener;

/** Registered by @ServletComponentScan, by the annotation: no bean row names it. */
@WebListener
public class LiveWebListener implements ServletContextListener {
    @Override
    public void contextInitialized(ServletContextEvent event) {
        Makes.listener();
    }
}
