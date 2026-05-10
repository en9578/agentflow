# AgentFlow 记忆系统详细设计

> **模块**: `com.agentflow.memory` — 对话记忆、共享黑板、存储后端

---

## 1. 记忆系统架构

```
┌──────────────────────────────────────────────────────────────┐
│                       Memory System                           │
├──────────────────────────────────────────────────────────────┤
│                                                              │
│  ┌─────────────────────────┐  ┌──────────────────────────┐   │
│  │   ConversationMemory    │  │       Blackboard          │   │
│  │   (Per-Agent独立)       │  │   (跨Agent共享)           │   │
│  ├─────────────────────────┤  ├──────────────────────────┤   │
│  │ • 消息历史存储           │  │ • 全局消息发布/订阅       │   │
│  │ • 滑动窗口管理           │  │ • 键值存储 (KV Store)     │   │
│  │ • 摘要压缩               │  │ • 版本追踪                │   │
│  │ • Token计数/预算控制     │  │ • TTL过期                 │   │
│  │ • 消息重要性评分         │  │ • 访问控制 (Agent级)      │   │
│  │ • 长短期记忆分离         │  │ • 事件通知                │   │
│  └────────────┬────────────┘  └────────────┬─────────────┘   │
│               │                            │                  │
│               └────────────┬───────────────┘                  │
│                            │                                  │
│  ┌─────────────────────────▼──────────────────────────────┐   │
│  │                  Memory Store SPI                       │   │
│  ├──────────────┬──────────────┬──────────────┬───────────┤   │
│  │  InMemory    │    Redis     │   Database   │  Custom   │   │
│  │  (default)   │  (optional)  │  (optional)  │           │   │
│  └──────────────┴──────────────┴──────────────┴───────────┘   │
│                                                              │
└──────────────────────────────────────────────────────────────┘
```

---

## 2. Memory 核心接口

```java
package com.agentflow.memory;

public interface Memory {

    /** 保存对话记录 */
    void save(AgentContext context, Message input, AgentResponse output);

    /** 保存输入消息 */
    void saveInput(AgentContext context, Message input);

    /** 保存输出响应 */
    void saveOutput(AgentContext context, AgentResponse output);

    /** 获取全部历史 */
    List<Message> getHistory(AgentContext context);

    /** 获取最近N条消息 */
    List<Message> getRecentHistory(AgentContext context, int count);

    /** 获取特定时间范围内的消息 */
    List<Message> getHistoryByTimeRange(AgentContext context, 
                                         Instant from, Instant to);

    /** 搜索历史消息（关键词匹配） */
    List<Message> searchHistory(AgentContext context, String keyword);

    /** 获取Token总数估算 */
    long getEstimatedTokenCount(AgentContext context);

    /** 清空记忆 */
    void clear(AgentContext context);

    /** 压缩记忆（触发摘要生成） */
    void compress(AgentContext context);

    /** 获取记忆存储后端类型 */
    MemoryStoreType getStoreType();
}
```

---

## 3. ConversationMemory 实现

### 3.1 滑动窗口管理

