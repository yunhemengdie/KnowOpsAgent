package org.yun.client;

import io.milvus.common.clientenum.FunctionType;
import io.milvus.v2.client.ConnectConfig;
import io.milvus.v2.client.MilvusClientV2;
import io.milvus.v2.common.DataType;
import io.milvus.v2.common.IndexParam;
import io.milvus.v2.service.collection.request.AddFieldReq;
import io.milvus.v2.service.collection.request.CreateCollectionReq;
import io.milvus.v2.service.collection.request.DescribeCollectionReq;
import io.milvus.v2.service.collection.request.HasCollectionReq;
import io.milvus.v2.service.collection.request.LoadCollectionReq;
import io.milvus.v2.service.collection.response.DescribeCollectionResp;
import io.milvus.v2.service.index.request.CreateIndexReq;
import org.yun.config.MilvusProperties;
import org.yun.constant.MilvusConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Milvus 客户端工厂类
 * 负责创建和初始化 Milvus 客户端连接
 */
@Component
public class MilvusClientFactory {

    private static final Logger logger = LoggerFactory.getLogger(MilvusClientFactory.class);

    @Autowired
    private MilvusProperties milvusProperties;

    private volatile boolean bizCollectionReady = false;

    /**
     * 创建并初始化 Milvus 客户端
     * 
     * 简化版本：直接连接并创建 collection
     * 
     * @return MilvusClientV2 实例
     * @throws RuntimeException 如果连接或初始化失败
     */
    public MilvusClientV2 createClient() {
        MilvusClientV2 client = null;

        try {
            // 1. 连接到 Milvus
            logger.info("正在连接到 Milvus: {}:{}", milvusProperties.getHost(), milvusProperties.getPort());
            client = connectToMilvus();
            logger.info("成功连接到 Milvus");

            // 2. 检查并创建 biz collection（如果不存在）
            ensureBizCollectionReady(client);

            return client;

        } catch (Exception e) {
            logger.error("创建 Milvus 客户端失败", e);
            if (client != null) {
                client.close();
            }
            throw new RuntimeException("创建 Milvus 客户端失败: " + e.getMessage(), e);
        }
    }

    /**
     * 连接到 Milvus
     */
    private MilvusClientV2 connectToMilvus() {
        String uri = String.format("http://%s:%d", milvusProperties.getHost(), milvusProperties.getPort());
        ConnectConfig.ConnectConfigBuilder builder = ConnectConfig.builder()
                .uri(uri)
                .dbName(milvusProperties.getDatabase())
                .connectTimeoutMs(milvusProperties.getTimeout());

        // 如果配置了用户名和密码
        if (milvusProperties.getUsername() != null && !milvusProperties.getUsername().isEmpty()) {
            builder.username(milvusProperties.getUsername())
                    .password(milvusProperties.getPassword());
        }

        return new MilvusClientV2(builder.build());
    }

    /**
     * 确保业务 collection 存在、schema 可用并已加载。
     */
    public synchronized void ensureBizCollectionReady(MilvusClientV2 client) {
        if (bizCollectionReady) {
            return;
        }

        if (!collectionExists(client, MilvusConstants.MILVUS_COLLECTION_NAME)) {
            logger.info("collection '{}' 不存在，正在创建...", MilvusConstants.MILVUS_COLLECTION_NAME);
            createBizCollection(client);
            logger.info("成功创建 collection '{}'", MilvusConstants.MILVUS_COLLECTION_NAME);

            createIndexes(client);
            logger.info("成功创建索引");
        } else {
            logger.debug("collection '{}' 已存在", MilvusConstants.MILVUS_COLLECTION_NAME);
            validateCollectionSchema(client);
        }

        loadCollection(client);
        bizCollectionReady = true;
    }

    /**
     * 标记 collection 状态需要重新检查。
     */
    public synchronized void invalidateBizCollectionReady() {
        bizCollectionReady = false;
    }

    /**
     * 检查 collection 是否存在
     */
    private boolean collectionExists(MilvusClientV2 client, String collectionName) {
        return client.hasCollection(HasCollectionReq.builder()
                .collectionName(collectionName)
                .build());
    }

