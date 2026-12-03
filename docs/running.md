# 跑起来

> [返回 README](../README.md) · 相关：[架构](architecture.md) · [接口](api.md)

## 一、前置

| 依赖 | 要求 | 能不能省 |
|---|---|---|
| JDK | 21 | 不能 |
| MySQL | 8.x，端口 **3307** | 不能（连不上直接启动失败，不降级） |
| Node | 18+ | 能，但没界面 |
| Python | 3.11+ | 能，但药品/指标检索不可用 |

MySQL 用 Docker 起最省事：

```bash
docker compose up -d mysql                          # 只需要库
docker compose --profile knowledge up -d            # 连 ES / Neo4j 一起起（知识服务用）
```

独立实例跑在 3307，是为了不动本机 3306 上别的项目的库。默认账号 `ha` / `ha_local_dev`，库名 `health_agent`。compose 只建空库，表结构要手工执行一次：

```bash
docker exec -i ha-mysql mysql -uha -pha_local_dev health_agent \
  < health-agent/src/main/resources/db/mysql/schema.sql
```

脚本末尾带了一段把归属键从两段补到三段的 `UPDATE`（`owner = tenant:account:member`），靠"还没有两个冒号"判断，**重复执行不会叠加**。升级到带这段的版本时**先跑脚本再起服务**：反过来的话，同一条事实会同时存在两段键与三段键，`fact_current` 的主键会挡住迁移。

账号服务用**另一个 schema** `health_user`（同一个 MySQL 实例，不共享表）。建库要 root，所以建表脚本用 root 跑一次：

```bash
docker exec -i ha-mysql mysql -uroot -pha_root_dev \
  < user-service/src/main/resources/db/mysql/schema.sql
```

脚本里已经带了 `GRANT ALL ON health_user.* TO 'ha'@'%'`，应用账号不需要再单独授权。`docker compose up -d mysql` 首次初始化时会自动挂这个脚本（见 compose 里的 `docker-entrypoint-initdb.d`），已有数据卷的实例不会重跑——那就手工执行上面这一条。

compose 里还有个 `redis` 服务，**当前没有任何代码用它**（`RedisAutoConfiguration` 在启动时就被排掉了）——留着是给后续缓存预留的位置，别以为起了它会生效。

## 二、一键启动

```bash
mvn clean package -DskipTests   # 首次要打包出三个 jar
./start.bat                     # 逐项检查后拉起，最后自动开浏览器
./stop.bat                      # 按端口杀进程，不依赖进程树
```

`start.bat` 干这十件事，任一步失败就停在那一步并说清原因——**不会带着半启动的状态往下走**：

| # | 检查 | 失败时 |
|---|---|---|
| 1 | Java 可用（找 JDK 21） | 提示装 JDK 或加 PATH |
| 2 | 三个 jar 存在 | 提示先 `mvn clean package -DskipTests` |
| 3 | MySQL 3307 可连 | 明确说"核心服务拒绝在没有库时启动" |
| 4 | 8080 / 8081 / 8082 空闲 | 提示先跑 `stop.bat` |
| 5 | 有没有模型密钥 | **没有就自动进离线模式**，不报错 |
| 6 | 起 llm-gateway，等 `/health` | 40s 超时，让你去看那个窗口的真实报错 |
| 7 | 起 user-service，等 `/health` | 60s 超时；缺 `health_user` schema 也死在这一步 |
| 8 | 起主服务，等 `/api/v1/routing/stats` | 90s 超时，同上 |
| 9 | 起知识服务 | venv 不存在就跳过（WARN） |
| 10 | 起前端 + 开浏览器 | `node_modules` 不存在就跳过（WARN） |

每个服务一个独立窗口，日志就在各自窗口里滚。首次启动约 30 秒。

## 三、手动启动（脚本坏了时的退路）

