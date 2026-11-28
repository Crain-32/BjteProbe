package fixture.qualified;

/** A Pump bean, LoudPump, and a @Bean method declared as Pump whose object is a QuietPump, @Qualifier("quiet"). */
public interface Pump {
    void pump(String what);
}
