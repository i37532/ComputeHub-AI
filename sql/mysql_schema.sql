-- ComputeHub-AI MySQL 业务库表结构（高并发算力包与补偿事务）
CREATE DATABASE IF NOT EXISTS computehub DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE computehub;

CREATE TABLE IF NOT EXISTS quota_package (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    code VARCHAR(64) NOT NULL COMMENT '算力包唯一编码',
    name VARCHAR(128) NOT NULL COMMENT '算力包名称',
    resource_type VARCHAR(32) NOT NULL COMMENT 'GPU / TOKEN_PACK / RESERVED_INSTANCE',
    region VARCHAR(32) NOT NULL COMMENT '可用区 e.g. cn-beijing',
    total_stock INT NOT NULL DEFAULT 0 COMMENT '总发行库存',
    available_stock INT NOT NULL DEFAULT 0 COMMENT '可售库存',
    per_tenant_limit INT NOT NULL DEFAULT 1 COMMENT '单租户限领数量',
    unit_price DECIMAL(10, 2) NOT NULL DEFAULT 0.00 COMMENT '活动单价(元)',
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE / PAUSED / ENDED',
    version INT NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_package_code (code),
    KEY idx_region_status (region, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='特惠算力配额包主表';

CREATE TABLE IF NOT EXISTS quota_claim_order (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    order_no VARCHAR(64) NOT NULL COMMENT '抢领订单号',
    package_id BIGINT NOT NULL COMMENT '算力包ID',
    tenant_id VARCHAR(64) NOT NULL COMMENT '租户ID',
    quantity INT NOT NULL DEFAULT 1 COMMENT '领取份数',
    status VARCHAR(16) NOT NULL DEFAULT 'QUEUED' COMMENT 'QUEUED / CONFIRMED / CANCELLED',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_order_no (order_no),
    UNIQUE KEY uk_pkg_tenant (package_id, tenant_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='算力包抢领订单表';

CREATE TABLE IF NOT EXISTS compensation_task (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    task_type VARCHAR(32) NOT NULL COMMENT 'CACHE_EVICT / STOCK_ROLLBACK / ORDER_PERSIST',
    biz_key VARCHAR(128) NOT NULL COMMENT '业务幂等键',
    payload TEXT NOT NULL COMMENT 'JSON 载荷',
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING / DONE / DEAD',
    retry_count INT NOT NULL DEFAULT 0 COMMENT '已重试次数',
    next_retry_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '下次重试时间',
    last_error VARCHAR(512) DEFAULT NULL COMMENT '最近错误摘要',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    KEY idx_status_next_retry (status, next_retry_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='异步补偿任务表';

INSERT IGNORE INTO quota_package
    (id, code, name, resource_type, region, total_stock, available_stock, per_tenant_limit, unit_price, status, version)
VALUES
    (1001, 'GPU-H20-BJ-FLASH', 'H20 96G 限时特惠包（北京）', 'GPU', 'cn-beijing', 100, 100, 1, 199.00, 'ACTIVE', 0),
    (1002, 'GPU-A100-SH-SPOT', 'A100 80G 抢占式算力包（上海）', 'GPU', 'cn-shanghai', 60, 60, 1, 129.00, 'ACTIVE', 0),
    (1003, 'TOK-DSV3-100M', 'DeepSeek-V3 1亿 Token 资源包', 'TOKEN_PACK', 'GLOBAL', 500, 500, 1, 99.00, 'ACTIVE', 0),
    (1004, 'GPU-L40S-US-DEV', 'L40S 推理集群折扣包（美西）', 'GPU', 'us-west', 40, 40, 1, 159.00, 'ACTIVE', 0);
