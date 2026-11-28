package fixture.qualified;

/** Two Hauler beans, told apart by their names, which a @Qualifier names. */
public interface Hauler {
    void carry(String parcel);
}