```java
@Slf4j
public class ConversationMemory implements Memory {

    private final MemoryStore store;
    private final ConversationMemoryConfig config;

    public record ConversationMemoryConfig(

        /** 最大保留消息数（超出后触发压缩） */
        int maxMessages,

        /** 最大Token预算（超出后触发压缩） */  
        long maxTokenBudget,

        /** 滑动窗口大小（向LLM暴露的最近消息数） */
        int windowSize,

        /** 是否自动生成摘要压缩旧消息 */
        boolean autoCompress,

        /** 压缩阈值（消息数达到此值触发自动压缩） */
        int compressThreshold,

        /** 摘要保留的最大Token数 */
        int summaryMaxTokens,

        /** 系统提示词（始终保留在窗口最前） */
        String systemPrompt,

        /** 消息重要性评分阈值（高于此分数的消息永不压缩） */
        double importanceThreshold
    ) {
        public static ConversationMemoryConfig defaults() {
            return new ConversationMemoryConfig(
                100,        // maxMessages
                128_000,    // maxTokenBudget
                20,         // windowSize  
                true,       // autoCompress
                50,         // compressThreshold
                2048,       // summaryMaxTokens
                "",         // systemPrompt
                0.8         // importanceThreshold
            );
        }
    }

    @Override
    public void save(AgentContext context, Message input, AgentResponse output) {
        String sessionId = context.getSessionId();
        String agentId = context.getAgentId();

        // 保存输入
        if (input != null) {
            Message enrichedInput = input.withMetadata("agent_id", agentId);
            store.append(sessionId, agentId, enrichedInput);
        }

        // 保存输出
        if (output != null && output.getContent() != null) {
            Message outputMsg = Message.assistant(output.getContent(), 
                input != null ? input.getId() : null);
            store.append(sessionId, agentId, outputMsg);
        }

        // 检查是否需要自动压缩
        long messageCount = store.count(sessionId, agentId);
        if (config.autoCompress() && messageCount >= config.compressThreshold()) {
            log.info("Auto-compressing memory for {}/{}: {} messages", 
                sessionId, agentId, messageCount);
            compress(context);
        }
    }

    @Override
    public List<Message> getRecentHistory(AgentContext context, int count) {
        String sessionId = context.getSessionId();
        String agentId = context.getAgentId();

        List<Message> allMessages = store.getMessages(sessionId, agentId);
        int windowCount = Math.min(config.windowSize(), count);

        // 窗口管理逻辑：
        // 1. 如果消息总数 <= windowSize，全部返回
        if (allMessages.size() <= windowCount) {
            return buildContextualizedMessages(allMessages, context);
        }

        // 2. 超过窗口大小：返回System Prompt + 摘要 + 最近消息
        List<Message> result = new ArrayList<>();

        // 系统提示词
        if (!config.systemPrompt().isEmpty()) {
            result.add(Message.system(config.systemPrompt()));
        }

        // 压缩摘要（旧消息的压缩版本）
        Optional<Message> summary = store.getSummary(sessionId, agentId);
        summary.ifPresent(result::add);

        // 最近的滑动窗口消息
        List<Message> recent = allMessages.subList(
            allMessages.size() - windowCount, allMessages.size()
        );
        result.addAll(recent);

        return result;
    }
}
```

### 3.2 摘要压缩策略