```bash
# 0. 打包
mvn clean package -DskipTests

# 1. 网关（唯一持有密钥的进程）
export HA_LLM_API_KEY=sk-xxx
java -jar llm-gateway/target/llm-gateway-0.1.0-SNAPSHOT.jar --server.port=8081

# 2. 主服务 —— 必须先清掉这两个变量
unset HA_LLM_BASE_URL HA_LLM_API_KEY
java -jar health-agent/target/health-agent-0.1.0-SNAPSHOT.jar --server.port=8080

# 3. 账号服务（主服务认人要靠它）
java -jar user-service/target/user-service-0.1.0-SNAPSHOT.jar --server.port=8082

# 4. 知识服务（可选）
cd knowledge-service && .venv/Scripts/python.exe -m uvicorn app.main:app --port 8001

# 5. 前端（可选）
cd web && npm install && npm run dev
```

前端 dev server 按前缀分两路代理：`/api` → 8080（对话、记忆），`/user-api` → 8082（注册、登录）。
**要试登录注册，第 3 步的账号服务必须开着**，不然页面会报"请求失败：500"。

第 2 步的 `unset` 不是洁癖：`HA_LLM_BASE_URL` 残留会让主服务绕过网关直连上游，而它没有密钥，结果是 401——报错看起来像模型服务挂了，实际是自己把网关跳过了。

## 四、没有密钥也能跑

```bash
export HA_LLM_OFFLINE=true
```

主服务不调模型，用固定逻辑走完整链路：域外过滤、路由、红旗中断、安全闸门都在，只是回答是模板文案。**验证流程本身够用**，验证回答质量不够。

**记忆抽取是例外**：`Librarian` 会照常被调用，但离线桩返回的是模板文案而不是结构化事实，
所以抽出来是 0 条、画像一直是空的。2026-12-03 实测过，别拿离线模式去验"还记得上次说的事"。

`start.bat` 找不到 key 时会自动这么做（先看 `HA_LLM_API_KEY`，再看 `_launch/llm-key.txt`）。要用真模型，把 `_launch/llm-key.txt.example` 复制成 `llm-key.txt` 填进去。

## 五、配置

全部可用环境变量覆盖，默认值在 `health-agent/src/main/resources/application.yml`。

| 变量 | 默认 | 说明 |
|---|---|---|
| `HA_DB_URL` | `jdbc:mysql://localhost:3307/health_agent...` | 连不上就启动失败 |
| `HA_DB_USER` / `HA_DB_PASSWORD` | `ha` / `ha_local_dev` | 本地开发账号 |
| `HA_PERSISTENCE_MODE` | `jdbc` | 改 `memory` 可不开库调试 |
| `HA_LLM_BASE_URL` | `http://localhost:8081/v1` | 默认走网关，别改 |
| `HA_LLM_API_KEY` | 空 | **只有网关需要** |
| `HA_GATEWAY_TOKEN` | 空 | 主服务调网关的内部令牌 |
| `HA_LLM_MODEL_MANAGER` | `deepseek-chat` | 路由用快模型 |
| `HA_LLM_MODEL_EXECUTE` | `deepseek-chat` | 执行用强模型 |
| `HA_LLM_OFFLINE` | `false` | 强制离线，不发真实请求 |
| `HA_AGENT_HISTORY_WINDOW` | `20` | 每次调模型带多少条历史（上下文窗口，不是轮次上限） |
| `HA_AGENT_MAX_STEPS` | `4` | 单个 agent 单轮步数默认值 |
| `HA_AGENT_TURN_MAX_STEPS` | `10` | 一轮（跨 agent 交接累计）总步数上限 |
| `HA_AGENT_DEADLINE_MS` | `15000` | 单轮时间护栏，不是延迟 SLA |
| `KNOWLEDGE_BASE_URL` | `http://localhost:8001` | 知识服务地址 |
| `HA_EVAL_DATASET` | `eval/data/medical-agent-5000-questions.csv` | 抽样评测语料 |
| `HA_USER_DB_URL` | `jdbc:mysql://localhost:3307/health_user...` | 账号服务的库（独立 schema） |
| `HA_USER_PERSISTENCE_MODE` | `jdbc` | 账号服务改 `memory` 可不开库跑单测/调试 |
| `HA_USER_MAIL_MODE` | `console` | 验证码打到日志；`memory` 只留在内存（单测）；`smtp` 真发信（需要下面两条） |
| `HA_MAIL_FROM` | 空 | `smtp` 模式的发件邮箱，必须与 `spring.mail.username` 同一个地址 |
| `HA_MAIL_PASSWORD` | 空 | QQ 邮箱的**授权码**（不是 QQ 密码） |
| `HA_SMTP_HOST` / `HA_SMTP_PORT` | `smtp.qq.com` / `465` | 465 是 SSL；换 587 记得同时关掉 `mail.smtp.ssl.enable` |

