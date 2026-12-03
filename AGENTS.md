# 健康管家 Agent

一个人出现症状、拿到体检报告、犹豫某个药能不能吃时，没有能力判断"这事有多严重、下一步做什么"。这个项目补的是中间那一步。

流程由人驱动。你不判断该走哪一步，也不主动跳到下一步——把当前这一件做好，等我说话。

## 四条不能破的线

改代码前看这四条。任何一条不成立，就不该合：

1. **输出必过安全闸门**——诊断性措辞在出口被改写，并追加免责声明
2. **急症优先**——命中红旗信号时，首句必须是行动指令
3. **密钥不进代码库、不进日志、不进 prompt**
4. **身份只来自登录**——令牌只在 health-agent 一条边界上验；跨账号、跨成员可见即事故

## 动手之前读什么

- `docs/glossary.md` — 术语表。代码命名与它不一致就是 bug
- `docs/adr/` — 已经定下来的决定。你的方案与它冲突时**明确说出来**，不要静默覆盖
- `.agents/coding.md` — 编码约定，优先于你的默认习惯
- `.agents/specs/` — **已实现功能**的规格。新功能的规格在 issue tracker 上，不落这里
- `docs/agents/` — 这套技能的配置，展开见下面的「Agent skills」

## 这个环境里的事实（不知道就会踩）

- **`mvn` 和 `java` 不在 PATH 上**，但都在机器里：

  ```bash
  export JAVA_HOME="/c/Users/邓枫林/.jdks/ms-21.0.12.1"
  export PATH="$JAVA_HOME/bin:$PATH"
  /c/Users/邓枫林/.m2/wrapper/dists/apache-maven-3.9.16/56ba1f9f/bin/mvn test -B
  ```

  154 个测试（health-agent 94 + user-service 54 + llm-gateway 6），当前全绿。
  端到端另有一条 `tools/e2e_walk.py`，要真起服务，**不进 CI**。

- **写 Markdown 之后要归一换行**。`.gitattributes` 是 `eol=lf`，Windows 上的脚本会把 `\n` 写成 `\r\n`，一次批量写就让整个目录显示为全量修改。收尾跑 `sed -i 's/\r$//'`
- **issue 投影到 Gitee 企业议题，不是 GitHub**。11 张 user-service 工单挂在需求 `IKYW3H` 下。企业议题的创建端点是 `POST /repos/{owner}/issues`（`owner` 填**空间地址**），不是 `/repos/{owner}/{repo}/issues`——后者对企业仓库返回 404。详见 `docs/agents/issue-tracker.md`
- **开发仓库在 Gitee（`origin`），代码镜像在 GitHub（`github`）**。推送走 SSH，已经通了；Gitee 令牌只用于 OpenAPI
- 本地密钥放 `_launch/llm-key.txt`、`_launch/gitee-token.txt`，都已 gitignore。只提交 `.example`

## 两条质量标准

1. **验证项的结果栏空着就是没验。** 没跑过的写「未定」，不要写成「通过」
2. **不要为了填满模板编内容。** 空着比编一个好——编出来的理由是负资产

## Agent skills

### Issue tracker

`.scratch/<feature>/` 下的 markdown 是**唯一真相**，Gitee 议题是它的单向投影（用来看板与手机看进度），不是第二个 tracker。`Status:` 行只改文件，改完跑一次同步脚本。见 `docs/agents/issue-tracker.md`。

### Triage labels

五个标准角色，落在每个 issue 文件顶部的 `Status:` 行。见 `docs/agents/triage-labels.md`。

### Domain docs

单上下文：术语表在 `docs/glossary.md`，决定在 `docs/adr/`。见 `docs/agents/domain.md`。
