# 算力包抢领的 k6 对照实验

以下只保留实验组、合成包编号、计数和耗时，不包含租户标识、订单号、模型凭据或原始日志。

[逐轮数据](rounds.csv) · [库存核验](audit.csv) · [独立诊断](diagnosis.csv) · [k6 脚本](claim.js)

## 如何读这些数

Windows 同机单实例，JDK 17，Spring Boot 3.5，MySQL 8、Redis 7.4 和 Kafka 3.9 单 Broker 单分区。使用 prod 配置，启动阶段的 Embedding 服务由本地固定向量替身提供。抢领请求本身不调用模型。每版预热 500 次，每个虚拟用户先错开 GET 建连，再统一开始 POST。100、500 VU 各跑两轮，每人 10 次，每轮都使用全新资源包和足额库存。

| VU | 版本 | 成功数 | P95 ms | P99 ms | 短时受理数/秒 | 首笔至查齐均值 s |
|---|---|---:|---:|---:|---:|---:|
| 100 | before | 2,000 | 49.49 | 57.56 | 3,604 | 6.93 |
| 100 | selected | 2,000 | 42.89 | 97.53 | 4,000 | 0.56 |
| 500 | before | 10,000 | 129.00 | 162.37 | 5,219 | 31.56 |
| 500 | selected | 10,000 | 79.47 | 110.66 | 9,311 | 1.11 |

仅将 HTTP 200、业务码 QUEUED、success 为真且存在订单号的样本计入受理耗时。两轮合并原始样本计算最近秩百分位。成功吞吐使用首笔 POST 发起到末次响应的时间窗口。k6 退出后立即查询，再按约 250 ms 间隔轮询，所以查齐时间是整轮完成的观测上限。公开数据为分轮汇总，不能通过平均两轮 P95 还原合并 P95。短时受理不能代表持续处理能力。

## 单项消融与限制

- noRedis 恢复旧 Lua 加载方式及库存读取。500 VU 受理 P95 升至 155.91 ms。这一组同时改变了资源加载与脚本内部命令，不能分别归因。
- noBatch 恢复逐单消费。500 VU 查齐均值升至 45.69 秒，期间出现协调器重连。独立诊断中，5,000 单的事务数从 5,000 下降至 53，位点确认从 5,000 下降至 14。
- diagOld 与 diagSelected 是独立诊断进程，不并入主表。500 VU 的 Tomcat 派发均值从 65.20 降至 34.90 ms，Redis 预扣从 39.83 降至 7.52 ms，Kafka 发布确认从 6.85 升至 10.75 ms。
- 100 VU P99 回退集中在第一轮。售罄响应 P95 从 69.38 升至 74.20 ms。两版各用 10,000 次请求抢 100 份，均受理 100 单。同租户 500 次各只受理 1 单。

## 测试当前代码

仅在隔离环境中使用。脚本指向本机 18088 端口，需要将应用的 SERVER_PORT 设置为 18088，启用真实中间件并确认 Kafka 消费者就绪。库存预热只对新包执行一次。下面以新建 5,000 份库存为例。在独立 MySQL 测试库执行：

~~~sql
INSERT INTO quota_package(id,code,name,resource_type,region,total_stock,available_stock,unit_price)
VALUES (9101,'k6-9101','K6','GPU','GLOBAL',5000,5000,100);
~~~

在仓库根目录执行 PowerShell：

~~~powershell
Invoke-RestMethod -Method Post -Uri 'http://127.0.0.1:18088/api/quota/packages/9101/warmup?stock=5000'
k6 run -e V=500 -e N=10 -e MODE=claim -e PKG=9101 -e RUN=trial --out csv=trial.csv benchmarks/claim.js
Invoke-RestMethod -Uri 'http://127.0.0.1:18088/api/quota/reconcile/9101'
~~~

重复查询到查齐，检查两处库存为 0 且订单数、独立租户数均为 5,000。脚本只发请求，未自动做查齐轮询。MODE=dup 用于独立新包的同租户竞争。仓库发布的是 selected 源码，其余组仅提供历史摘要。
