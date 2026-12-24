package com.ai.fabric.runtime.workflow;

import ai.fabric.chat.control.ConversationControlStore;
import ai.fabric.chat.control.JdbcConversationControlStore;
import ai.fabric.execution.specialist.SpecialistId;
import ai.fabric.execution.state.*;
import ai.fabric.intent.orchestration.workflow.WorkflowAllowance;
import ai.fabric.intent.orchestration.workflow.WorkflowCheckpoint;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.time.*;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import static org.assertj.core.api.Assertions.*;

class BrainWorkflowStoreTest {
    @Test void chatAndEncryptedProgressReopenTogether(@TempDir Path dir) {
        String url = "jdbc:h2:file:" + dir.resolve("single-brain") + ";MODE=PostgreSQL;DB_CLOSE_ON_EXIT=FALSE";
        var source = new DriverManagerDataSource(url, "sa", "");
        var mapper = new ObjectMapper().findAndRegisterModules();
        var security = new DurableExecutionSecurity(mapper, "workflow-test-encryption-secret-0001", "workflow-test-fingerprint-secret-0002");
        assertThat(BrainWorkflowStore.persistentSchema(source)).isFalse();
        var chats = new JdbcConversationControlStore(source, mapper, true);
        var jobs = new JdbcDurableExecutionRepository(source, true);
        var beans = new DefaultListableBeanFactory();
        beans.registerSingleton("brain", source);
        beans.registerSingleton("chats", chats);
        beans.registerSingleton("jobs", jobs);
        var store = new BrainWorkflowStore(beans.getBeanProvider(DataSource.class),
            beans.getBeanProvider(ConversationControlStore.class), beans.getBeanProvider(DurableExecutionRepository.class));
        assertThat(store.ready()).isTrue();
        var now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        var deadline = now.plusSeconds(120);
        var record = DurableExecutionRecord.queued("work", SpecialistId.of("workflow-review", "1"),
            "a".repeat(64), "b".repeat(64), "c".repeat(64), "d".repeat(64),
            security.protect(Map.of("query", "private input"), "work:request"), deadline, now,
            Duration.ofDays(1)).claimed("lease", now, deadline);
        jobs.create(record);
        var saved = new DurableWorkflowCheckpointStore(jobs, security, mapper, Clock.systemUTC(), record);
        var checkpoint = new WorkflowCheckpoint("work", "d".repeat(64), "b".repeat(64), "a".repeat(64),
            deadline, 0, WorkflowAllowance.Usage.empty(), java.util.List.of(), WorkflowCheckpoint.State.RUNNING, null, java.util.List.of(), null);
        assertThat(saved.create(checkpoint)).isTrue();
        new JdbcTemplate(source).update("""
            INSERT INTO ai_conversation_message (message_id, tenant_id, deployment_id, conversation_id, owner_id,
                message_sequence, participant_role, actor_ref, content, client_message_id, metadata_json, created_at)
            VALUES ('message', 'tenant', 'deployment', 'thread', 'alice', 1, 'USER', 'alice', 'Review items', 'turn', '{}', CURRENT_TIMESTAMP)
            """);
        // DriverManagerDataSource has no pool. Each call closes the file; the replacement sees only persisted state.
        var reopened = new DriverManagerDataSource(url, "sa", "");
        assertThat(BrainWorkflowStore.persistentSchema(reopened)).isTrue();
        var restarted = new JdbcDurableExecutionRepository(reopened, false);
        var restored = restarted.findById("work").orElseThrow();
        assertThat(restored.protectedRequest()).doesNotContain("private input");
        assertThat(new DurableWorkflowCheckpointStore(restarted, security, mapper, Clock.systemUTC(), restored)
            .find("work").orElseThrow().deadline()).isEqualTo(deadline);
        assertThat(new JdbcTemplate(reopened).queryForObject("SELECT content FROM ai_conversation_message", String.class))
            .isEqualTo("Review items");
        beans.registerSingleton("unrelated", new DriverManagerDataSource("jdbc:h2:mem:extra"));
        assertThat(store.ready()).isFalse();
    }

    @Test void inMemoryExecutionCannotAdvertiseDurability() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:ephemeral;DB_CLOSE_DELAY=-1", "sa", "");
        new JdbcConversationControlStore(source, new ObjectMapper(), true);
        new JdbcDurableExecutionRepository(source, true);
        assertThat(BrainWorkflowStore.persistentSchema(source)).isFalse();
    }
}
