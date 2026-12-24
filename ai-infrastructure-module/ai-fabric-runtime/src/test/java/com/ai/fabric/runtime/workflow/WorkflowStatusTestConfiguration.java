package com.ai.fabric.runtime.workflow;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;

/** Keep the package-private store in focused contexts without starting a database. */
@TestConfiguration(proxyBeanMethods = false)
@Import({WorkflowAssistanceStatus.class, BrainWorkflowStore.class})
public class WorkflowStatusTestConfiguration {
}
