package fixture.noparams;

/** Compiled without -parameters, and abstract, so no code and no local variable table: its class file names no parameter. */
public interface NoParamsLookup {
    String find(String key);
}
