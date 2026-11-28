package fixture.ignores.live;

import fixture.ignores.IgnoresApplication;
import org.springframework.boot.SpringApplication;

/** A second main: an extra primary source, and an initializer that registers a bean by its class. */
public class LiveLauncher {
    public static void main(String[] args) {
        SpringApplication application = new SpringApplication(IgnoresApplication.class, ExtraSource.class, ExtraCustomizer.class);
        application.addInitializers(new LiveInitializer());
        application.run(args);
    }
}
