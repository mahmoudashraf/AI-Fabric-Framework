package com.ai.fabric.runtime.boot;

import org.springframework.boot.autoconfigure.AutoConfigurationImportFilter;
import org.springframework.boot.autoconfigure.AutoConfigurationMetadata;
import org.springframework.context.EnvironmentAware;
import org.springframework.core.env.Environment;

import java.util.Arrays;

/** auto-startup=false alone still constructs a JDBC scheduler and its worker pool. */
public final class RuntimeQuartzImportFilter implements AutoConfigurationImportFilter, EnvironmentAware {
    private static final String QUARTZ = "org.springframework.boot.quartz.autoconfigure.QuartzAutoConfiguration";
    private Environment environment;

    @Override
    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }

    @Override
    public boolean[] match(String[] candidates, AutoConfigurationMetadata metadata) {
        boolean[] matches = new boolean[candidates.length];
        Arrays.fill(matches, true);
        // Preserve paused schedulers used for registration and any explicit Quartz startup.
        if ("false".equalsIgnoreCase(environment.getProperty("loomai.smart-brain.enabled"))
                && "false".equalsIgnoreCase(environment.getProperty("spring.quartz.auto-startup"))) {
            for (int i = 0; i < candidates.length; i++) {
                if (QUARTZ.equals(candidates[i])) matches[i] = false;
            }
        }
        return matches;
    }
}
