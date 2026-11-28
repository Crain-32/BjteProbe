package fixture.ignores.live;

import org.springframework.beans.factory.InitializingBean;

public class SelectedThing implements InitializingBean {
    @Override
    public void afterPropertiesSet() {
        Makes.selected();
    }
}
