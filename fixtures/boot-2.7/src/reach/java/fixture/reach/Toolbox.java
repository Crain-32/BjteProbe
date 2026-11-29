package fixture.reach;

import org.springframework.stereotype.Component;

/** Uses a Tool given to it: what runs is one of five implementations, as the receiver decides. */
@Component
public class Toolbox {
    public static Tool pick(String what) {
        switch (what) {
            case "nail":
                return new Hammer();
            case "bolt":
                return new Wrench();
            case "plank":
                return new Saw();
            case "hole":
                return new Drill();
            default:
                return new Chisel();
        }
    }

    public String apply(Tool tool, String what) {
        return tool.use(what);
    }
}
