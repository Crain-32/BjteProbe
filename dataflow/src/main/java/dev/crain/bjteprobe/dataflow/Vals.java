package dev.crain.bjteprobe.dataflow;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.TreeSet;

/** Operations over the structure of {@link Val}s. */
final class Vals {
    private Vals() {
    }

    /** Rebuilds {@code value} bottom-up, applying {@code step} to each part after its own parts are rebuilt. */
    static Val transform(Val value, java.util.function.UnaryOperator<Val> step) {
        Val rebuilt = switch (value) {
            case Val.Field field -> new Val.Field(transform(field.base(), step), field.field());
            case Val.Obj obj -> new Val.Obj(obj.type(), obj.constructor(), all(obj.args(), step), obj.site());
            case Val.ArrayOf array -> {
                TreeMap<Integer, Val> elements = new TreeMap<>();
                array.elements().forEach((index, element) -> elements.put(index, transform(element, step)));
                yield new Val.ArrayOf(array.component(), array.site(), elements, array.anyIndex().map(any -> transform(any, step)));
            }
            case Val.Call call -> new Val.Call(call.method(), call.receiver().map(receiver -> transform(receiver, step)),
                    all(call.args(), step), call.site(), call.through());
            case Val.Fn fn -> new Val.Fn(fn.iface(), fn.method(), fn.impl(), fn.kind(), all(fn.captured(), step));
            case Val.Concat concat -> concat(concat.parts().stream().map(part -> switch (part) {
                case Val.Concat.Text text -> (Val.Concat.Part) text;
                case Val.Concat.Value part1 -> new Val.Concat.Value(transform(part1.value(), step));
            }).toList());
            case Val.OneOf oneOf -> {
                Val merged = null;
                for (Val option : oneOf.options()) {
                    merged = Dataflow.merge(merged, transform(option, step));
                }
                yield merged;
            }
            case Val.Container container -> new Val.Container(container.kind(), container.key().map(key -> transform(key, step)),
                    container.element().map(element -> transform(element, step)));
            case Val.Domain domain -> new Val.Domain(domain.value().substitute(part -> transform(part, step)));
            default -> value;
        };
        return step.apply(rebuilt);
    }

    private static List<Val> all(List<Val> values, java.util.function.UnaryOperator<Val> step) {
        return values.stream().map(value -> transform(value, step)).toList();
    }

    /** Concatenation, normalised: constants become text, nested concatenations flatten, all-text is a constant. */
    static Val concat(List<Val.Concat.Part> parts) {
        List<Val.Concat.Part> flat = new ArrayList<>();
        for (Val.Concat.Part part : parts) {
            switch (part) {
                case Val.Concat.Text text -> flat.add(text);
                case Val.Concat.Value value -> {
                    switch (value.value()) {
                        case Val.Const constant -> flat.add(new Val.Concat.Text(String.valueOf(constant.value())));
                        case Val.Concat inner -> flat.addAll(inner.parts());
                        default -> flat.add(value);
                    }
                }
            }
        }
        List<Val.Concat.Part> merged = new ArrayList<>();
        for (Val.Concat.Part part : flat) {
            if (part instanceof Val.Concat.Text text && !merged.isEmpty() && merged.getLast() instanceof Val.Concat.Text previous) {
                merged.set(merged.size() - 1, new Val.Concat.Text(previous.text() + text.text()));
            } else if (!(part instanceof Val.Concat.Text text && text.text().isEmpty())) {
                merged.add(part);
            }
        }
        if (merged.stream().allMatch(Val.Concat.Text.class::isInstance)) {
            return Val.Const.of(merged.stream().map(part -> ((Val.Concat.Text) part).text()).reduce("", String::concat));
        }
        return new Val.Concat(merged);
    }

    /** The number of values in {@code value}'s tree, counting shared parts each time, or {@code limit + 1} if more. */
    static int size(Val value, int limit) {
        int[] budget = {limit + 1};
        count(value, budget);
        return limit + 1 - Math.max(budget[0], 0);
    }

    private static void count(Val value, int[] budget) {
        if (--budget[0] <= 0) {
            return;
        }
        switch (value) {
            case Val.Field field -> count(field.base(), budget);
            case Val.Obj obj -> obj.args().forEach(arg -> count(arg, budget));
            case Val.ArrayOf array -> {
                array.elements().values().forEach(element -> count(element, budget));
                array.anyIndex().ifPresent(any -> count(any, budget));
            }
            case Val.Call call -> {
                call.receiver().ifPresent(receiver -> count(receiver, budget));
                call.args().forEach(arg -> count(arg, budget));
            }
            case Val.Fn fn -> fn.captured().forEach(captured -> count(captured, budget));
            case Val.Concat concat -> concat.parts().forEach(part -> {
                if (part instanceof Val.Concat.Value part1) {
                    count(part1.value(), budget);
                }
            });
            case Val.OneOf oneOf -> oneOf.options().forEach(option -> count(option, budget));
            case Val.Container container -> {
                container.key().ifPresent(key -> count(key, budget));
                container.element().ifPresent(element -> count(element, budget));
            }
            default -> {
            }
        }
    }

    /** {@code value} with every part below {@code depth} levels replaced by a {@link Val.Cut} of that part's sources. */
    static Val truncate(Val value, int depth) {
        if (value.depth() <= depth) {
            return value;
        }
        if (depth <= 1) {
            return new Val.Cut("depth", value.sources());
        }
        int below = depth - 1;
        return switch (value) {
            case Val.Field field -> new Val.Field(truncate(field.base(), below), field.field());
            case Val.Obj obj -> new Val.Obj(obj.type(), obj.constructor(), all(obj.args(), below), obj.site());
            case Val.ArrayOf array -> {
                TreeMap<Integer, Val> elements = new TreeMap<>();
                array.elements().forEach((index, element) -> elements.put(index, truncate(element, below)));
                yield new Val.ArrayOf(array.component(), array.site(), elements, array.anyIndex().map(any -> truncate(any, below)));
            }
            case Val.Call call -> new Val.Call(call.method(), call.receiver().map(receiver -> truncate(receiver, below)),
                    all(call.args(), below), call.site(), call.through());
            case Val.Fn fn -> new Val.Fn(fn.iface(), fn.method(), fn.impl(), fn.kind(), all(fn.captured(), below));
            case Val.Concat concat -> new Val.Concat(concat.parts().stream().map(part -> switch (part) {
                case Val.Concat.Text text -> (Val.Concat.Part) text;
                case Val.Concat.Value part1 -> new Val.Concat.Value(truncate(part1.value(), below));
            }).toList());
            case Val.OneOf oneOf -> {
                TreeSet<Val> options = new TreeSet<>();
                oneOf.options().forEach(option -> options.add(truncate(option, below)));
                yield options.size() == 1 ? options.first() : new Val.OneOf(options);
            }
            case Val.Container container -> new Val.Container(container.kind(), container.key().map(key -> truncate(key, below)),
                    container.element().map(element -> truncate(element, below)));
            default -> new Val.Cut("depth", value.sources());
        };
    }

    private static List<Val> all(List<Val> values, int depth) {
        return values.stream().map(value -> truncate(value, depth)).toList();
    }
}