```java
@Component
public class MemoryCompressor {

    private final ModelRouter modelRouter;

    /**
     * 将旧消息压缩为摘要
     * 
     * 压缩策略：
     * 1. 按重要性评分排序，高分消息保留原文
     * 2. 低分消息合并压缩为摘要
     * 3. 摘要嵌入到对话开头，节省Token
     */
    public String compress(List<Message> messages, CompressConfig config) {
        if (messages.isEmpty()) return "";

        // 1. 评分排序
        List<ScoredMessage> scored = messages.stream()
            .map(msg -> new ScoredMessage(msg, scoreImportance(msg)))
            .sorted((a, b) -> Double.compare(b.score, a.score))
            .toList();

        // 2. 分割：高重要性保留原文，低重要性压缩
        List<Message> toKeep = new ArrayList<>();
        List<Message> toCompress = new ArrayList<>();

        for (ScoredMessage sm : scored) {
            if (sm.score >= config.importanceThreshold()) {
                toKeep.add(sm.message);
            } else {
                toCompress.add(sm.message);
            }
        }

        // 3. 生成摘要
        if (toCompress.isEmpty()) {
            return toKeep.stream()
                .map(Message::getContent)
                .collect(Collectors.joining("\n"));
        }

        String summary = generateSummary(toCompress, config.maxSummaryTokens());
        return summary + "\n\n" + toKeep.stream()
            .map(Message::getContent)
            .collect(Collectors.joining("\n"));
    }

    private String generateSummary(List<Message> messages, int maxTokens) {
        StringBuilder prompt = new StringBuilder();
        prompt.append("Summarize the following conversation history concisely. ");
        prompt.append("Keep key decisions, facts, and action items. ");
        prompt.append("Limit to ").append(maxTokens).append(" tokens.\n\n");

        for (Message msg : messages) {
            prompt.append("[").append(msg.getRole()).append("]: ")
                  .append(msg.getContent()).append("\n");
        }

        ModelRequest request = ModelRequest.builder()
            .model("gpt-3.5-turbo")  // 用便宜的模型做摘要
            .messages(List.of(Message.user(prompt.toString())))
            .parameters(Map.of("max_tokens", maxTokens))
            .build();

        ModelResponse response = modelRouter.route(request);
        return "## Conversation Summary\n" + response.getContent();
    }

    /**
     * 消息重要性评分算法
     * 考虑因素：
     * - 消息长度（过短可能不重要）
     * - 是否包含关键决策词（decide, agree, final等）
     * - 是否包含事实信息（数字、日期、引用）
     * - 在对话中的位置（首尾消息通常更重要）
     * - 是否被其他消息引用
     */
    private double scoreImportance(Message message) {
        double score = 0.0;

        // 长度因子 (0-0.2)
        int length = message.getContent().length();
        if (length > 200) score += 0.2;
        else if (length > 50) score += 0.1;

        // 关键词因子 (0-0.3)
        String[] decisionKeywords = {
            "decide", "decision", "agree", "conclusion", "final",
            "important", "关键", "决定", "同意", "结论", "最终"
        };
        for (String kw : decisionKeywords) {
            if (message.getContent().toLowerCase().contains(kw)) {
                score += 0.15;
                break;
            }
        }

        // 事实信息因子 (0-0.2)
        if (message.getContent().matches(".*\\d{4}.*")) score += 0.1;  // 包含年份
        if (message.getContent().contains("\"")) score += 0.1;         // 包含引用

        // 工具调用结果通常很重要 (0-0.3)
        if (message.getRole() == Message.Role.TOOL) score += 0.3;

        // 上限1.0
        return Math.min(score, 1.0);
    }
}
```

### 3.3 Token预算管理

```java
@Component
public class TokenBudgetManager {

    private final TokenCounter tokenCounter;

    /**
     * 确保消息列表不超过Token预算
     * 策略：从最旧的消息开始截断
     */
    public List<Message> enforceBudget(List<Message> messages, long budget, 
                                        ConversationMemoryConfig config) {
        long currentTokens = tokenCounter.countTokens(messages);

        if (currentTokens <= budget) return messages;

        // 需要截断
        List<Message> result = new ArrayList<>();

        // 1. System prompt（必须保留）
        Optional<Message> systemMsg = messages.stream()
            .filter(m -> m.getRole() == Message.Role.SYSTEM)
            .findFirst();
        long sysTokens = systemMsg.map(tokenCounter::countTokens).orElse(0L);

        // 2. 如果有摘要（前一个压缩结果），保留
        Optional<Message> summaryMsg = messages.stream()
            .filter(m -> m.getMetadata().containsKey("summary"))
            .findFirst();
        long summaryTokens = summaryMsg.map(tokenCounter::countTokens).orElse(0L);

        long remainingBudget = budget - sysTokens - summaryTokens;

        // 3. 从最新消息开始保留，直到Token预算用完
        List<Message> otherMessages = messages.stream()
            .filter(m -> m.getRole() != Message.Role.SYSTEM && 
                        !m.getMetadata().containsKey("summary"))
            .collect(Collectors.toList());

        long consumed = 0;
        for (int i = otherMessages.size() - 1; i >= 0; i--) {
            Message msg = otherMessages.get(i);
            long msgTokens = tokenCounter.countTokens(msg);
            if (consumed + msgTokens <= remainingBudget) {
                result.add(0, msg);  // 保持顺序，插入到最前
                consumed += msgTokens;
            } else {
                break;  // 预算用尽，停止
            }
        }

        // 4. 按正确顺序组装：System → Summary → Recent
        List<Message> finalResult = new ArrayList<>();
        systemMsg.ifPresent(finalResult::add);
        summaryMsg.ifPresent(finalResult::add);
        finalResult.addAll(result);

        return finalResult;
    }
}

/** Token计数 */
@Component
public class TokenCounter {

    private final Map<String, Tokenizer> tokenizers;

    /**
     * 估算Token数量（快速估算，不精确）
     * 规则：英文 ~4 chars/token, 中文 ~1.5 chars/token
     */
    public long estimateTokens(String text) {
        if (text == null || text.isEmpty()) return 0;
        int chineseChars = countChineseChars(text);
        int otherChars = text.length() - chineseChars;
        return (long) Math.ceil(chineseChars / 1.5 + otherChars / 4.0);
    }

    public long countTokens(Message message) {
        return estimateTokens(message.getContent());
    }

    public long countTokens(List<Message> messages) {
        return messages.stream().mapToLong(this::countTokens).sum();
    }

    private int countChineseChars(String text) {
        int count = 0;
        for (char c : text.toCharArray()) {
            if (Character.UnicodeBlock.of(c) == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS) {
                count++;
            }
        }
        return count;
    }
}
```

