package fixture.proxies;

/** Implemented by AsyncMailer, which only @Async proxies: whether that proxy is a JDK or a CGLIB one is a version fact. */
public interface Mailer {
    void mail(String to);
}
