package com.health.agent.llm;

import java.util.regex.Pattern;

/**
 * 识别模型把内部工具调用协议（DSML 标记）漏进正文的情况。
 */
final class ProtocolMarkup {

    /** 容忍空格、全半角竖线、单双竖线：实测退化形态比标准格式多得多。 */
    private static final Pattern DSML = Pattern.compile(
            "<\\s*/?\\s*[|｜]{1,2}\\s*DSML\\s*[|｜]{1,2}",
            Pattern.CASE_INSENSITIVE);

    private ProtocolMarkup() {
    }

    static boolean present(CharSequence text) {
        // prompt 抑制无效——DSML 是 tokenizer 层面模式；只能在出口识别，命中即视为未走通的工具调用。
        return text != null && DSML.matcher(text).find();
    }
}
