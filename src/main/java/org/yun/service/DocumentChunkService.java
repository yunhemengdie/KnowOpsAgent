package org.yun.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.yun.constant.MetadataKeys;
import org.yun.config.DocumentChunkConfig;
import org.yun.dto.DocumentChunk;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 文档分片服务
 * 负责将长文档切分为多个有语义完整性的小片段
 */
@Service
public class DocumentChunkService {

    private static final Logger logger = LoggerFactory.getLogger(DocumentChunkService.class);
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final String LINE_SEPARATOR = "\n";
    private static final String[] HEADER_KEYS = {
            MetadataKeys.TITLE,
            MetadataKeys.SUBTITLE,
            MetadataKeys.SUBSUBTITLE,
            "subsubsubtitle",
            "subsubsubsubtitle",
            "subsubsubsubsubtitle"
    };

    private final DocumentChunkConfig chunkConfig;

    public DocumentChunkService(DocumentChunkConfig chunkConfig) {
        this.chunkConfig = chunkConfig;
    }

    /**
     * 智能分片文档
     * 优先按照标题、段落边界进行分割，保持语义完整性
     * 
     * @param content 文档内容
     * @param filePath 文件路径（用于日志）
     * @return 文档分片列表
     */
    public List<DocumentChunk> chunkDocument(String content, String filePath) {
        if (content == null || content.trim().isEmpty()) {
            logger.warn("文档内容为空: {}", filePath);
            return new ArrayList<>();
        }

        List<DocumentChunk> chunks = new ArrayList<>();
        List<Section> sections = splitByMarkdownHeaders(content);
        for (Section section : packSections(sections)) {
            appendSectionChunks(chunks, section);
        }

        int totalChunks = chunks.size();
        for (int i = 0; i < chunks.size(); i++) {
            DocumentChunk chunk = chunks.get(i);
            chunk.setChunkIndex(i);
            chunk.getMetadata().put(MetadataKeys.CHUNK_INDEX, i);
            chunk.getMetadata().put(MetadataKeys.TOTAL_CHUNKS, totalChunks);
        }

        logger.info("文档分片完成: {} -> {} 个分片", filePath, chunks.size());
        return chunks;
    }

    public String metadataToJson(DocumentChunk chunk) {
        try {
            return OBJECT_MAPPER.writeValueAsString(chunk.getMetadata());
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("分片 metadata 序列化失败", e);
        }
    }

    private List<Section> splitByMarkdownHeaders(String content) {
        List<Section> sections = new ArrayList<>();
        List<String> currentLines = new ArrayList<>();
        Map<String, Object> currentMetadata = new HashMap<>();
        Header[] headerStack = new Header[6];
        int sectionStart = 0;
        int offset = 0;
        boolean inCodeBlock = false;
        String openingFence = "";

        String normalized = content.replace("\r\n", "\n").replace('\r', '\n');
        String[] lines = normalized.split("\n", -1);
        for (String line : lines) {
            String strippedLine = line.trim();
            String lineWithNewline = line + "\n";

            if (!inCodeBlock && (strippedLine.startsWith("```") || strippedLine.startsWith("~~~"))) {
                inCodeBlock = true;
                openingFence = strippedLine.substring(0, 3);
                currentLines.add(line);
                offset += lineWithNewline.length();
                continue;
            }
            if (inCodeBlock) {
                currentLines.add(line);
                if (strippedLine.startsWith(openingFence)) {
                    inCodeBlock = false;
                    openingFence = "";
                }
                offset += lineWithNewline.length();
                continue;
            }

            int headerLevel = parseHeaderLevel(strippedLine);
            if (headerLevel > 0) {
                if (!currentLines.isEmpty()) {
                    sections.add(new Section(String.join("\n", currentLines).trim(), sectionStart, currentMetadata));
                    currentLines.clear();
                }

                String headerText = strippedLine.substring(headerLevel).trim();
                headerStack[headerLevel - 1] = new Header(headerLevel, headerText);
                for (int i = headerLevel; i < headerStack.length; i++) {
                    headerStack[i] = null;
                }
                currentMetadata = buildHeaderMetadata(headerStack, headerLevel);
                sectionStart = offset;
            } else if (currentLines.isEmpty() && strippedLine.isEmpty()) {
                offset += lineWithNewline.length();
                continue;
            }

            currentLines.add(line);
            offset += lineWithNewline.length();
        }

        if (!currentLines.isEmpty()) {
            sections.add(new Section(String.join("\n", currentLines).trim(), sectionStart, currentMetadata));
        }

        if (sections.isEmpty()) {
            sections.add(new Section(content.trim(), 0, new HashMap<>()));
        }
        return sections;
    }

