package fixture.ignores.live;

import org.springframework.beans.factory.InitializingBean;

public class RegisteredThing implements InitializingBean {
    @Override
    public void afterPropertiesSet() {
        Makes.registered();
    }
}
