package fixture.beanparity;

public interface BpCitrus extends Comparable<BpCitrus> {
    String peel(String what);

    @Override
    default int compareTo(BpCitrus other) {
        return getClass().getName().compareTo(other.getClass().getName());
    }
}
