package dev.crain.bjteprobe.spring.vocabulary;

import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.query.schema.AttrSym;
import java.util.ArrayList;
import java.util.List;

/** Every symbol the spring domain knows about Spring and the libraries around it. */
public final class SpringVocabulary {
    private static final List<Symbol> SYMBOLS;
    private static final List<AttrSym<?>> ATTRIBUTES;

    static {
        List<Symbol> symbols = new ArrayList<>();
        symbols.addAll(JakartaEe.symbols());
        symbols.addAll(SpringFramework.symbols());
        symbols.addAll(SpringBoot.symbols());
        symbols.addAll(SpringSecurity.symbols());
        symbols.addAll(SpringSecurityReactive.symbols());
        symbols.addAll(Jackson.symbols());
        symbols.addAll(SpringSecurity.authoritySymbols());
        symbols.addAll(SpringBoot.resourceServerSymbols());
        symbols.addAll(SpringWeb.symbols());
        symbols.addAll(SpringWebFn.symbols());
        symbols.addAll(SpringAop.symbols());
        SYMBOLS = List.copyOf(symbols);
        List<AttrSym<?>> attributes = new ArrayList<>();
        attributes.addAll(JakartaEe.attributes());
        attributes.addAll(SpringFramework.attributes());
        attributes.addAll(SpringBoot.attributes());
        attributes.addAll(SpringSecurity.attributes());
        attributes.addAll(SpringSecurityReactive.attributes());
        attributes.addAll(SpringAop.attributes());
        ATTRIBUTES = List.copyOf(attributes);
    }

    private SpringVocabulary() {
    }

    public static List<Symbol> symbols() {
        return SYMBOLS;
    }

    /** Every typed annotation attribute: what a row narrowed to the annotation may read. Their spellings are in {@link #symbols()}. */
    public static List<AttrSym<?>> attributes() {
        return ATTRIBUTES;
    }
}
