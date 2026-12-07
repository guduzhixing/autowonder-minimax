package com.aliyun.autowonder.executor;

import lombok.Getter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import javax.annotation.PostConstruct;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Configuration properties controlling which registered executor client kinds are creatable.
 * When {@code autowonder.executor.creatable-kinds} is blank, the descriptors' default {@code creatable} flags apply.
 */
@Component
@ConfigurationProperties(prefix = "autowonder.executor")
public class ExecutorKindProperties {

    @Getter
    private String creatableKinds = "";
    private Set<String> parsedCreatableKinds = Set.of();

    public void setCreatableKinds(String creatableKinds) {
        this.creatableKinds = creatableKinds == null ? "" : creatableKinds;
        this.parsedCreatableKinds = parseAndValidate(this.creatableKinds);
    }

    @PostConstruct
    public void validate() {
        this.parsedCreatableKinds = parseAndValidate(this.creatableKinds);
    }

    public boolean hasOverride() {
        return !parsedCreatableKinds.isEmpty();
    }

    public Set<String> configuredCreatableKinds() {
        return parsedCreatableKinds;
    }

    private static Set<String> parseAndValidate(String raw) {
        if (raw == null || raw.isBlank()) {
            return Set.of();
        }
        String[] tokens = raw.split(",", -1);
        Set<String> resolved = new LinkedHashSet<>();
        for (String token : tokens) {
            String trimmed = token.trim();
            if (trimmed.isEmpty()) {
                throw new IllegalStateException(
                        "Invalid empty entry in autowonder.executor.creatable-kinds: " + raw);
            }
            ExecutorProviderDescriptor descriptor = ExecutorProviderDescriptor.forClientKind(trimmed);
            if (descriptor == null) {
                throw new IllegalStateException(
                        "Invalid executor clientKind in autowonder.executor.creatable-kinds: " + trimmed);
            }
            resolved.add(descriptor.clientKind());
        }
        return Collections.unmodifiableSet(resolved);
    }
}
