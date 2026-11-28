package fixture.feed;

import org.springframework.stereotype.Component;

/** The sink: what Reader#pass gives it came out of feed.read(). */
@Component
public class Gate {
    public void open(String path) {
        System.out.println("open " + path);
    }
}
