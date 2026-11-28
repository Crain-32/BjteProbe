package fixture.notify;

/** Not a bean: nothing registers it. */
public class SmsNotifier implements Notifier {
    @Override
    public String send(String message) {
        return "sms:" + message;
    }
}
