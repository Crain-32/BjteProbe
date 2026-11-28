package fixture.proxies;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("sms")
public class SmsChannel implements Channel {
    @Override
    public void send(String message) {
        System.out.println("sms " + message);
    }
}
