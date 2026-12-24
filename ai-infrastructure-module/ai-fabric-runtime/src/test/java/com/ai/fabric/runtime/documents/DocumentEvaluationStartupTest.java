package com.ai.fabric.runtime.documents;

import ai.fabric.core.AICoreService;
import com.ai.fabric.runtime.evaluation.RagasWorker;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class DocumentEvaluationStartupTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
        .withUserConfiguration(DocumentEvaluationModels.class, RagasWorker.class)
        .withBean(ObjectMapper.class, ObjectMapper::new)
        .withBean(AICoreService.class, () -> mock(AICoreService.class));

    @Test
    void selectingRagasCannotEnableDisabledDocuments() {
        runner.withPropertyValues("loomai.documents.enabled=false", "loomai.documents.evaluation-provider=ragas")
            .run(ctx -> assertThat(ctx).hasNotFailed()
                .doesNotHaveBean(DocumentEvaluationModels.class).doesNotHaveBean(RagasWorker.class));
    }

    @Test
    void defaultDocumentJudgeDoesNotConstructThePythonWorker() {
        runner.withPropertyValues("loomai.documents.enabled=true", "loomai.documents.ragas.script=invalid")
            .run(ctx -> assertThat(ctx).hasNotFailed()
                .hasSingleBean(DocumentEvaluationModels.class).doesNotHaveBean(RagasWorker.class));
    }

    @Test
    void configuredRagasStillLoadsAndValidatesItsPathsAtStartup() {
        var enabled = runner.withPropertyValues("loomai.documents.enabled=true", "loomai.documents.evaluation-provider=ragas");
        enabled.run(ctx -> assertThat(ctx).hasNotFailed()
            .hasSingleBean(DocumentEvaluationModels.class).hasSingleBean(RagasWorker.class));
        enabled.withPropertyValues("loomai.documents.ragas.script=invalid")
            .run(ctx -> assertThat(ctx).hasFailed().getFailure().hasRootCauseInstanceOf(IllegalArgumentException.class));
    }
}