    private List<Section> packSections(List<Section> sections) {
        List<Section> packed = new ArrayList<>();
        List<Section> current = new ArrayList<>();
        int maxSize = Math.max(chunkConfig.getMaxSize(), 1);
        for (Section section : sections) {
            if (section.content() == null || section.content().isBlank()) {
                continue;
            }

            if (current.isEmpty()) {
                current.add(section);
                continue;
            }

            Section candidate = mergeSections(current, section);
            if (candidate.content().length() <= maxSize || containsOnlyHeadings(candidate.content())) {
                current.add(section);
                continue;
            }

            flushPackedSections(packed, current);
            current.add(section);
        }

        flushPackedSections(packed, current);
        return packed;
    }

    private void flushPackedSections(List<Section> packed, List<Section> current) {
        if (current.isEmpty()) {
            return;
        }
        Section merged = mergeSections(current, null);
        if (!containsOnlyHeadings(merged.content())) {
            packed.add(merged);
        } else if (!packed.isEmpty()) {
            Section previous = packed.remove(packed.size() - 1);
            packed.add(mergeTwoSections(previous, merged));
        }
        current.clear();
    }

    private Section mergeSections(List<Section> sections, Section extra) {
        List<Section> all = new ArrayList<>(sections);
        if (extra != null) {
            all.add(extra);
        }
        if (all.isEmpty()) {
            return new Section("", 0, new HashMap<>());
        }

        StringBuilder content = new StringBuilder();
        int startIndex = all.get(0).startIndex();
        List<Map<String, Object>> metadataList = new ArrayList<>();
        for (Section section : all) {
            if (!content.isEmpty()) {
                content.append(LINE_SEPARATOR).append(LINE_SEPARATOR);
            }
            content.append(section.content());
            metadataList.add(section.metadata());
        }
        return new Section(content.toString(), startIndex, commonMetadata(metadataList));
    }

    private Section mergeTwoSections(Section first, Section second) {
        String content = first.content() + LINE_SEPARATOR + LINE_SEPARATOR + second.content();
        return new Section(content, first.startIndex(), commonMetadata(List.of(first.metadata(), second.metadata())));
    }

    private Map<String, Object> commonMetadata(List<Map<String, Object>> metadataList) {
        Map<String, Object> metadata = new HashMap<>();
        if (metadataList == null || metadataList.isEmpty()) {
            return metadata;
        }
        for (int i = 0; i < HEADER_KEYS.length; i++) {
            Object expected = metadataList.get(0).get(HEADER_KEYS[i]);
            if (expected == null || expected.toString().isBlank()) {
                break;
            }
            boolean allMatch = true;
            for (Map<String, Object> sectionMetadata : metadataList) {
                Object value = sectionMetadata.get(HEADER_KEYS[i]);
                if (!expected.equals(value)) {
                    allMatch = false;
                    break;
                }
            }
            if (!allMatch) {
                break;
            }
            metadata.put(HEADER_KEYS[i], expected);
            metadata.put(MetadataKeys.HEADER_LEVEL, i + 1);
        }
        return metadata;
    }

    private boolean containsOnlyHeadings(String content) {
        if (content == null || content.isBlank()) {
            return true;
        }
        String normalized = content.replace("\r\n", "\n").replace('\r', '\n');
        for (String line : normalized.split("\n")) {
            String stripped = line.trim();
            if (stripped.isEmpty()) {
                continue;
            }
            if (parseHeaderLevel(stripped) == 0) {
                return false;
            }
        }
        return true;
    }

    private int parseHeaderLevel(String strippedLine) {
        if (!strippedLine.startsWith("#")) {
            return 0;
        }
        int level = 0;
        while (level < strippedLine.length() && strippedLine.charAt(level) == '#') {
            level++;
        }
        if (level < 1 || level > 6) {
            return 0;
        }
        if (strippedLine.length() == level || strippedLine.charAt(level) == ' ') {
            return level;
        }
        return 0;
    }

