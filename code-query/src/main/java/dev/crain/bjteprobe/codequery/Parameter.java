package dev.crain.bjteprobe.codequery;

import dev.crain.bjteprobe.code.MethodRef;

/**
 * A method's or constructor's parameter, by its method and its position in the descriptor ({@code m.parameters p}).
 * What the class file says about it ({@code p.name}, {@code p.nameSource}) is looked up in the scan when read, as a
 * method's modifiers are; its type is the descriptor's.
 */
public record Parameter(MethodRef method, int index) {
    public Parameter {
        if (index < 0) {
            throw new IllegalArgumentException("A parameter's index is at least 0: " + index);
        }
    }

    /** {@code fixture.web.GreetingController#greet(java.lang.String) param 0}, as the {@code annotation} relation names it. */
    public String render() {
        return CodeTypes.render(method) + " param " + index;
    }

    @Override
    public String toString() {
        return render();
    }
}