---

## 4. Blackboard 共享黑板

### 4.1 Blackboard 接口

```java
package com.agentflow.memory.blackboard;

public interface Blackboard {

    /** 发布消息到黑板 */
    void post(Message message);

    /** 发布键值对 */
    void post(String key, Object value);

    /** 发布带标签的消息（便于分类检索） */
    void post(Message message, Set<String> tags);

    /** 读取所有消息 */
    List<Message> read(String readerId);

    /** 读取特定标签的消息 */
    List<Message> readByTags(String readerId, Set<String> tags);

    /** 读取自上次读取后的新消息 */
    List<Message> readSince(String readerId, Instant since);

    /** 获取键值 */
    Optional<Object> get(String key);

    /** 获取并删除键值（原子操作） */
    Optional<Object> take(String key);

    /** 订阅消息（推送模式） */
    Subscription subscribe(String subscriberId, Predicate<Message> filter, 
                           Consumer<Message> handler);

    /** 取消订阅 */
    void unsubscribe(Subscription subscription);

    /** 清除所有内容 */
    void clear();

    /** 获取黑板内容快照 */
    BlackboardSnapshot snapshot();

    /** 获取统计信息 */
    BlackboardStats getStats();
}

public record BlackboardStats(
    int totalMessages,
    int totalKeys,
    int activeSubscriptions,
    long estimatedSizeBytes
) {}

public record BlackboardSnapshot(
    List<Message> messages,
    Map<String, Object> keyValues,
    Instant capturedAt
) {}
```

### 4.2 Blackboard 完整实现

