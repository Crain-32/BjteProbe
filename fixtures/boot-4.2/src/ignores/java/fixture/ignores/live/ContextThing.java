package fixture.ignores.live;

import org.springframework.beans.factory.InitializingBean;

public class ContextThing implements InitializingBean {
    @Override
    public void afterPropertiesSet() {
        Makes.context();
    }
}
