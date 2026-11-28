package fixture.beanparity;

import org.springframework.stereotype.Component;

/**
 * The other family's @Resource and @Inject. Framework 6.2 processes both families (jakarta from 6.0, javax again from
 * 6.0.11 to 7.0): each field is injected.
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
