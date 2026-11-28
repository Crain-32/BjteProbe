package fixture.ignores.domains;

/** Jackson calls its accessor when it writes the response (case recordAccessor). */
public record RecordBody(String name) {
    @Override
    public String name() {
        Makes.recordAccessor();
        return name;
    }
}
