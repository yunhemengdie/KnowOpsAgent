package org.yun.chat.service;

import org.yun.chat.entity.ChatMessage;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Consumer;

@Component
public class ChatReferenceCollector {

    private final ThreadLocal<String> currentAssistantMessageId = new InheritableThreadLocal<>();
    private final ConcurrentMap<String, Map<String, ChatMessage.RagReference>> references = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, Consumer<List<ChatMessage.RagReference>>> callbacks = new ConcurrentHashMap<>();

    public void start(String assistantMessageId) {
        currentAssistantMessageId.set(assistantMessageId);
        references.put(assistantMessageId, Collections.synchronizedMap(new LinkedHashMap<>()));
    }

    public void onReference(String assistantMessageId, Consumer<List<ChatMessage.RagReference>> callback) {
        if (assistantMessageId != null && callback != null) {
            callbacks.put(assistantMessageId, callback);
        }
    }

    public void collect(List<ChatMessage.RagReference> ragReferences) {
        String assistantMessageId = currentAssistantMessageId.get();
        if (assistantMessageId == null || ragReferences == null || ragReferences.isEmpty()) {
            return;
        }

        collect(assistantMessageId, ragReferences);
    }

    public void collect(String assistantMessageId, List<ChatMessage.RagReference> ragReferences) {
        if (assistantMessageId == null || ragReferences == null || ragReferences.isEmpty()) {
            return;
        }

        Map<String, ChatMessage.RagReference> collected =
                references.computeIfAbsent(assistantMessageId, ignored -> Collections.synchronizedMap(new LinkedHashMap<>()));
        synchronized (collected) {
            for (ChatMessage.RagReference reference : ragReferences) {
                String key = referenceKey(reference);
                ChatMessage.RagReference existing = collected.get(key);
                if (existing == null || score(reference) > score(existing)) {
                    collected.put(key, reference);
                }
            }
        }
        Consumer<List<ChatMessage.RagReference>> callback = callbacks.get(assistantMessageId);
        if (callback != null) {
            callback.accept(new ArrayList<>(ragReferences));
        }
    }

    public List<ChatMessage.RagReference> finish(String assistantMessageId) {
        currentAssistantMessageId.remove();
        callbacks.remove(assistantMessageId);
        Map<String, ChatMessage.RagReference> collected = references.remove(assistantMessageId);
        if (collected == null || collected.isEmpty()) {
            return List.of();
        }
        synchronized (collected) {
            return new ArrayList<>(collected.values());
        }
    }

    public void clear(String assistantMessageId) {
        currentAssistantMessageId.remove();
        if (assistantMessageId != null) {
            callbacks.remove(assistantMessageId);
            references.remove(assistantMessageId);
        }
    }

    private String referenceKey(ChatMessage.RagReference reference) {
        String source = reference.getSource() == null ? "" : reference.getSource();
        String chunkId = reference.getChunkId() == null ? "" : reference.getChunkId();
        if (source.isBlank() && chunkId.isBlank()) {
            return String.valueOf(System.identityHashCode(reference));
        }
        return source + "|" + chunkId;
    }

    private double score(ChatMessage.RagReference reference) {
        if (reference.getRerankScore() != null) {
            return reference.getRerankScore();
        }
        if (reference.getSimilarityScore() != null) {
            return reference.getSimilarityScore();
        }
        return 0.0;
    }
}
