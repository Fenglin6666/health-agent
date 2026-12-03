-- user-service 的表。独立 schema `health_user`，与主服务的 `health_agent` 不共享任何一张表。
--
-- 五张表的分工：
-- 1. account            一个邮箱一个账号，密码只存 bcrypt 哈希
-- 2. token              主键是 account_id —— 一个账号同时只有一枚有效令牌（ADR-0008）
-- 3. verification_code  6 位码只存摘要；行用完不删，发信频率靠 created_at 算
-- 4. login_failure      密码连错计数，主键 (邮箱, IP)：只按邮箱算，别人错几次就能把真用户锁在门外
-- 5. address            一个账号一条收货信息；订单下单时抄快照，不引用这一行
--
-- 手工执行（要建库权限，所以用 root；应用账号 ha 只需要 health_user 上的权限）：
--   docker exec -i ha-mysql mysql -uroot -pha_root_dev < user-service/src/main/resources/db/mysql/schema.sql

CREATE DATABASE IF NOT EXISTS health_user
  DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;

-- 应用账号只在 health_user 上有权限：主服务的 health_agent 出了问题也不该被账号服务连带
GRANT ALL PRIVILEGES ON health_user.* TO 'ha'@'%';

USE health_user;

CREATE TABLE IF NOT EXISTS account (
  id            VARCHAR(36)  NOT NULL,
  email         VARCHAR(254) NOT NULL COMMENT '规范化后的小写邮箱，登录标识',
  password_hash CHAR(60)     NOT NULL COMMENT 'bcrypt cost 12，长度固定 60',
  created_at    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_email (email)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='账号';

-- account_id 做主键，所以"一个账号一行"是表结构保证的，不靠代码记得删旧行
CREATE TABLE IF NOT EXISTS token (
  account_id VARCHAR(36) NOT NULL,
  token_hash CHAR(64)    NOT NULL COMMENT 'sha256(token) 十六进制；库里没有令牌明文',
  issued_at  DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  expires_at DATETIME(3) NOT NULL,
  PRIMARY KEY (account_id),
  UNIQUE KEY uk_token_hash (token_hash)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='有效令牌（单设备：一账号一行）';

CREATE TABLE IF NOT EXISTS verification_code (
  id          BIGINT       NOT NULL AUTO_INCREMENT,
  email       VARCHAR(254) NOT NULL,
  purpose     VARCHAR(16)  NOT NULL COMMENT 'REGISTER / RESET',
  code_hash   CHAR(64)     NOT NULL COMMENT 'sha256(6 位码)',
  expires_at  DATETIME(3)  NOT NULL,
  consumed_at DATETIME(3)  NULL COMMENT '非空即不可再用；行不删，发信频率与猜错次数要靠它',
  attempts    INT          NOT NULL DEFAULT 0 COMMENT '已猜错次数，满 5 次作废',
  created_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  KEY idx_email_created (email, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='验证码（存摘要，用完不删行）';

-- 旧库补列：CREATE TABLE IF NOT EXISTS 不会给已存在的表加字段。写成可重复执行的形式，
-- 免得每个人都要记住"这次要不要手动 ALTER"。
SET @has_attempts := (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = 'health_user' AND TABLE_NAME = 'verification_code' AND COLUMN_NAME = 'attempts');
SET @ddl := IF(@has_attempts = 0,
  'ALTER TABLE verification_code ADD COLUMN attempts INT NOT NULL DEFAULT 0 COMMENT ''已猜错次数，满 5 次作废''',
  'SELECT 1');
PREPARE add_attempts FROM @ddl;
EXECUTE add_attempts;
DEALLOCATE PREPARE add_attempts;

-- 一个账号在同一条网络里连错 5 次密码就锁 5 分钟。计数落库而不是放内存：服务重启不该把别人的锁清掉
CREATE TABLE IF NOT EXISTS login_failure (
  email        VARCHAR(254) NOT NULL,
  ip           VARCHAR(45)  NOT NULL COMMENT 'IPv6 最长 45 字符',
  failures     INT          NOT NULL DEFAULT 0,
  locked_until DATETIME(3)  NULL COMMENT '非空且在将来即被锁住',
  updated_at   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (email, ip)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='密码失败计数与锁定';

-- 一个账号一条。手机号与健康数据同级：不进日志、不进 prompt
CREATE TABLE IF NOT EXISTS address (
  account_id VARCHAR(36)  NOT NULL,
  recipient  VARCHAR(64)  NOT NULL COMMENT '收货人',
  phone      VARCHAR(20)  NOT NULL,
  region     VARCHAR(128) NOT NULL COMMENT '省市区',
  detail     VARCHAR(255) NOT NULL COMMENT '详细地址',
  updated_at DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (account_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='收货信息（一账号一条）';
