package fixture.handoff.closed;

import java.util.function.Consumer;

/** An application consumer that only reads: not every consumer is it. */
public class PathLogger implements Consumer<String[]> {
    @Override
    public void accept(String[] paths) {
        System.out.println(paths.length);
    }
}
