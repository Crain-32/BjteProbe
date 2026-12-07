package fixture.globalsecurity;

/** No method security of its own: its methods run unchecked, also when a subclass's class carries an annotation. */
public class BaseOperations {
    public String status() {
        return "up";
    }
}
