package com.ai.fabric.runtime.boot;

import org.junit.jupiter.api.Test;
import org.quartz.Scheduler;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.quartz.autoconfigure.QuartzAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

class RuntimeQuartzImportFilterTest {
    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration(QuartzAutoConfiguration.class)
    static class QuartzOnly {}

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
        .withUserConfiguration(QuartzOnly.class);

    @Test
    void disabledFeatureDoesNotAllocateAPausedScheduler() {
        runner.withPropertyValues("loomai.smart-brain.enabled=false", "spring.quartz.auto-startup=false")
            .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(Scheduler.class));
    }

    @Test
    void enabledFeatureCanRegisterJobsEvenWhenPaused() {
        runner.withPropertyValues("loomai.smart-brain.enabled=true", "spring.quartz.auto-startup=false")
            .run(context -> assertThat(context.getBean(Scheduler.class).isStarted()).isFalse());
    }

    @Test
    void explicitStartupIsRespectedEvenWithoutSmartBrainJobs() {
        runner.withPropertyValues("loomai.smart-brain.enabled=false", "spring.quartz.auto-startup=true")
            .run(context -> assertThat(context.getBean(Scheduler.class).isStarted()).isTrue());
    }

    @Test
    void missingFeatureFlagDoesNotChangeBootDefaults() {
        runner.withPropertyValues("spring.quartz.auto-startup=false")
            .run(context -> assertThat(context).hasSingleBean(Scheduler.class));
    }
}
