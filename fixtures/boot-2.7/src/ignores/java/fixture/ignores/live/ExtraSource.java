package fixture.ignores.live;

import org.springframework.beans.factory.InitializingBean;

public class ExtraSource implements InitializingBean {
    @Override
    public void afterPropertiesSet() {
        Makes.extra();
    }
}
