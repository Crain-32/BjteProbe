package fixture.proxies;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("mail")
public class MailChannel implements Channel {
    @Override
    public void send(String message) {
        System.out.println("mail " + message);
    }
}
