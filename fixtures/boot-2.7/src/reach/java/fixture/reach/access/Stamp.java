package fixture.reach.access;

import java.util.ArrayList;
import java.util.List;

/**
 * Where each body of the access scenario records that it ran, so reaches(m, Stamp#..) says which body a call runs.
 * The scenario: calls whose named method a subclass declares again without overriding it (a private method, a
 * package-private one of another package), beside one it does override (same package, or through a class between).
 */
public final class Stamp {
    public static final List<String> RAN = new ArrayList<>();

    private Stamp() {
    }

    public static void ledger() {
        RAN.add("Ledger#post");
    }

    public static void auditedLedger() {
        RAN.add("AuditedLedger#post");
    }

    public static void tariff() {
        RAN.add("Tariff#rate");
    }

    public static void foreignTariff() {
        RAN.add("ForeignTariff#rate");
    }

    public static void fee() {
        RAN.add("Fee#charge");
    }

    public static void localFee() {
        RAN.add("LocalFee#charge");
    }

    public static void toll() {
        RAN.add("Toll#levy");
    }

    public static void openToll() {
        RAN.add("OpenToll#levy");
    }

    public static void cityToll() {
        RAN.add("CityToll#levy");
    }
}
