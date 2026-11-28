package fixture.modern;

/** Java 21 shapes: a sealed hierarchy, records and a pattern switch (invokedynamic SwitchBootstraps.typeSwitch). */
public sealed interface Shape permits Shape.Circle, Shape.Square {
    record Circle(double radius) implements Shape {
    }

    record Square(double side) implements Shape {
    }

    static double area(Shape shape) {
        return switch (shape) {
            case Circle circle -> Math.PI * circle.radius() * circle.radius();
            case Square square -> square.side() * square.side();
        };
    }
}