```java
@Slf4j
@Component
@Scope("prototype")  // 每次编排创建一个新实例
public class InMemoryBlackboard implements Blackboard {

    // 消息存储（线程安全的有序列表）
    private final List<Message> messages = 
        Collections.synchronizedList(new ArrayList<>());

    // 键值存储
    private final ConcurrentHashMap<String, Object> keyValues = new ConcurrentHashMap<>();

    // 标签索引
    private final ConcurrentHashMap<String, Set<Integer>> tagIndex = new ConcurrentHashMap<>();

    // 订阅管理
    private final ConcurrentHashMap<String, SubscriptionEntry> subscriptions = 
        new ConcurrentHashMap<>();

    // 每个读者的读取位置追踪
    private final ConcurrentHashMap<String, Integer> readPositions = new ConcurrentHashMap<>();

    // TTL管理
    private final ConcurrentHashMap<String, Instant> expiryMap = new ConcurrentHashMap<>();

    @Override
    public void post(Message message) {
        post(message, Set.of());
    }

    @Override
    public void post(Message message, Set<String> tags) {
        int index;
        synchronized (messages) {
            messages.add(message);
            index = messages.size() - 1;
        }

        // 更新标签索引
        for (String tag : tags) {
            tagIndex.computeIfAbsent(tag, k -> ConcurrentHashMap.newKeySet())
                    .add(index);
        }

        // 通知订阅者
        notifySubscribers(message, tags);
    }

    @Override
    public List<Message> read(String readerId) {
        synchronized (messages) {
            int lastRead = readPositions.getOrDefault(readerId, -1);
            if (lastRead >= messages.size() - 1) {
                return List.of();  // 没有新消息
            }

            int start = lastRead + 1;
            List<Message> newMessages = new ArrayList<>(
                messages.subList(start, messages.size())
            );

            // 更新读取位置
            readPositions.put(readerId, messages.size() - 1);

            // 清理过期的键值
            cleanupExpired();

            return newMessages;
        }
    }

    @Override
    public List<Message> readSince(String readerId, Instant since) {
        synchronized (messages) {
            return messages.stream()
                .filter(m -> m.getTimestamp().isAfter(since))
                .collect(Collectors.toList());
        }
    }

    @Override
    public Subscription subscribe(String subscriberId, 
                                   Predicate<Message> filter,
                                   Consumer<Message> handler) {
        String subId = UUID.randomUUID().toString();
        subscriptions.put(subId, new SubscriptionEntry(subscriberId, filter, handler));
        return new Subscription(subId, this);
    }

    @Override
    public void unsubscribe(Subscription subscription) {
        subscriptions.remove(subscription.id());
    }

    /** 通知匹配的订阅者 */
    private void notifySubscribers(Message message, Set<String> tags) {
        for (SubscriptionEntry entry : subscriptions.values()) {
            if (entry.filter.test(message)) {
                try {
                    entry.handler.accept(message);
                } catch (Exception e) {
                    log.error("Error notifying subscriber {}: {}", 
                        entry.subscriberId, e.getMessage(), e);
                }
            }
        }
    }

    /** 清理过期键值 */
    private void cleanupExpired() {
        Instant now = Instant.now();
        expiryMap.forEach((key, expiry) -> {
            if (now.isAfter(expiry)) {
                keyValues.remove(key);
                expiryMap.remove(key);
            }
        });
    }

    /** 内部订阅记录 */
    private record SubscriptionEntry(
        String subscriberId,
        Predicate<Message> filter,
        Consumer<Message> handler
    ) {}
}

public record Subscription(String id, Blackboard blackboard) implements AutoCloseable {
    @Override
    public void close() {
        blackboard.unsubscribe(this);
    }
}
```

### 4.3 Blackboard 版本追踪

```java
/**
 * 黑板版本追踪器 — 支持时光旅行调试
 */
@Component
public class BlackboardVersionTracker {

    private final List<VersionEntry> versions = new ArrayList<>();

    public record VersionEntry(
        int version,
        String agentId,
        String action,        // "POST" | "READ" | "MODIFY"
        Message message,
        Instant timestamp
    ) {}

    /** 记录一次操作 */
    public void record(String agentId, String action, Message message) {
        versions.add(new VersionEntry(versions.size() + 1, agentId, action, message, Instant.now()));
    }

    /** 回放到指定版本 */
    public List<Message> replayUntil(int targetVersion) {
        return versions.stream()
            .filter(v -> v.version() <= targetVersion && "POST".equals(v.action()))
            .map(VersionEntry::message)
            .collect(Collectors.toList());
    }

    /** 生成Agent交互时间线 */
    public String generateTimeline() {
        StringBuilder sb = new StringBuilder();
        sb.append("# Blackboard Timeline\n\n");
        for (VersionEntry entry : versions) {
            sb.append(String.format("V%03d | %s | %s | %s\n",
                entry.version(), entry.timestamp(), entry.agentId(), entry.action()));
        }
        return sb.toString();
    }
}
```

---

## 5. Memory Store 存储后端

### 5.1 MemoryStore SPI

