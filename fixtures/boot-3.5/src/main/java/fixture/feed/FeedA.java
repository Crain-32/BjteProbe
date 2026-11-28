package fixture.feed;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Service("feedA")
@Profile("a")
public class FeedA implements Feed {
    @Override
    public String read() {
        return "/a/**";
    }
}
