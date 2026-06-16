package org.yun.chat.service;

import org.yun.chat.dto.ChatMessageResponse;
import org.yun.chat.dto.RagReferenceResponse;
import org.yun.chat.entity.ChatMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class ChatReferenceResponseAssembler {

    private static final Logger logger = LoggerFactory.getLogger(ChatReferenceResponseAssembler.class);

    public ChatReferenceResponseAssembler() {
    }

    public List<ChatMessageResponse> toMessageResponses(List<ChatMessage> messages) {
        if (messages == null || messages.isEmpty()) {
            return List.of();
        }
        return messages.stream().map(this::toMessageResponse).toList();
    }

    public ChatMessageResponse toMessageResponse(ChatMessage message) {
        if (message == null) {
            return null;
        }
        ChatMessageResponse response = new ChatMessageResponse();
        response.setId(message.getId());
        response.setMessageId(message.getMessageId());
        response.setConversationId(message.getConversationId());
        response.setType(message.getType());
        response.setContent(message.getContent());
        response.setTransformContent(message.getTransformContent());
        response.setTokenCount(message.getTokenCount());
        response.setModelName(message.getModelName());
        response.setRagReferences(toReferenceResponses(message.getRagReferences()));
        response.setMetadata(message.getMetadata());
        response.setCreatedAt(message.getCreatedAt());
        response.setUpdatedAt(message.getUpdatedAt());
        return response;
    }

    public List<RagReferenceResponse> toReferenceResponses(List<ChatMessage.RagReference> references) {
        if (references == null || references.isEmpty()) {
            return List.of();
        }
        return references.stream().map(this::toReferenceResponse).toList();
    }

    public RagReferenceResponse toReferenceResponse(ChatMessage.RagReference reference) {
        if (reference == null) {
            return null;
        }
        return RagReferenceResponse.builder()
                .documentId(reference.getDocumentId())
                .documentTitle(reference.getDocumentTitle())
                .url(reference.getUrl())
                .source(reference.getSource())
                .chunkId(reference.getChunkId())
                .chunkContent(reference.getChunkContent())
                .similarityScore(reference.getSimilarityScore())
                .rerankScore(reference.getRerankScore())
                .retrievalSource(reference.getRetrievalSource())
                .metadata(reference.getMetadata())
                .build();
    }
}
