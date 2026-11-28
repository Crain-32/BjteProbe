package fixture.flowdispatch;

import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;

// A @Bean whose object's class its dataflow doesn't say (it comes from a Supplier bean).
// targets(c) is [NcPort#go] UNKNOWN ("no code"): flow reaches whatever implements it, UNKNOWN, not nothing.
interface NcPort {
    void go(String s);
}

class NcImpl implements NcPort {
    public void go(String s) {
        System.out.println(s);
    }
}

@Configuration(proxyBeanMethods = false)
class NcConfig {
    @Bean
    Supplier<NcPort> ncSupplier() {
        return NcImpl::new;
    }

    @Bean
    NcPort ncPort(Supplier<NcPort> supplier) {
        return supplier.get();
    }
}

@Component
class NcUser {
    @Autowired
    NcPort p;

    void go(String s) {
        p.go(s);
    }
}
