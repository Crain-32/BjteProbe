package fixture.notify;

import org.springframework.stereotype.Component;

@Component
public class EmailNotifier implements Notifier {
    @Override
    public String send(String message) {
        return "email:" + message;
    }
}
