package fixture.reach;

/** Two beans implement it, each under a profile (MailNotifier, SmsNotifier), so a call on an injected Notifier may run either. */
public interface Notifier {
    void send(String message);
}
