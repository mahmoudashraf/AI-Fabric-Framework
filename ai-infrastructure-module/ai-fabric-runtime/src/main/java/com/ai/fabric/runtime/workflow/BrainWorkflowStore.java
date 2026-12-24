package com.ai.fabric.runtime.workflow;

import ai.fabric.chat.control.ConversationControlStore;
import ai.fabric.chat.control.JdbcConversationControlStore;
import ai.fabric.execution.state.DurableExecutionRepository;
import ai.fabric.execution.state.JdbcDurableExecutionRepository;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** The SDK and canonical chat must share the Brain's single persistence unit. Never open a fallback store. */
@Component
final class BrainWorkflowStore {
    private final ObjectProvider<DataSource> sources;
    private final ObjectProvider<ConversationControlStore> chats;
    private final ObjectProvider<DurableExecutionRepository> jobs;

    BrainWorkflowStore(ObjectProvider<DataSource> sources, ObjectProvider<ConversationControlStore> chats,
                       ObjectProvider<DurableExecutionRepository> jobs) {
        this.sources = sources;
        this.chats = chats;
        this.jobs = jobs;
    }

    boolean ready() {
        try {
            if (!(chats.getIfUnique() instanceof JdbcConversationControlStore)
                || !(jobs.getIfUnique() instanceof JdbcDurableExecutionRepository)) return false;
            var all = sources.stream().limit(2).toList();
            return all.size() == 1 && persistentSchema(all.getFirst());
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    static boolean persistentSchema(DataSource source) {
        try (var connection = source.getConnection(); var statement = connection.createStatement()) {
            String url = connection.getMetaData().getURL();
            if (url == null || !(url.startsWith("jdbc:postgresql:") || url.startsWith("jdbc:h2:file:"))) return false;
            // Resolve the actual columns in one connection, with no content read.
            try (var ignored = statement.executeQuery("""
                SELECT m.conversation_id, s.conversation_id, e.protected_workflow_checkpoint,
                       e.goal_authority_reference, e.next_eligible_at, e.goal_notification_pending
                  FROM ai_conversation_message m, ai_conversation_orchestration_state s, ai_specialist_execution e
                 WHERE 1=0""")) {
                return !connection.isReadOnly();
            }
        } catch (SQLException unavailable) {
            return false;
        }
    }
}
