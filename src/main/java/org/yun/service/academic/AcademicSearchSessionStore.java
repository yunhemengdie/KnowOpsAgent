package org.yun.service.academic;

import org.springframework.stereotype.Component;
import org.yun.dto.AcademicSearchResultDto;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class AcademicSearchSessionStore {

    private static final String MISSING_STATE_MESSAGE = "请先搜索论文，我会保存最近一次搜索结果，然后你可以选择第 N 篇精读。";

    private final Map<String, List<AcademicSearchResultDto>> latestResults = new ConcurrentHashMap<>();

    public void save(String conversationId, List<AcademicSearchResultDto> results) {
        String key = normalizeConversationId(conversationId);
        if (key == null || results == null || results.isEmpty()) {
            return;
        }

        List<AcademicSearchResultDto> copies = new ArrayList<>(results.size());
        for (AcademicSearchResultDto result : results) {
            if (result == null) {
                continue;
            }
            copies.add(copyResult(result));
        }

        if (copies.isEmpty()) {
            return;
        }

        latestResults.put(key, List.copyOf(copies));
    }

    public List<AcademicSearchResultDto> get(String conversationId) {
        String key = normalizeConversationId(conversationId);
        if (key == null) {
            return List.of();
        }

        List<AcademicSearchResultDto> stored = latestResults.get(key);
        if (stored == null) {
            return List.of();
        }

        List<AcademicSearchResultDto> copies = new ArrayList<>(stored.size());
        for (AcademicSearchResultDto result : stored) {
            copies.add(copyResult(result));
        }

        return copies;
    }

    public AcademicSearchResultDto select(String conversationId, int oneBasedIndex) {
        List<AcademicSearchResultDto> results = get(conversationId);
        if (results.isEmpty()) {
            throw new IllegalStateException(MISSING_STATE_MESSAGE);
        }

        int size = results.size();
        if (oneBasedIndex < 1 || oneBasedIndex > size) {
            throw new IllegalArgumentException("最近一次搜索只有 " + size + " 篇，可选择 1-" + size + "。");
        }

        return results.get(oneBasedIndex - 1);
    }

    private String normalizeConversationId(String conversationId) {
        if (conversationId == null) {
            return null;
        }

        String trimmed = conversationId.trim();
        return trimmed.isBlank() ? null : trimmed;
    }

    private AcademicSearchResultDto copyResult(AcademicSearchResultDto source) {
        AcademicSearchResultDto copy = new AcademicSearchResultDto();
        copy.setSource(source.getSource());
        copy.setTitle(source.getTitle());
        copy.setUrl(source.getUrl());
        copy.setPdfUrl(source.getPdfUrl());
        copy.setSummary(source.getSummary());
        copy.setPublishedAt(source.getPublishedAt());
        copy.setUpdatedAt(source.getUpdatedAt());
        copy.setArxivId(source.getArxivId());
        copy.setAuthors(copyStringList(source.getAuthors()));
        copy.setCategories(copyStringList(source.getCategories()));
        copy.setDoi(source.getDoi());
        copy.setYear(source.getYear());
        copy.setVenue(source.getVenue());
        copy.setSourceId(source.getSourceId());
        copy.setCitationCount(source.getCitationCount());
        copy.setConcepts(copyStringList(source.getConcepts()));
        return copy;
    }

    private List<String> copyStringList(List<String> values) {
        if (values == null) {
            return null;
        }

        List<String> copies = new ArrayList<>(values.size());
        for (String value : values) {
            if (value != null) {
                copies.add(value);
            }
        }

        return List.copyOf(copies);
    }
}
