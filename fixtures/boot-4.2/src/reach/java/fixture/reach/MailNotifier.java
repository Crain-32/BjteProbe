package fixture.reach;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** The Notifier bean under the mail profile: which profile is active, the runtime decides. */
@Component
@Profile("mail")
public class MailNotifier implements Notifier {
    @Override
    public void send(String message) {
        System.out.println("mail " + message);
    }
}