    /**
     * 创建 biz collection
     */
    private void createBizCollection(MilvusClientV2 client) {
        CreateCollectionReq.CollectionSchema schema = CreateCollectionReq.CollectionSchema.builder()
                .enableDynamicField(false)
                .build();

        schema.addField(AddFieldReq.builder()
                .fieldName(MilvusConstants.ID_FIELD)
                .dataType(DataType.VarChar)
                .maxLength(MilvusConstants.ID_MAX_LENGTH)
                .isPrimaryKey(true)
                .autoID(false)
                .build());

        schema.addField(AddFieldReq.builder()
                .fieldName(MilvusConstants.CONTENT_FIELD)
                .dataType(DataType.VarChar)
                .maxLength(MilvusConstants.CONTENT_MAX_LENGTH)
                .enableAnalyzer(true)
                .enableMatch(true)
                .build());

        schema.addField(AddFieldReq.builder()
                .fieldName(MilvusConstants.DENSE_VECTOR_FIELD)
                .dataType(DataType.FloatVector)
                .dimension(MilvusConstants.VECTOR_DIM)
                .build());

        schema.addField(AddFieldReq.builder()
                .fieldName(MilvusConstants.SPARSE_VECTOR_FIELD)
                .dataType(DataType.SparseFloatVector)
                .build());

        schema.addField(AddFieldReq.builder()
                .fieldName(MilvusConstants.METADATA_FIELD)
                .dataType(DataType.JSON)
                .build());

        schema.addFunction(CreateCollectionReq.Function.builder()
                .name(MilvusConstants.BM25_FUNCTION_NAME)
                .functionType(FunctionType.BM25)
                .inputFieldNames(List.of(MilvusConstants.CONTENT_FIELD))
                .outputFieldNames(List.of(MilvusConstants.SPARSE_VECTOR_FIELD))
                .build());

        client.createCollection(CreateCollectionReq.builder()
                .collectionName(MilvusConstants.MILVUS_COLLECTION_NAME)
                .description("Business knowledge collection with dense vector and BM25 sparse vector")
                .collectionSchema(schema)
                .numShards(MilvusConstants.DEFAULT_SHARD_NUMBER)
                .build());
    }

    /**
     * 为 collection 创建索引
     */
    private void createIndexes(MilvusClientV2 client) {
        IndexParam denseIndex = IndexParam.builder()
                .fieldName(MilvusConstants.DENSE_VECTOR_FIELD)
                .indexName("idx_" + MilvusConstants.DENSE_VECTOR_FIELD)
                .indexType(IndexParam.IndexType.IVF_FLAT)
                .metricType(IndexParam.MetricType.L2)
                .extraParams(Map.of("nlist", 128))
                .build();

        IndexParam sparseIndex = IndexParam.builder()
                .fieldName(MilvusConstants.SPARSE_VECTOR_FIELD)
                .indexName("idx_" + MilvusConstants.SPARSE_VECTOR_FIELD)
                .indexType(IndexParam.IndexType.SPARSE_INVERTED_INDEX)
                .metricType(IndexParam.MetricType.BM25)
                .build();

        client.createIndex(CreateIndexReq.builder()
                .collectionName(MilvusConstants.MILVUS_COLLECTION_NAME)
                .indexParams(List.of(denseIndex, sparseIndex))
                .sync(true)
                .build());

        logger.info("成功为 dense vector 和 sparse vector 字段创建索引");
    }

    private void validateCollectionSchema(MilvusClientV2 client) {
        DescribeCollectionResp description = client.describeCollection(DescribeCollectionReq.builder()
                .collectionName(MilvusConstants.MILVUS_COLLECTION_NAME)
                .build());

        List<String> fieldNames = description.getFieldNames();
        if (fieldNames == null) {
            throw schemaMismatch("无法读取 collection 字段列表");
        }
        if (!fieldNames.containsAll(List.of(
                MilvusConstants.ID_FIELD,
                MilvusConstants.CONTENT_FIELD,
                MilvusConstants.DENSE_VECTOR_FIELD,
                MilvusConstants.SPARSE_VECTOR_FIELD,
                MilvusConstants.METADATA_FIELD))) {
            throw schemaMismatch("collection 缺少 hybrid search 所需字段，当前字段: " + fieldNames);
        }

        CreateCollectionReq.CollectionSchema schema = description.getCollectionSchema();
        if (schema == null) {
            throw schemaMismatch("无法读取 collection schema");
        }
        CreateCollectionReq.FieldSchema contentField = schema.getField(MilvusConstants.CONTENT_FIELD);
        if (contentField == null || !Boolean.TRUE.equals(contentField.getEnableAnalyzer())) {
            throw schemaMismatch("content 字段未启用 analyzer，无法使用 Milvus BM25");
        }

        boolean hasBm25Function = schema.getFunctionList() != null
                && schema.getFunctionList().stream().anyMatch(function ->
                MilvusConstants.BM25_FUNCTION_NAME.equals(function.getName())
                        && FunctionType.BM25.equals(function.getFunctionType())
                        && function.getOutputFieldNames().contains(MilvusConstants.SPARSE_VECTOR_FIELD));
        if (!hasBm25Function) {
            throw schemaMismatch("collection 缺少 content -> sparse_vector 的 BM25 function");
        }
    }

    private RuntimeException schemaMismatch(String reason) {
        return new IllegalStateException(reason + "。这是 Milvus schema 变更，不能原地升级。请先执行 DropCollection 工具或手动删除 collection '"
                + MilvusConstants.MILVUS_COLLECTION_NAME + "'，重启应用后重新执行 make upload。");
    }

    private void loadCollection(MilvusClientV2 client) {
        try {
            client.loadCollection(LoadCollectionReq.builder()
                    .collectionName(MilvusConstants.MILVUS_COLLECTION_NAME)
                    .sync(true)
                    .build());
            logger.info("collection '{}' 已加载", MilvusConstants.MILVUS_COLLECTION_NAME);
        } catch (Exception e) {
            logger.warn("加载 collection '{}' 时出现警告: {}", MilvusConstants.MILVUS_COLLECTION_NAME, e.getMessage());
        }
    }
}
