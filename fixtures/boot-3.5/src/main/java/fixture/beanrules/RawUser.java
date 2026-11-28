package fixture.beanrules;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** box: RawAppleBox (the strict pass); pearBox: RawRawBox (no strict match, so the fallback pass). */
@Component
public class RawUser {
    @Autowired
    private RawBox<RawApple> box;
    @Autowired
    private RawBox<RawPear> pearBox;

    public String open(String what) {
        return box.open(what);
    }

    public String openPear(String what) {
        return pearBox.open(what);
    }
}
