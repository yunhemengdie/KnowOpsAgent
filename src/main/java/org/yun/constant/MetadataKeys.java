package org.yun.constant;

public final class MetadataKeys {

    public static final String DOC_ID = "docId";
    public static final String CHUNK_ID = "chunkId";
    public static final String PARENT_CHUNK_ID = "parentChunkId";
    public static final String HEADER_LEVEL = "headerLevel";
    public static final String SKIP_EMBEDDING = "skipEmbedding";
    public static final String SOURCE = "_source";
    public static final String EXTENSION = "_extension";
    public static final String FILE_NAME = "_file_name";
    public static final String CHUNK_INDEX = "chunkIndex";
    public static final String TOTAL_CHUNKS = "totalChunks";
    public static final String TITLE = "title";
    public static final String SUBTITLE = "subtitle";
    public static final String SUBSUBTITLE = "subsubtitle";

    /** 知识库作用域：值为 "global"（全局共享）或 "session"（仅当前会话可见） */
    public static final String KB_SCOPE = "_kb_scope";
    /** 会话 ID，仅 _kb_scope=session 时有值，用于 Milvus 检索过滤 */
    public static final String SESSION_ID = "_session_id";

    private MetadataKeys() {
    }
}
