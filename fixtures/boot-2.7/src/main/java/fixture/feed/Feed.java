package fixture.feed;

/**
 * A source given as a call's targets. Reader#pass calls feed.read(), which names Feed#read and may run FeedA#read or
 * FeedB#read, each a bean under its own profile (a branch).
 */
public interface Feed {
    String read();
}
