package fixture.qualified;

import org.springframework.stereotype.Component;

/** A bean, also made by DockMaker from what Spring injects there under @Qualifier("beanDock"). */
@Component
public class QualDock {
    private final Dock dock;

    public QualDock(Dock dock) {
        this.dock = dock;
    }

    public void run(String ship) {
        dock.moor(ship);
    }
}
