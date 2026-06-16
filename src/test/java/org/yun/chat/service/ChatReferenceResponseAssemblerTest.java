package org.yun.chat.service;

import org.yun.chat.dto.ChatMessageResponse;
import org.yun.chat.dto.RagReferenceResponse;
import org.yun.chat.entity.ChatMessage;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class ChatReferenceResponseAssemblerTest {

    @Test
    void convertsRagReferenceWithoutImages() {
        ChatReferenceResponseAssembler assembler = new ChatReferenceResponseAssembler();

        ChatMessage.RagReference reference = ChatMessage.RagReference.builder()
                .documentTitle("架构说明.pdf")
                .chunkContent("这是一段文档内容")
                .similarityScore(0.95)
                .build();
        ChatMessage message = new ChatMessage();
        message.setMessageId("assistant-1");
        message.setRagReferences(List.of(reference));

        ChatMessageResponse response = assembler.toMessageResponse(message);

        assertNotNull(response.getRagReferences());
        assertEquals(1, response.getRagReferences().size());
        assertEquals("架构说明.pdf", response.getRagReferences().get(0).getDocumentTitle());
        assertEquals("这是一段文档内容", response.getRagReferences().get(0).getChunkContent());
    }

    @Test
    void convertsStandaloneReferences() {
        ChatReferenceResponseAssembler assembler = new ChatReferenceResponseAssembler();

        ChatMessage.RagReference reference = ChatMessage.RagReference.builder()
                .documentTitle("运维手册.md")
                .chunkId("chunk-1")
                .similarityScore(0.88)
                .rerankScore(0.92)
                .retrievalSource("rerank")
                .build();

        List<RagReferenceResponse> responses = assembler.toReferenceResponses(List.of(reference));

        assertEquals(1, responses.size());
        assertEquals("运维手册.md", responses.get(0).getDocumentTitle());
        assertEquals("chunk-1", responses.get(0).getChunkId());
        assertEquals(0.92, responses.get(0).getRerankScore());
    }
}
