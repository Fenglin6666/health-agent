package com.health.agent.platform.feedback;

import com.health.agent.platform.SessionStore;
import com.health.agent.platform.api.ApiErrors;
import com.health.agent.platform.identity.RequestIdentity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 回答反馈入口：写入 message_feedback，供 ops 按 rating=down 导出 badcase。
 */
@RestController
@RequestMapping("/api/v1/feedback")
public class FeedbackController {

    private final FeedbackRepository repo;
    private final SessionStore sessions;
    private final RequestIdentity identity;

    public FeedbackController(FeedbackRepository repo, SessionStore sessions, RequestIdentity identity) {
        this.repo = repo;
        this.sessions = sessions;
        this.identity = identity;
    }

    public record Request(
            String sessionId,
            Integer turn,
            String agent,
            String rating,
            String reason,
            String comment
    ) {
    }

    @PostMapping
    public Map<String, Object> submit(
            @RequestBody Request req,
            @RequestHeader(value = "Authorization", required = false) String auth) {

        RequestIdentity.Caller who = identity.caller(auth);

        // 校验顺序刻意是参数 → 归属 → 落库：先 400 挡格式，再 404 挡越权，
        // 反过来会出现"参数非法但已写入"的脏数据
        if (req.sessionId() == null || req.sessionId().isBlank()) {
            throw new ApiErrors.BadRequest("sessionId is required");
        }
        if (req.turn() == null || req.turn() < 1) {
            throw new ApiErrors.BadRequest("turn must be >= 1");
        }
        if (!Feedback.validRating(req.rating())) {
            throw new ApiErrors.BadRequest("rating must be up / down / report");
        }
        // 点踩必须说清为什么，否则这条反馈没法用于归因
        if (Feedback.DOWN.equals(req.rating()) && (req.reason() == null || req.reason().isBlank())) {
            throw new ApiErrors.BadRequest("reason is required when rating=down");
        }

        sessions.find(req.sessionId(), who.tenantId(), who.userId()).orElseThrow(
                () -> new ApiErrors.NotFound("session not found: " + req.sessionId()));

        repo.upsert(new Feedback(who.tenantId(), req.sessionId(), req.turn(),
                req.agent(), req.rating(), req.reason(), req.comment()));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        return out;
    }
}
