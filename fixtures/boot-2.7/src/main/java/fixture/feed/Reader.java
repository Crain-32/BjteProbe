package fixture.feed;

import org.springframework.stereotype.Component;

/** String s = feed.read(); gate.open(s): the call names Feed#read, and may run FeedA#read or FeedB#read. */
@Component
public class Reader {
    private final Feed feed;
    private final Gate gate;

    public Reader(Feed feed, Gate gate) {
        this.feed = feed;
        this.gate = gate;
    }

    public void pass() {
        String s = feed.read();
        gate.open(s);
    }
}
