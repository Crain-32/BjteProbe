package fixture.beanrules;

import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;

/**
 * {@code @Resource} resolves by name first (CommonAnnotationBeanPostProcessor.autowireResource): rsBeta and named get
 * RsBeta; other, whose name no bean has, falls back to the type, and gets the @Primary RsAlpha; the setter's property
 * rsBeta names RsBeta.
 */
@Component
public class RsUser {
    @Resource
    private RsGate rsBeta;
    @Resource(name = "rsBeta")
    private RsGate named;
    @Resource
    private RsGate other;
    private RsGate viaSetter;

    @Resource
    public void setRsBeta(RsGate gate) {
        this.viaSetter = gate;
    }

    public String open(String what) {
        return rsBeta.open(what);
    }

    public String openNamed(String what) {
        return named.open(what);
    }

    public String openOther(String what) {
        return other.open(what);
    }

    public String openSetter(String what) {
        return viaSetter.open(what);
    }
}
