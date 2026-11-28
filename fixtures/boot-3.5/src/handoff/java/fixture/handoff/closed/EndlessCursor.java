package fixture.handoff.closed;

import java.util.Iterator;
import java.util.NoSuchElementException;

/**
 * An application iterator that always has a next element. The class hierarchy must not read every
 * {@code Iterator#hasNext()} on a value whose class it doesn't know as this one's, {@code true}: on the JDK's own
 * iterator over a {@code Map.of(..)}, a for-each loop would never end, and what follows it, a chain's matcher included,
 * would never be reached.
 */
public class EndlessCursor implements Iterator<String> {
    @Override
    public boolean hasNext() {
        return true;
    }

    @Override
    public String next() {
        throw new NoSuchElementException();
    }
}
