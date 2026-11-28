package fixture.reach;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** The Notifier bean under the sms profile: which profile is active, the runtime decides. */
@Component
@Profile("sms")
public class SmsNotifier implements Notifier {
    @Override
    public void send(String message) {
        System.out.println("sms " + message);
    }
}
