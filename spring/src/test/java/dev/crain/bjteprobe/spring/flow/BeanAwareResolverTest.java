package dev.crain.bjteprobe.spring.flow;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.dataflow.ChaResolver;
import dev.crain.bjteprobe.dataflow.JdkModels;
import dev.crain.bjteprobe.dataflow.Summaries;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.beans.Bean;
import dev.crain.bjteprobe.spring.beans.BeanFacts;
import dev.crain.bjteprobe.spring.beans.Enabled;
import java.util.List;
import dev.crain.bjteprobe.testkit.Fixtures;
import org.junit.jupiter.api.Test;

class BeanAwareResolverTest {
    /** Notifier has two implementations; only EmailNotifier is a bean, so only it can be behind Alerts.notifier. */
    @Test
    void injectedFieldCallsReachOnlyRegisteredBeans() {
        try (FixtureScan scan = FixtureScan.of(Fixtures.named("boot-4.2"), true)) {
            var alert = scan.index().type(TypeName.of("fixture.notify.Alerts")).orElseThrow().methods("alert").getFirst().ref();
            ChaResolver cha = new ChaResolver(scan.index(), 4);

            Summaries byHierarchy = new Summaries(scan.index(), cha, JdkModels.all(), Summaries.Options.DEFAULTS);
            assertThat(byHierarchy.analyze(alert).orElseThrow().returned().orElseThrow().render())
                    .isEqualTo("oneof(concat(\"email:\", p0(message)) | concat(\"sms:\", p0(message)))");

            List<Bean> beans = scan.relation(BeanFacts.BEAN).values();
            Summaries byBeans = new Summaries(scan.index(),
                    new BeanAwareResolver(cha, beans, bean -> Enabled.of(bean, scan.facts(), List.of()).value() != Tri.FALSE, scan.index(), 4),
                    JdkModels.all(), Summaries.Options.DEFAULTS);
            assertThat(byBeans.analyze(alert).orElseThrow().returned().orElseThrow().render()).isEqualTo("concat(\"email:\", p0(message))");
        }
    }

    /**
     * Pager's beans are a component (OnCallPager) and a @Bean declared as the interface (vendorPager, a VendorPager).
     * Narrowing to the beans' declared classes would find only OnCallPager.page and drop VendorPager.page, the call's real
     * target. Escalation's parameter is @Qualifier("vendorPager"), which Spring matches by the bean's name, so it injects
     * vendorPager alone, whose object is a VendorPager (objectClass): the call's one target, as the fixture says.
     */
    @Test
    void anInterfaceTypedBeanKeepsEveryImplementation() {
        try (FixtureScan scan = FixtureScan.of(Fixtures.named("boot-4.2"), true)) {
            var escalate = scan.index().type(TypeName.of("fixture.notify.Escalation")).orElseThrow().methods("escalate").getFirst().ref();
            Summaries summaries = SpringFlow.summaries(scan.scan());
            assertThat(summaries.analyze(escalate).orElseThrow().returned().orElseThrow().render())
                    .isEqualTo("concat(\"vendor:\", p0(message))");
        }
    }

    /** Mono.just(entry).map(LedgerRecord::of).map(LedgerDto::of): the Reactor models apply the method references. */
    @Test
    void reactorMapsApplyTheirFunctions() {
        try (FixtureScan scan = FixtureScan.of(Fixtures.named("boot-4.2"), true)) {
            var reactive = scan.index().type(TypeName.of("fixture.lineage.Ledger")).orElseThrow().methods("reactive").getFirst().ref();
            Summaries summaries = SpringFlow.summaries(scan.scan());
            assertThat(summaries.analyze(reactive).orElseThrow().returned().orElseThrow().render())
                    .isEqualTo("Mono{new LedgerDto(p0(entry).name, p0(entry).salary)}");
        }
    }
}
