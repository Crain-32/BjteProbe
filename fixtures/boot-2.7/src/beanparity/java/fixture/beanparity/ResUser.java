package fixture.beanparity;

import org.springframework.stereotype.Component;

/**
 * The other family's @Resource and @Inject. Framework 5.3 processes javax.annotation.Resource and javax.inject.Inject
 * only: the jakarta ones here are no injection points, and each field stays null.
 */
@Component
public class ResUser {
    @jakarta.annotation.Resource
    private BpGate resB;
    @jakarta.annotation.Resource(name = "resB")
    private BpGate named;
    @jakarta.annotation.Resource
    private BpGate other;
    @jakarta.inject.Inject
    private BpGate injected;
    private BpGate viaSetter;

    @jakarta.annotation.Resource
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
