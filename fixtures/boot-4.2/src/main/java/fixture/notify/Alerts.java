package fixture.notify;

import org.springframework.stereotype.Component;

@Component
public class Alerts {
    private final Notifier notifier;

    public Alerts(Notifier notifier) {
        this.notifier = notifier;
    }

    public String alert(String message) {
        return notifier.send(message);
    }
}