```java
package com.agentflow.memory.store;

public interface MemoryStore {

    // ===== 消息操作 =====
    void append(String sessionId, String agentId, Message message);
    List<Message> getMessages(String sessionId, String agentId);
    List<Message> getMessages(String sessionId, String agentId, int offset, int limit);
    long count(String sessionId, String agentId);
    void deleteMessages(String sessionId, String agentId);

    // ===== 摘要操作 =====
    void saveSummary(String sessionId, String agentId, Message summary);
    Optional<Message> getSummary(String sessionId, String agentId);

    // ===== 生命周期 =====
    void clear(String sessionId);
    void expireSessions(Duration ttl);  // 清理过期会话

    // ===== 存储类型 =====
    MemoryStoreType getType();
}

public enum MemoryStoreType {
    IN_MEMORY,
    REDIS,
    JDBC
}
```

### 5.2 InMemoryMemoryStore（默认实现）

```java
@Component
@Primary
public class InMemoryMemoryStore implements MemoryStore {

    // sessionId -> agentId -> messages
    private final ConcurrentHashMap<String, ConcurrentHashMap<String, List<Message>>> store 
        = new ConcurrentHashMap<>();

    // sessionId -> agentId -> summary
    private final ConcurrentHashMap<String, ConcurrentHashMap<String, Message>> summaries 
        = new ConcurrentHashMap<>();

    // 会话的最后访问时间（用于过期清理）
    private final ConcurrentHashMap<String, Instant> lastAccessTimes = new ConcurrentHashMap<>();

    @Override
    public void append(String sessionId, String agentId, Message message) {
        store.computeIfAbsent(sessionId, k -> new ConcurrentHashMap<>())
             .computeIfAbsent(agentId, k -> Collections.synchronizedList(new ArrayList<>()))
             .add(message);
        lastAccessTimes.put(sessionId, Instant.now());
    }

    @Override
    public List<Message> getMessages(String sessionId, String agentId) {
        var agentMessages = store.getOrDefault(sessionId, new ConcurrentHashMap<>())
                                  .get(agentId);
        return agentMessages != null ? new ArrayList<>(agentMessages) : List.of();
    }

    @Override
    public void expireSessions(Duration ttl) {
        Instant cutoff = Instant.now().minus(ttl);
        lastAccessTimes.forEach((sessionId, lastAccess) -> {
            if (lastAccess.isBefore(cutoff)) {
                clear(sessionId);
                lastAccessTimes.remove(sessionId);
                log.info("Expired memory session: {}", sessionId);
            }
        });
    }

    @Override
    public MemoryStoreType getType() {
        return MemoryStoreType.IN_MEMORY;
    }
}
```

### 5.3 RedisMemoryStore（生产级可选）

```java
@Component
@ConditionalOnClass(RedisTemplate.class)
public class RedisMemoryStore implements MemoryStore {

    private final RedisTemplate<String, Object> redisTemplate;
    private final ObjectMapper objectMapper;

    private static final String KEY_PREFIX = "agentflow:memory:";
    private static final String MESSAGES_SUFFIX = ":messages";
    private static final String SUMMARY_SUFFIX = ":summary";

    @Override
    public void append(String sessionId, String agentId, Message message) {
        String key = buildKey(sessionId, agentId) + MESSAGES_SUFFIX;
        try {
            String json = objectMapper.writeValueAsString(message);
            redisTemplate.opsForList().rightPush(key, json);
            redisTemplate.expire(key, Duration.ofHours(24));  // TTL
        } catch (JsonProcessingException e) {
            throw new MemoryException("Failed to serialize message", e);
        }
    }

    @Override
    public List<Message> getMessages(String sessionId, String agentId, int offset, int limit) {
        String key = buildKey(sessionId, agentId) + MESSAGES_SUFFIX;
        List<Object> range = redisTemplate.opsForList()
            .range(key, offset, offset + limit - 1);
        if (range == null) return List.of();

        return range.stream()
            .map(obj -> {
                try {
                    return objectMapper.readValue((String) obj, Message.class);
                } catch (JsonProcessingException e) {
                    throw new MemoryException("Failed to deserialize message", e);
                }
            })
            .collect(Collectors.toList());
    }

    @Override
    public MemoryStoreType getType() {
        return MemoryStoreType.REDIS;
    }

    private String buildKey(String sessionId, String agentId) {
        return KEY_PREFIX + sessionId + ":" + agentId;
    }
}
```