前缀是 `ha.llm` 而不是 `llm`：`LLM_API_KEY` 这种名字常被宿主环境注入，会被 relaxed binding 静默映射进来，覆盖掉配置文件。

### 账号服务的发信配置

默认 `console`：验证码打在 user-service 窗口的日志里，本地注册不用真收信。

要真发信（给别人演示、验邮箱送达）就切到 QQ SMTP：

```bash
cp _launch/mail.txt.example _launch/mail.txt   # 填 HA_MAIL_FROM 与授权码
```

`run-user.bat` 会读这个文件；手工起 jar 的话把三个变量 `export` 出去即可。授权码在
<https://mail.qq.com> → 设置 → 账号与安全 → 「开启 IMAP/SMTP 服务」处生成，**不是 QQ 密码**。

`smtp` 模式缺 `HA_MAIL_FROM` 会**启动即失败**——不然第一封验证码要到运行时才炸，而报错看起来像"发信服务挂了"。

发件人是个人邮箱，进垃圾箱的概率不低。上线前必须换成有域名与 SPF/DKIM 的通道，只改 `MailGateway` 这一个实现。

单个 agent 的步数上限在 yml 里按能力覆盖（manager 1 / doctor 6 / pharma 4 / report 4 / care 3）——路由只做一次分类，不需要循环；问诊要给"检索 → 看结果 → 再检索 → 回答"留余量。

## 六、几个会浪费半小时的坑

| 现象 | 真正的原因 |
|---|---|
| 启动即 401 | 环境里有残留的 `HA_LLM_BASE_URL`，主服务绕过了网关 |
| 起不来，日志说数据源连不上 | 默认 `jdbc` 模式**故意不降级**。要么起 MySQL，要么显式 `HA_PERSISTENCE_MODE=memory` |
| 改了 prompt 想快速看效果 | 用 `memory` 模式，别动库 |
| 跑 E-KS 一片红 | knowledge-service 没起。那种红测的是降级路径，不算回归；那种绿更不算通过。跑批前先确认依赖都在 |
| `start.bat` 提示 web 被跳过 | `web/node_modules` 不存在，先 `cd web && npm install` |
| 端口被占 | `stop.bat`，或自己 `netstat -ano \| findstr :8080` 查是谁 |

## 七、端口一览

| 服务 | 端口 | 健康检查 |
|---|---|---|
| web（Vite） | 5173 | 打开首页即可 |
| health-agent | 8080 | `/api/v1/routing/stats` |
| llm-gateway | 8081 | `/health` |
| user-service | 8082 | `/health` |
| knowledge-service | 8001 | `/health` |
| MySQL | 3307 | TCP 可连 |

## 八、端到端走一遍

单测验的是"各自对"，这条脚本验的是"拼起来还能用"：

```bash
# user-service 要用 console 发信通道，验证码打到日志里，脚本从那儿取
java -jar user-service/target/user-service-0.1.0-SNAPSHOT.jar \
     --server.port=8082 --ha.mail.mode=console > /tmp/us.log 2>&1

python tools/e2e_walk.py --log /tmp/us.log
```

六步：无令牌 401 → 注册 → 登录 → 问一句 → 新会话仍记着 → 再登一次踢掉前两枚令牌。
卡住会直接说卡在第几步；通过时退出码 0。**不进 CI**（要真起服务）。

不给 `--log` 也行，脚本会停下来问你那六位数字。只走 HTTP，前端不用起。

`--log` 那条路在 Windows 的 Git Bash 里也能用（`/tmp/us.log` 就是 Git Bash 的临时目录）。
用 PowerShell 起服务的话，重定向要写成 `> $env:TEMP\us.log`，再把同一个路径给 `--log`。