    private Map<String, Object> buildHeaderMetadata(Header[] headerStack, int headerLevel) {
        Map<String, Object> metadata = new HashMap<>();
        for (int i = 0; i < headerStack.length; i++) {
            Header header = headerStack[i];
            if (header != null) {
                metadata.put(HEADER_KEYS[i], header.text());
            }
        }
        metadata.put(MetadataKeys.HEADER_LEVEL, headerLevel);
        return metadata;
    }

    private void appendSectionChunks(List<DocumentChunk> chunks, Section section) {
        String content = section.content();
        if (content == null || content.isBlank()) {
            return;
        }
        if (content.length() <= chunkConfig.getMaxSize()) {
            chunks.add(createChunk(addHeadingContext(content, buildHeadingPrefix(section.metadata())),
                    section.startIndex(), section.startIndex() + content.length(),
                    0, null, section.metadata()));
            return;
        }

        String parentChunkId = UUID.randomUUID().toString();
        chunks.add(createChunk(content, section.startIndex(), section.startIndex() + content.length(),
                1, parentChunkId, section.metadata()));

        int maxSize = Math.max(chunkConfig.getMaxSize(), 1);
        int overlap = Math.max(Math.min(chunkConfig.getOverlap(), maxSize - 1), 0);

        for (TextSpan child : splitLongSection(content, section.metadata(), maxSize, overlap)) {
            chunks.add(createChunk(child.text(), section.startIndex() + child.start(), section.startIndex() + child.end(),
                    0, parentChunkId, section.metadata()));
        }
    }

    private List<TextSpan> splitLongSection(String content, Map<String, Object> metadata, int maxSize, int overlap) {
        String headingPrefix = buildHeadingPrefix(metadata);
        int bodyLimit = bodyLimit(maxSize, headingPrefix);
        List<TextSpan> blocks = splitIntoSemanticBlocks(content);
        List<TextSpan> normalizedBlocks = new ArrayList<>();
        for (TextSpan block : blocks) {
            if (block.length() <= bodyLimit) {
                normalizedBlocks.add(block);
            } else {
                normalizedBlocks.addAll(splitOversizedBlock(block, bodyLimit));
            }
        }

        List<TextSpan> chunks = new ArrayList<>();
        List<TextSpan> current = new ArrayList<>();
        for (TextSpan block : normalizedBlocks) {
            if (block.text().isBlank()) {
                continue;
            }

            if (current.isEmpty()) {
                current.add(block);
                continue;
            }

            if (joinedLength(current) + LINE_SEPARATOR.length() + block.length() <= bodyLimit) {
                current.add(block);
                continue;
            }

            if (spansContainOnlyHeadings(current)) {
                current.add(block);
                continue;
            }

            TextSpan childSpan = toChildSpan(current, headingPrefix);
            if (!containsOnlyHeadings(childSpan.text())) {
                chunks.add(childSpan);
            }
            current = trailingOverlap(current, overlap);
            if (!current.isEmpty()
                    && joinedLength(current) + LINE_SEPARATOR.length() + block.length() > bodyLimit) {
                current.clear();
            }
            current.add(block);
        }

        if (!current.isEmpty()) {
            TextSpan childSpan = toChildSpan(current, headingPrefix);
            if (!containsOnlyHeadings(childSpan.text())) {
                chunks.add(childSpan);
            } else if (!chunks.isEmpty()) {
                TextSpan previous = chunks.remove(chunks.size() - 1);
                chunks.add(new TextSpan(previous.text() + LINE_SEPARATOR + LINE_SEPARATOR + childSpan.text(),
                        previous.start(), childSpan.end()));
            }
        }
        return chunks;
    }

    private boolean spansContainOnlyHeadings(List<TextSpan> spans) {
        if (spans == null || spans.isEmpty()) {
            return true;
        }
        return containsOnlyHeadings(joinSpans(spans));
    }

    private int bodyLimit(int maxSize, String headingPrefix) {
        if (headingPrefix.isBlank()) {
            return maxSize;
        }
        int prefixLength = headingPrefix.length() + LINE_SEPARATOR.length();
        int adjusted = maxSize - prefixLength;
        if (adjusted > 0) {
            return adjusted;
        }
        return maxSize;
    }

