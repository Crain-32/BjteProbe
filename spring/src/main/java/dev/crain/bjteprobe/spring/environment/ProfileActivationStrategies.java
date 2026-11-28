package dev.crain.bjteprobe.spring.environment;

import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.VersionRange;
import dev.crain.bjteprobe.query.schema.FactStrategy;
import dev.crain.bjteprobe.spring.environment.ActivationKey.Status;
import dev.crain.bjteprobe.spring.platform.SpringComponents;
import java.util.List;

/** The two generations of document activation, checked against Boot 2.7.18's and 3.5.16's ConfigDataProperties. */
public final class ProfileActivationStrategies {
    private static final VersionRange LEGACY_READ = VersionRange.between("2.4", "3.0");

    /** Boot 2.4 to 2.7: both keys, the old one deprecated. */
    public static final FactStrategy WITH_LEGACY_KEY = FactStrategy.of("profile-activation.with-legacy-key",
            Applicability.inRange(SpringComponents.SPRING_BOOT, LEGACY_READ), List.of(ConfigFacts.ACTIVATION_KEY), extraction -> {
                extraction.add(ConfigFacts.ACTIVATION_KEY, Fact.of(new ActivationKey(ActivationKey.ON_PROFILE, Status.HONOURED)));
                extraction.add(ConfigFacts.ACTIVATION_KEY, Fact.of(new ActivationKey(ActivationKey.LEGACY, Status.HONOURED)));
            });

    /** Boot 3.0 and later: only on-profile; spring.profiles in a document stops the application starting. */
    public static final FactStrategy ON_PROFILE_ONLY = FactStrategy.of("profile-activation.on-profile-only",
            Applicability.inRange(SpringComponents.SPRING_BOOT, VersionRange.atLeast(LEGACY_READ.upper().orElseThrow().toString())),
            List.of(ConfigFacts.ACTIVATION_KEY), extraction -> {
                extraction.add(ConfigFacts.ACTIVATION_KEY, Fact.of(new ActivationKey(ActivationKey.ON_PROFILE, Status.HONOURED)));
                extraction.add(ConfigFacts.ACTIVATION_KEY, Fact.of(new ActivationKey(ActivationKey.LEGACY, Status.REJECTED)));
            });

    private ProfileActivationStrategies() {
    }
}
