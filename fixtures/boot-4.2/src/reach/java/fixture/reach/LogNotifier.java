package fixture.reach;

/** A Notifier no one makes a bean of: the class hierarchy lists it, Spring never injects it. */
public class LogNotifier implements Notifier {
    @Override
    public void send(String message) {
        System.err.println("log " + message);
    }
}
