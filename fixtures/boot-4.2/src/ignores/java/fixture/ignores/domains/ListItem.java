package fixture.ignores.domains;

/** Jackson makes it for a {@code List<ListItem>} body: the type is only in the generic signature (case listBody). */
public class ListItem {
    public ListItem() {
        Makes.listBody();
    }
}