---

## 6. 长短期记忆分离（高级特性）

```java
/**
 * 将记忆分为短期（Working Memory）和长期（Long-term Memory）
 * 
 * 短期记忆：当前对话上下文，窗口内消息
 * 长期记忆：关键事实、用户偏好、历史决策
 */
public class DualMemorySystem implements Memory {

    private final ConversationMemory workingMemory;
    private final LongTermMemory longTermMemory;

    @Override
    public List<Message> getRecentHistory(AgentContext context, int count) {
        // 合并长期记忆中的关键事实 + 短期对话窗口
        List<Message> result = new ArrayList<>();

        // 1. 检索长期记忆中的相关事实（通过语义相似度）
        List<LongTermFact> relevantFacts = longTermMemory.retrieve(
            context.getSessionId(), context.getAttribute("currentQuery"), 5);

        for (LongTermFact fact : relevantFacts) {
            result.add(Message.system("Memory: " + fact.content()));
        }

        // 2. 短期对话窗口
        result.addAll(workingMemory.getRecentHistory(context, count));

        return result;
    }
}

/**
 * 长期记忆接口
 */
public interface LongTermMemory {

    /** 存储事实 */
    void store(String userId, LongTermFact fact);

    /** 语义检索 */
    List<LongTermFact> retrieve(String userId, String query, int topK);

    /** 遗忘（主动删除） */
    void forget(String userId, String factId);

    /** 更新事实版本 */
    void update(String userId, String factId, LongTermFact newFact);
}

public record LongTermFact(
    String id,
    String content,
    String category,       // "preference" | "decision" | "knowledge" | "skill"
    double confidence,
    Instant createdAt,
    Instant lastAccessedAt,
    int accessCount,
    List<String> relatedFactIds
) {}
```

---

## 7. 记忆系统的线程安全

| 操作 | 并发策略 | 说明 |
|------|---------|------|
| `save()` | ConcurrentHashMap + synchronized List | 每个Agent独立空间 |
| `getHistory()` | Copy-on-read | 返回快照副本 |
| `compress()` | ReentrantLock | 压缩期间阻塞读写 |
| `Blackboard.post()` | synchronized + ConcurrentHashMap | 同步消息列表 |
| `Blackboard.read()` | Atomic position marker | 无锁读取位置 |
| `expireSessions()` | 后台定时任务 | 低优先级清理 |

---

## 8. 记忆系统配置

```java
@ConfigurationProperties(prefix = "agentflow.memory")
public record MemoryProperties(

    /** 默认最大消息数 */
    int maxMessages = 100,

    /** 默认Token预算 */
    long maxTokenBudget = 128_000,

    /** 滑动窗口大小 */
    int windowSize = 20,

    /** 是否启用自动压缩 */
    boolean autoCompress = true,

    /** 压缩阈值 */
    int compressThreshold = 50,

    /** 存储类型 */
    MemoryStoreType storeType = MemoryStoreType.IN_MEMORY,

    /** 会话过期时间 */
    Duration sessionTtl = Duration.ofHours(24),

    /** Redis配置（当storeType=REDIS时） */
    RedisProperties redis = new RedisProperties()
) {}
```

### application.yml 配置示例

```yaml
agentflow:
  memory:
    max-messages: 200
    max-token-budget: 256000
    window-size: 30
    auto-compress: true
    compress-threshold: 80
    store-type: in_memory
    session-ttl: 24h
    
    # 开发环境建议 in_memory
    # 生产环境建议 redis
    # store-type: redis
    # redis:
    #   host: localhost
    #   port: 6379
```
