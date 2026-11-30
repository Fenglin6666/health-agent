# 编码规则

本文件的数值优先于 `flow/docs/03-rules.md` 的默认值——那是通用建议，这里是本项目约定。

## 注释

- **javadoc ≤ 5 行**（只数 `*` 内容行，不含 `/**` 与 `*/`）：一句话描述 + 入参 + 出参，不写设计理由
- **方法体 ≥3 条语句必须分步**：每步一行 `// 1. 做什么`，编号从 1 连续，写"这一步的目的"，不复述代码
- 构造函数只做赋值，不分步
- **步骤以外的体内注释 ≤ 2 行**（步骤注释不计入），超出就拆函数或挪进 `.agents/`
- 分步以外的注释只写 why，不写 what
- AI 阅读代码用 `strip-comments.py`，**编辑前必须读原文**

javadoc 模板：

```java
/**
 * 查某个药的说明书字段，空字段不输出。
 *
 * @param name 通用名，不带剂型和商品名
 * @return 处方属性 + 七项说明书字段
 */
```

分步模板（步骤注释是 what，但写的是**目的**，不是把代码翻译一遍）：

```java
private TurnResult clarify(TurnCtx ctx, KernelResult result, EventSink sink) {
    // 1. 记下追问内容，报告里要能看出这一轮是怎么结束的
    ctx.log.append("clarify", ctx.current, Map.of("text", safe(result.text())));
    // 2. 没办完的诉求写进历史，用户补充完信息后下一轮还能接上
    if (!ctx.pending.isEmpty()) {
        keepPending(ctx);
    }
    // 3. 追问也是一轮正常结局，和 answer 走同一个收尾
    return done(ctx, sink, result, "clarify");
}
```

## 函数

- **超过 35 行必须拆**（只数代码行，不含注释与空行），拆出来的函数名就是原来那句注释
- 参数超过 4 个，考虑收成一个对象

## 命名

- 不出现 `utils` / `common` / `core` / `helper` / `misc`
- 名字要能回答"它因为什么而变"

## 依赖

- 依赖方向单向，禁止循环
- 跨模块调用必须经由接口，不直接引内部

## 提交

- 前缀带行为 ID：`B-001: <做了什么>`
- 最后一个提交标 `closes B-001`
- 有非显然取舍时，在 commit body 写三行：选了什么 / 否决了什么 / 代价

## 禁止

- 禁止 `# TODO: 临时`（要么现在处理，要么记进 `pits/`）
- 禁止注释掉的代码（git 里有）
- 禁止为通过测试而放宽断言
