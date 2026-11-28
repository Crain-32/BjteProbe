package fixture.beanparity;

import org.springframework.stereotype.Component;

/**
 * The other family's @Resource and @Inject. Framework 7.1 processes jakarta.annotation.Resource and
 * jakarta.inject.Inject only: the javax ones here are no injection points, and each field stays null.
 */
@Component
public class ResUser {
    @javax.annotation.Resource
    private BpGate resB;
    @javax.annotation.Resource(name = "resB")
    private BpGate named;
    @javax.annotation.Resource
    private BpGate other;
    @javax.inject.Inject
    private BpGate injected;
    private BpGate viaSetter;

    @javax.annotation.Resource
    public void setResB(BpGate gate) {
        this.viaSetter = gate;
    }

    public String open(String what) {
        return resB.open(what);
    }

    public String openNamed(String what) {
        return named.open(what);
    }

    public String openOther(String what) {
        return other.open(what);
    }

    public String openInjected(String what) {
        return injected.open(what);
    }

    public String openSetter(String what) {
        return viaSetter.open(what);
    }
}