    private String buildHeadingPrefix(Map<String, Object> metadata) {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < HEADER_KEYS.length; i++) {
            Object value = metadata.get(HEADER_KEYS[i]);
            if (value == null || value.toString().isBlank()) {
                continue;
            }
            if (!builder.isEmpty()) {
                builder.append(LINE_SEPARATOR);
            }
            builder.append("#".repeat(i + 1)).append(' ').append(value.toString().trim());
        }
        return builder.toString();
    }

    private List<TextSpan> splitIntoSemanticBlocks(String content) {
        List<LineSpan> lines = splitLines(content);
        List<TextSpan> blocks = new ArrayList<>();
        int index = 0;
        while (index < lines.size()) {
            LineSpan line = lines.get(index);
            String stripped = line.text().trim();

            if (stripped.isEmpty()) {
                index++;
                continue;
            }

            if (isFenceStart(stripped)) {
                int start = index;
                String openingFence = stripped.substring(0, 3);
                index++;
                while (index < lines.size()) {
                    String candidate = lines.get(index).text().trim();
                    index++;
                    if (candidate.startsWith(openingFence)) {
                        break;
                    }
                }
                blocks.add(joinLines(lines, start, index));
                continue;
            }

            if (parseHeaderLevel(stripped) > 0) {
                blocks.add(joinLines(lines, index, index + 1));
                index++;
                continue;
            }

            if (isTableLine(stripped)) {
                int start = index;
                index++;
                while (index < lines.size() && isTableLine(lines.get(index).text().trim())) {
                    index++;
                }
                blocks.add(joinLines(lines, start, index));
                continue;
            }

            if (isListLine(stripped)) {
                int start = index;
                index++;
                while (index < lines.size()) {
                    String candidate = lines.get(index).text();
                    String candidateStripped = candidate.trim();
                    if (candidateStripped.isEmpty()) {
                        break;
                    }
                    if (!isListLine(candidateStripped) && !isIndentedContinuation(candidate)) {
                        break;
                    }
                    index++;
                }
                blocks.add(joinLines(lines, start, index));
                continue;
            }

            int start = index;
            index++;
            while (index < lines.size()) {
                String candidate = lines.get(index).text();
                String candidateStripped = candidate.trim();
                if (candidateStripped.isEmpty()
                        || isFenceStart(candidateStripped)
                        || parseHeaderLevel(candidateStripped) > 0
                        || isTableLine(candidateStripped)
                        || isListLine(candidateStripped)) {
                    break;
                }
                index++;
            }
            blocks.add(joinLines(lines, start, index));
        }
        return blocks;
    }

    private List<TextSpan> splitOversizedBlock(TextSpan block, int limit) {
        List<TextSpan> lineChunks = splitByLines(block, limit);
        List<TextSpan> result = new ArrayList<>();
        for (TextSpan lineChunk : lineChunks) {
            if (lineChunk.length() <= limit) {
                result.add(lineChunk);
            } else {
                result.addAll(splitBySentences(lineChunk, limit));
            }
        }
        return result;
    }

    private List<TextSpan> splitByLines(TextSpan block, int limit) {
        List<LineSpan> lines = splitLines(block.text(), block.start());
        List<TextSpan> result = new ArrayList<>();
        List<LineSpan> current = new ArrayList<>();
        for (LineSpan line : lines) {
            String text = line.text();
            if (text.isBlank()) {
                continue;
            }
            if (text.length() > limit) {
                if (!current.isEmpty()) {
                    result.add(joinLineSpans(current));
                    current.clear();
                }
                result.add(new TextSpan(text.trim(), line.start(), line.end()));
                continue;
            }
            if (!current.isEmpty() && joinedLineLength(current) + LINE_SEPARATOR.length() + text.trim().length() > limit) {
                result.add(joinLineSpans(current));
                current.clear();
            }
            current.add(line);
        }
        if (!current.isEmpty()) {
            result.add(joinLineSpans(current));
        }
        return result;
    }

    private List<TextSpan> splitBySentences(TextSpan block, int limit) {
        List<TextSpan> sentences = new ArrayList<>();
        int sentenceStart = 0;
        for (int i = 0; i < block.text().length(); i++) {
            char ch = block.text().charAt(i);
            if (isSentenceBoundary(ch)) {
                appendSentence(sentences, block, sentenceStart, i + 1);
                sentenceStart = i + 1;
            }
        }
        appendSentence(sentences, block, sentenceStart, block.text().length());

        List<TextSpan> result = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        int currentStart = -1;
        int currentEnd = -1;
        for (TextSpan sentence : sentences) {
            if (sentence.length() > limit) {
                if (!current.isEmpty()) {
                    result.add(new TextSpan(current.toString().trim(), currentStart, currentEnd));
                    current.setLength(0);
                    currentStart = -1;
                    currentEnd = -1;
                }
                result.addAll(splitByCharacters(sentence, limit));
                continue;
            }

            int separatorLength = current.isEmpty() ? 0 : 1;
            if (!current.isEmpty() && current.length() + separatorLength + sentence.length() > limit) {
                result.add(new TextSpan(current.toString().trim(), currentStart, currentEnd));
                current.setLength(0);
                currentStart = -1;
                currentEnd = -1;
            }
            if (current.isEmpty()) {
                currentStart = sentence.start();
            } else {
                current.append(' ');
            }
            current.append(sentence.text());
            currentEnd = sentence.end();
        }

        if (!current.isEmpty()) {
            result.add(new TextSpan(current.toString().trim(), currentStart, currentEnd));
        }
        return result;
    }

    private void appendSentence(List<TextSpan> sentences, TextSpan block, int start, int end) {
        if (start >= end) {
            return;
        }
        String text = block.text().substring(start, end).trim();
        if (!text.isBlank()) {
            sentences.add(new TextSpan(text, block.start() + start, block.start() + end));
        }
    }

    private List<TextSpan> splitByCharacters(TextSpan block, int limit) {
        List<TextSpan> result = new ArrayList<>();
        int start = 0;
        while (start < block.text().length()) {
            int end = Math.min(start + limit, block.text().length());
            String text = block.text().substring(start, end).trim();
            if (!text.isBlank()) {
                result.add(new TextSpan(text, block.start() + start, block.start() + end));
            }
            start = end;
        }
        return result;
    }

    private TextSpan toChildSpan(List<TextSpan> spans, String headingPrefix) {
        int start = spans.stream().map(TextSpan::start).min(Comparator.naturalOrder()).orElse(0);
        int end = spans.stream().map(TextSpan::end).max(Comparator.naturalOrder()).orElse(start);
        String body = joinSpans(spans);
        String text = addHeadingContext(body, headingPrefix);
        return new TextSpan(text, start, end);
    }

    private String addHeadingContext(String body, String headingPrefix) {
        if (headingPrefix.isBlank() || body.startsWith(headingPrefix)) {
            return body;
        }
        String[] headingLines = headingPrefix.split(LINE_SEPARATOR);
        for (int suffixSize = headingLines.length; suffixSize > 0; suffixSize--) {
            String suffix = joinArray(headingLines, headingLines.length - suffixSize, headingLines.length);
            if (body.startsWith(suffix)) {
                String missingPrefix = joinArray(headingLines, 0, headingLines.length - suffixSize);
                return missingPrefix.isBlank() ? body : missingPrefix + LINE_SEPARATOR + body;
            }
        }
        return headingPrefix + LINE_SEPARATOR + body;
    }

    private String joinArray(String[] values, int startInclusive, int endExclusive) {
        StringBuilder builder = new StringBuilder();
        for (int i = startInclusive; i < endExclusive; i++) {
            if (!builder.isEmpty()) {
                builder.append(LINE_SEPARATOR);
            }
            builder.append(values[i]);
        }
        return builder.toString();
    }

    private List<TextSpan> trailingOverlap(List<TextSpan> spans, int overlap) {
        if (overlap <= 0 || spans.isEmpty()) {
            return new ArrayList<>();
        }
        List<TextSpan> tail = new ArrayList<>();
        int length = 0;
        for (int i = spans.size() - 1; i >= 0; i--) {
            TextSpan span = spans.get(i);
            int separatorLength = tail.isEmpty() ? 0 : LINE_SEPARATOR.length();
            if (!tail.isEmpty() && length + separatorLength + span.length() > overlap) {
                break;
            }
            tail.add(0, span);
            length += separatorLength + span.length();
        }
        return tail;
    }

    private List<LineSpan> splitLines(String text) {
        return splitLines(text, 0);
    }

    private List<LineSpan> splitLines(String text, int baseStart) {
        List<LineSpan> lines = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                String line = text.substring(start, i);
                lines.add(new LineSpan(line, baseStart + start, baseStart + i));
                start = i + 1;
            }
        }
        if (start <= text.length()) {
            String line = text.substring(start);
            if (!line.isEmpty() || text.isEmpty()) {
                lines.add(new LineSpan(line, baseStart + start, baseStart + text.length()));
            }
        }
        return lines;
    }

    private TextSpan joinLines(List<LineSpan> lines, int startInclusive, int endExclusive) {
        return joinLineSpans(lines.subList(startInclusive, endExclusive));
    }

    private TextSpan joinLineSpans(List<LineSpan> lines) {
        int start = lines.stream().map(LineSpan::start).min(Comparator.naturalOrder()).orElse(0);
        int end = lines.stream().map(LineSpan::end).max(Comparator.naturalOrder()).orElse(start);
        String text = lines.stream()
                .map(LineSpan::text)
                .filter(line -> !line.trim().isEmpty())
                .reduce((left, right) -> left + LINE_SEPARATOR + right)
                .orElse("")
                .trim();
        return new TextSpan(text, start, end);
    }

    private int joinedLineLength(List<LineSpan> lines) {
        return lines.stream()
                .map(LineSpan::text)
                .filter(line -> !line.trim().isEmpty())
                .mapToInt(line -> line.trim().length())
                .sum() + Math.max(lines.size() - 1, 0) * LINE_SEPARATOR.length();
    }

    private String joinSpans(List<TextSpan> spans) {
        return spans.stream()
                .map(TextSpan::text)
                .filter(text -> !text.isBlank())
                .reduce((left, right) -> left + LINE_SEPARATOR + right)
                .orElse("")
                .trim();
    }

    private int joinedLength(List<TextSpan> spans) {
        return spans.stream().mapToInt(TextSpan::length).sum()
                + Math.max(spans.size() - 1, 0) * LINE_SEPARATOR.length();
    }

    private boolean isFenceStart(String strippedLine) {
        return strippedLine.startsWith("```") || strippedLine.startsWith("~~~");
    }

    private boolean isTableLine(String strippedLine) {
        return strippedLine.startsWith("|") && strippedLine.endsWith("|") && strippedLine.indexOf('|', 1) > 0;
    }

    private boolean isListLine(String strippedLine) {
        return strippedLine.matches("^(?:[-*+]\\s+|\\d+[.)、]\\s*|[（(]?\\d+[）)]\\s*|步骤\\s*\\d+[:：.、]?\\s*|第[一二三四五六七八九十百千万]+步[:：.、]?\\s*).*");
    }

    private boolean isIndentedContinuation(String line) {
        return line.startsWith("  ") || line.startsWith("\t");
    }

    private boolean isSentenceBoundary(char ch) {
        return ch == '。' || ch == '？' || ch == '！' || ch == '.' || ch == '?' || ch == '!' || ch == ';' || ch == '；';
    }

    private DocumentChunk createChunk(String content, int startIndex, int endIndex, int skipEmbedding,
                                      String chunkIdOrParentId, Map<String, Object> sourceMetadata) {
        DocumentChunk chunk = new DocumentChunk(content, startIndex, endIndex, 0);
        Map<String, Object> metadata = new HashMap<>(sourceMetadata);
        String chunkId = skipEmbedding == 1 ? chunkIdOrParentId : UUID.randomUUID().toString();
        chunk.setChunkId(chunkId);
        chunk.setParentChunkId(skipEmbedding == 0 ? chunkIdOrParentId : null);
        chunk.setSkipEmbedding(skipEmbedding);
        chunk.setMetadata(metadata);
        chunk.setTitle((String) metadata.get(MetadataKeys.TITLE));
        metadata.put(MetadataKeys.CHUNK_ID, chunkId);
        metadata.put(MetadataKeys.SKIP_EMBEDDING, skipEmbedding);
        if (chunk.getParentChunkId() != null) {
            metadata.put(MetadataKeys.PARENT_CHUNK_ID, chunk.getParentChunkId());
        }
        return chunk;
    }

    private record Header(int level, String text) {
    }

    private record Section(String content, int startIndex, Map<String, Object> metadata) {
        private Section {
            metadata = new HashMap<>(metadata);
        }
    }

    private record TextSpan(String text, int start, int end) {
        private int length() {
            return text == null ? 0 : text.length();
        }
    }

    private record LineSpan(String text, int start, int end) {
    }
}
