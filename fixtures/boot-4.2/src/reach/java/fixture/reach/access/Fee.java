package fixture.reach.access;

/** The control: a package-private method LocalFee, in the same package, does override. */
public class Fee {
    void charge() {
        Stamp.fee();
    }
}
