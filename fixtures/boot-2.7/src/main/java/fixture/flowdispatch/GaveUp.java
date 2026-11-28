package fixture.flowdispatch;

import org.springframework.stereotype.Component;

// Five implementations, past the call resolution's bound (maxTargets 4): the class hierarchy gives up on shape.name()
// and shape.draw(s). Flow must not name only GuShape#name there (0 rows, complete, for any implementation).
interface GuShape {
    String name();

    void draw(String s);
}

class GuCircle implements GuShape {
    public String name() {
        return "circle";
    }

    public void draw(String s) {
        System.out.println(s);
    }
}

class GuSquare implements GuShape {
    public String name() {
        return "square";
    }

    public void draw(String s) {
        System.out.println(s);
    }
}

class GuTriangle implements GuShape {
    public String name() {
        return "triangle";
    }

    public void draw(String s) {
        System.out.println(s);
    }
}

class GuHexagon implements GuShape {
    public String name() {
        return "hexagon";
    }

    public void draw(String s) {
        System.out.println(s);
    }
}

class GuStar implements GuShape {
    public String name() {
        return "star";
    }

    public void draw(String s) {
        System.out.println(s);
    }
}

@Component
class GuPainter {
    void paint(GuShape shape) {
        System.out.println(shape.name());
    }

    void trace(GuShape shape, String s) {
        shape.draw(s);
    }
}
