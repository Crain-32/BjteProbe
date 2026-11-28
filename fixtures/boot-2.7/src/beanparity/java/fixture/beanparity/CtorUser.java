package fixture.beanparity;

import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * A required List parameter of the only constructor with nothing to collect gets an empty list
 * (ConstructorResolver.resolveAutowiredArgument's fallback), so Spring starts and the loop runs nothing; a provider's
 * Optional is an Optional of the choice (Optional[BpSoloImpl]).
 */
@Component
public class CtorUser {
    private final List<BpGhost> ghosts;
    private final ObjectProvider<Optional<BpSolo>> solo;

    public CtorUser(List<BpGhost> ghosts, ObjectProvider<Optional<BpSolo>> solo) {
        this.ghosts = ghosts;
        this.solo = solo;
    }

    public String haunt(String what) {
        String last = what;
        for (BpGhost ghost : ghosts) {
            last = ghost.boo(last);
        }
        return last;
    }
}
