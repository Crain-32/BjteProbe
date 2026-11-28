package fixture.beanparity;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;

/**
 * Points declared in an abstract superclass. Spring injects ResB into each of SubUser's: qualified by name, and by
 * @Resource's field name and setter property name.
 */
public abstract class BpBase {
    @Autowired
    @Qualifier("resB")
    private BpGate qualified;
    @jakarta.annotation.Resource
    private BpGate resB;
    private BpGate viaSetter;

    @jakarta.annotation.Resource
    public void setResB(BpGate gate) {
        this.viaSetter = gate;
    }

    public String useQualified(String what) {
        return qualified.open(what);
    }

    public String useField(String what) {
        return resB.open(what);
    }

    public String useSetter(String what) {
        return viaSetter.open(what);
    }
}
