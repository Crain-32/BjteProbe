package fixture.reach;

import org.springframework.stereotype.Component;

/** Uses a Tool given to it: what runs is one of five implementations, as the receiver decides. */
@Component
public class Toolbox {
    public static Tool pick(String what) {
        return switch (what) {
            case "nail" -> new Hammer();
            case "bolt" -> new Wrench();
            case "plank" -> new Saw();
            case "hole" -> new Drill();
            default -> new Chisel();
        };
    }

    public String apply(Tool tool, String what) {
        return tool.use(what);
    }
}
