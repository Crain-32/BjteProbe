package fixture.qualified;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

/** A hand-made QualDock given a @Qualifier("beanDock") parameter, which the bean resolution reads. */
@Component
public class DockMaker {
    private final QualDock made;

    public DockMaker(@Qualifier("beanDock") Dock dock) {
        this.made = new QualDock(dock);
    }

    public QualDock made() {
        return made;
    }
}
