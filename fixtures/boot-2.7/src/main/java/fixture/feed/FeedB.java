package fixture.feed;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Service("feedB")
@Profile("b")
public class FeedB implements Feed {
    @Override
    public String read() {
        return "/b/**";
    }
}
