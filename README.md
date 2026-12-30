# ComputeHub-AI

Java 17 云算力配额服务与 FinOps 智能体。项目处理两类请求：限量资源包抢领、计费与退订政策问答。默认使用内存数据和规则模型，可以离线运行。真实中间件模式使用 Redis、Kafka、MySQL、PGVector 和兼容 OpenAI 接口的模型。

[抢领压测与消融](benchmarks/README.md) · [抢领代码](src/main/java/com/computehub/quota) · [智能体](src/main/java/com/computehub/agent) · [策略检索](src/main/java/com/computehub/rag) · [测试](src/test/java/com/computehub)

## 本地启动

安装 JDK 17 与 Maven 3.9，首次运行需下载 Maven 依赖。在仓库根目录运行：

~~~sh
mvn test
mvn spring-boot:run
~~~

默认 memory 模式不需要模型密钥或 Docker。在另一个 PowerShell 终端试用：

~~~powershell
$base = 'http://127.0.0.1:8088/api'
$chat = @{ sessionId='demo-1'; tenantId='team-a'; message='北京区H20按量计费规则是什么' } | ConvertTo-Json
Invoke-RestMethod -Method Post -Uri "$base/agent/chat" -ContentType 'application/json; charset=utf-8' -Body $chat
Invoke-RestMethod -Method Post -Uri "$base/quota/packages/1001/warmup?stock=100"
$claim = @{ tenantId='team-a' } | ConvertTo-Json
Invoke-RestMethod -Method Post -Uri "$base/quota/packages/1001/claim" -ContentType 'application/json' -Body $claim
Invoke-RestMethod -Uri "$base/quota/reconcile/1001"
~~~

只在新建测试包上预热一次。再次调用 warmup 会覆盖库存并清空已领集合。重发最后的抢领请求可观察 DUPLICATE_CLAIM。内存模式同步模拟订单写入，不能用于复现 Kafka 性能。

## 真实中间件模式

在隔离开发机上运行 `docker compose up -d`，等待 MySQL、PostgreSQL、Redis、Kafka 就绪。初始化脚本在首次创建空数据卷时执行。本地映射端口依次为 3307、5433、6380、9092。Compose 中的示例口令只适合本地演示，不能直接对公网开放。此项目未提供生产级认证或租户鉴权，示例接口接收调用方传入的租户 ID。

设置环境变量 `SPRING_PROFILES_ACTIVE=prod,glm`，通过进程环境注入自己的 `OPENAI_API_KEY` 后启动应用。可选 `OPENAI_CHAT_MODEL` 和 `OPENAI_EMBEDDING_MODEL`。向量维数需与 SQL 表一致。此模式会调用外部模型并可能产生费用。详见 [prod 配置](src/main/resources/application-prod.yml) 和 [GLM 配置](src/main/resources/application-glm.yml)。

## 抢领如何避免重复扣减

1. [Lua 脚本](src/main/resources/lua/quota_claim.lua)读取库存，检查已领集合，预扣并记录租户。
2. 生产者等待 Kafka 确认后返回 QUEUED。按订单号查询最终状态，或使用对账接口核对库存。
3. [消费者](src/main/java/com/computehub/quota/QuotaClaimKafkaConsumer.java)按包分组，每块最多 100 单。[事务方法](src/main/java/com/computehub/quota/QuotaOrderBatchWriter.java)先批量插单，再按总量条件更新库存。唯一键冲突回滚后逐笔核对。整批成功才确认位点。
4. 重试耗尽的消息转死信。生产者超时可能与实际投递结果不一致，死信也可能包含已经持久化的订单。需要监控、对账和人工或受控重放。

本地 k6 预建连 500 VU，受理 P95 约从 **129 ms 降至 79.47 ms**。每轮 5,000 单，从首笔请求到查齐平均 **31.56 秒降至 1.11 秒**。100 VU 的 P99 存在回退，详见[实验条件和分轮数据](benchmarks/README.md)。

## FinOps 问答如何求证

- [ReAct 执行循环](src/main/java/com/computehub/agent/ReActAgent.java)协调工具调用、观察结果、步数限制和重复调用防护。流式接口为 POST /api/agent/chat/stream。
- [工具路由](src/main/java/com/computehub/tools)保留常用工具，按查询检索其余工具。部分工具返回演示数据，不连接真实云账户。
- [混合检索](src/main/java/com/computehub/rag/HybridPolicyRetriever.java)结合查询改写、政策过滤、语义检索和关键词检索，按排名融合。历史 40 题对照中首位命中从 32 题增到 38 题，前三命中从 40 题降至 39 题。默认测试使用确定性向量，不能直接复现外部模型成绩。
- [工具路由基准](src/test/java/com/computehub/tools/ToolRoutingBenchmarkTest.java)和[检索基准](src/test/java/com/computehub/rag/RagEvaluationBenchmarkTest.java)分别评估选工具与选政策。两者的命中率不能混用。
