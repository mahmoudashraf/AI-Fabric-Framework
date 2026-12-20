package com.ai.fabric.runtime.tasks;

import ai.fabric.config.AIProviderConfig;
import ai.fabric.dto.AIEmbeddingRequest;
import ai.fabric.dto.AIGenerationRequest;
import ai.fabric.provider.springai.SpringAiModelResolver;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.openai.OpenAiChatOptions;

/** Keep the actual Spring AI provider, options, prompt mapper and ChatClient; replace only model I/O. */
final class SkillDeliveryProvider extends SpringAiModelResolver implements ChatModel {
    final List<Prompt> requests = new CopyOnWriteArrayList<>();
    final Queue<Supplier<String>> replies = new ConcurrentLinkedQueue<>();

    SkillDeliveryProvider(AIProviderConfig config) {
        super(config);
    }

    @Override
    public ChatModel resolveChatModel(String providerName, AIGenerationRequest request) {
        return this;
    }

    @Override
    public OpenAiChatOptions getOptions() {
        // ChatClient merges options into the model's defaults. Generic defaults lose tool callbacks.
        return OpenAiChatOptions.builder().build();
    }

    @Override
    public ChatResponse call(Prompt prompt) {
        requests.add(prompt);
        var reply = replies.remove().get();
        return new ChatResponse(List.of(new Generation(new AssistantMessage(reply))));
    }

    @Override
    public EmbeddingModel resolveEmbeddingModel(String providerName, AIEmbeddingRequest request) {
        throw new AssertionError("Read-only fixture D must not request embeddings");
    }
}
