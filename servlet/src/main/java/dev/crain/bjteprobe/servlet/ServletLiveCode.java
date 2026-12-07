package dev.crain.bjteprobe.servlet;

import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.codequery.LiveCode;
import dev.crain.bjteprobe.codequery.LiveCodeContributor;
import java.util.HashSet;
import java.util.Set;

/**
 * The {@code servlet} domain's {@code ignoreDeadCode} rule: once a reached class has {@code @ServletComponentScan},
 * every application class annotated {@code @WebServlet}, {@code @WebFilter} or {@code @WebListener} is made (every
 * method of it reached), in any package. Not handled: the scan's packages aren't read, so a component outside them is
 * kept live (generous: it may be dead code that still counts). Run where the {@code servlet} domain is in scope, or a
 * domain that includes it ({@code spring}).
 */
public final class ServletLiveCode implements LiveCodeContributor {
    @Override
    public String domain() {
        return ServletSchema.DOMAIN;
    }

    @Override
    public void contribute(LiveCode.Round round) {
        Set<String> scan = round.names(ServletVocabulary.SERVLET_COMPONENT_SCAN);
        boolean scanned = false;
        for (TypeName name : round.classesSince()) {
            scanned |= round.index().type(name).filter(type -> type.annotations().stream().anyMatch(annotation -> scan.contains(annotation.type().binaryName())))
                    .isPresent();
        }
        if (!scanned) {
            return;
        }
        Set<String> components = new HashSet<>(round.names(ServletVocabulary.WEB_SERVLET));
        components.addAll(round.names(ServletVocabulary.WEB_FILTER));
        components.addAll(round.names(ServletVocabulary.WEB_LISTENER));
        for (TypeInfo type : round.index().applicationTypes()) {
            if (type.annotations().stream().anyMatch(annotation -> components.contains(annotation.type().binaryName()))) {
                round.made(type.name());
            }
        }
    }
}
