package fixture.notify;

import org.springframework.stereotype.Component;

@Component
public class OnCallPager implements Pager {
    @Override
    public String page(String message) {
        return "oncall:" + message;
    }
}
