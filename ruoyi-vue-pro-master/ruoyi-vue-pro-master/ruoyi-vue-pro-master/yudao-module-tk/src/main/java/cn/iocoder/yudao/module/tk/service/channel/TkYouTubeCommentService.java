package cn.iocoder.yudao.module.tk.service.channel;

import cn.iocoder.yudao.module.tk.dal.dataobject.social.TkSocialAccountDO;
import cn.iocoder.yudao.module.tk.dal.dataobject.social.TkSocialPublishDetailDO;
import cn.iocoder.yudao.module.tk.dal.mysql.social.TkSocialPublishDetailMapper;
import cn.iocoder.yudao.module.tk.service.social.platform.TkSocialPlatformException;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.*;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;
import static cn.iocoder.yudao.module.tk.service.channel.TkChannelProperties.YOUTUBE;

@Service
@RequiredArgsConstructor
public class TkYouTubeCommentService {
    private final TkSocialPublishDetailMapper records;
    private final TkChannelAccountService accounts;
    private final TkYouTubeCommentClient client;
    private final JdbcTemplate jdbc;
    private static final String OWNER = " WHERE tenant_id=? AND company_id=? AND creator=? AND detail_id=?";
    private static final String ID = "[A-Za-z0-9_.-]{1,256}";

    public static class Filters {
        public boolean held;
        public String query, page, threadId;
    }
    public enum Action { POST, REPLY, EDIT, DELETE, APPROVE, REJECT }
    public static class Change {
        public Action action;
        public String requestId, threadId, commentId, text;
        public Filters review;
    }

    @RequiredArgsConstructor
    private static class Target {
        final TkSocialAccountDO account;
        final String video;
    }

    private Target target(long id) {
        TkSocialPublishDetailDO detail = records.selectById(id);
        if (detail == null || !YOUTUBE.equals(detail.getPlatform()) || !"SUCCESS".equals(detail.getStatus())
                || !valid(detail.getExternalPostId(), "[A-Za-z0-9_-]{11}")) throw invalidParamException("没有可管理的 YouTube 作品");
        TkSocialAccountDO account = accounts.owned(YOUTUBE, detail.getSocialAccountId());
        if (!Objects.equals(account.getTenantId(), detail.getTenantId()) || !Objects.equals(account.getCreator(), detail.getCreator())
                || !Objects.equals(account.getCompanyId(), detail.getCompanyId()) || "DELETED".equals(account.getStatus())
                || !valid(account.getExternalAccountId(), "[a-zA-Z0-9_-]{1,128}")) throw invalidParamException("发布频道不可用");
        return new Target(account, detail.getExternalPostId());
    }

    public Map<String, String> authorize(long id) {
        return accounts.authorizeComments(target(id).account.getId());
    }

    private String token(Target target) {
        if (!"AUTHORIZED".equals(target.account.getStatus()) || !TkChannelOAuthClient.commentsGranted(target.account.getScopes())) return null;
        String token = accounts.token(target.account);
        return TkChannelOAuthClient.commentsGranted(target.account.getScopes()) ? token : null;
    }

    private static void validate(Filters f) {
        if ((f.page != null && !valid(f.page, "[a-zA-Z0-9_+/=-]{1,1024}")) || (f.query != null && f.query.length() > 120)
                || (f.threadId != null && !valid(f.threadId, ID))) throw invalidParamException("评论筛选条件不正确");
    }

    public Map<String, Object> list(long id, Filters f) {
        validate(f);
        Target target = target(id);
        try {
            String token = token(target);
            if (token == null) return state("AUTH_REQUIRED");
            JsonNode data;
            String parent = null;
            if (f.threadId == null) {
                data = client.threads(token, target.video, f.held, f.query, f.page);
            } else {
                JsonNode thread = thread(target, token, f.threadId);
                if (thread == null) return state("NOT_FOUND");
                parent = thread.path("topLevelComment").path("id").asText();
                data = client.replies(token, parent, f.page);
            }
            List<Map<String, Object>> items = new ArrayList<>();
            for (JsonNode item : data.path("items")) {
                JsonNode snippet = item.path("snippet");
                boolean top = parent == null;
                if (top ? !belongs(target, snippet) : !parent.equals(snippet.path("parentId").asText())) continue;
                JsonNode comment = top ? snippet.path("topLevelComment") : item;
                if (!valid(comment.path("id").asText(), ID) || !valid(item.path("id").asText(), ID)) continue;
                String threadId = top ? item.path("id").asText() : f.threadId;
                Map<String, Object> row = display(target, threadId, comment);
                row.put("canReply", top && snippet.path("canReply").asBoolean());
                row.put("replyCount", top ? snippet.path("totalReplyCount").asInt() : 0);
                if (top && f.held) {
                    List<Map<String, Object>> pending = new ArrayList<>();
                    for (JsonNode reply : item.path("replies").path("comments")) {
                        if (valid(reply.path("id").asText(), ID) && pendingReply(comment, reply))
                            pending.add(display(target, threadId, reply));
                    }
                    row.put("pendingReplies", pending);
                }
                items.add(row);
            }
            Map<String, Object> result = state("OK");
            result.put("items", items);
            result.put("next", data.path("nextPageToken").asText(null));
            return result;
        } catch (TkSocialPlatformException ex) { return state(error(ex)); }
    }

    private static Map<String, Object> display(Target target, String threadId, JsonNode comment) {
        JsonNode fields = comment.path("snippet");
        boolean mine = mine(target, fields);
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("threadId", threadId);
        row.put("id", comment.path("id").asText());
        row.put("author", fields.path("authorDisplayName").asText("YouTube"));
        String avatar = fields.path("authorProfileImageUrl").asText("");
        if (avatar.matches("https://[a-zA-Z0-9-]+\\.(ggpht|googleusercontent)\\.com/.*")) row.put("avatar", avatar);
        String text = fields.path("textDisplay").asText("");
        row.put("text", mine ? fields.path("textOriginal").asText(text) : text);
        row.put("publishedAt", fields.path("publishedAt").asText(""));
        row.put("likes", fields.path("likeCount").isIntegralNumber() ? fields.path("likeCount").asLong() : null);
        row.put("mine", mine);
        row.put("held", held(fields));
        return row;
    }

    public Map<String, Object> change(long id, Change c) {
        if (c.action == null || !valid(c.requestId, "[a-zA-Z0-9_-]{16,64}")
                || (c.action != Action.POST && (!valid(c.threadId, ID) || !valid(c.commentId, ID))))
            throw invalidParamException("评论操作参数不正确");
        if (c.action == Action.POST || c.action == Action.EDIT || c.action == Action.REPLY) {
            if (c.text == null || c.text.trim().isEmpty() || c.text.length() > 10000) throw invalidParamException("评论需要 1 到 10000 个字符");
            c.text = c.text.trim();
        }
        Target target = target(id);
        TkSocialAccountDO a = target.account;
        String token;
        try {
            token = token(target);
            if (token == null) return state("AUTH_REQUIRED");
            if (c.action != Action.POST && !allowed(target, token, c)) return state("NOT_ALLOWED");
        } catch (TkSocialPlatformException ex) { return state(error(ex)); }

        // Reserve the request before the provider call. Never replay a timed-out write.
        try {
            jdbc.update("INSERT INTO tk_youtube_comment_action (tenant_id,company_id,creator,detail_id,request_id,action_type,outcome) "
                            + "VALUES (?,?,?,?,?,?,'UNKNOWN')", a.getTenantId(), a.getCompanyId(), a.getCreator(), id, c.requestId, c.action.name());
        } catch (DuplicateKeyException duplicate) { return state("DUPLICATE"); }
        String outcome = "OK";
        try {
            switch (c.action) {
                case POST: client.post(token, a.getExternalAccountId(), target.video, c.text); break;
                case REPLY: client.reply(token, c.commentId, c.text); break;
                case EDIT: client.edit(token, c.commentId, c.text); break;
                case DELETE: client.delete(token, c.commentId); break;
                case APPROVE: case REJECT: client.moderate(token, c.commentId, c.action == Action.APPROVE); break;
            }
        } catch (TkSocialPlatformException ex) { outcome = error(ex); }
        try {
            if (jdbc.update("UPDATE tk_youtube_comment_action SET outcome=?" + OWNER + " AND request_id=?", outcome,
                    a.getTenantId(), a.getCompanyId(), a.getCreator(), id, c.requestId) != 1) return state("UNKNOWN");
        } catch (DataAccessException ex) { return state("UNKNOWN"); }
        return state(outcome);
    }

    public List<Map<String, Object>> activity(long id) {
        TkSocialAccountDO a = target(id).account;
        return jdbc.queryForList("SELECT action_type AS action, outcome, CAST(UNIX_TIMESTAMP(create_time) AS DECIMAL(18,0))*1000 AS created "
                + "FROM tk_youtube_comment_action" + OWNER + " ORDER BY id DESC LIMIT 50",
                a.getTenantId(), a.getCompanyId(), a.getCreator(), id);
    }

    // comments.list need not include videoId. Establish video ownership through the thread, then check the parent.
    private boolean allowed(Target t, String token, Change c) {
        // Held replies by other authors are available through commentThreads, not comments.list.
        if (c.review != null) {
            validate(c.review);
            if (c.action != Action.APPROVE && c.action != Action.REJECT) return false;
            JsonNode data = client.threads(token, t.video, true, c.review.query, c.review.page);
            for (JsonNode row : data.path("items")) {
                JsonNode snippet = row.path("snippet");
                if (!c.threadId.equals(row.path("id").asText()) || !belongs(t, snippet)) continue;
                JsonNode top = snippet.path("topLevelComment");
                if (!valid(top.path("id").asText(), ID)) return false;
                if (c.commentId.equals(top.path("id").asText())) return held(top.path("snippet")) && !mine(t, top.path("snippet"));
                for (JsonNode reply : row.path("replies").path("comments")) {
                    if (c.commentId.equals(reply.path("id").asText()) && pendingReply(top, reply)) return !mine(t, reply.path("snippet"));
                }
            }
            return false;
        }
        JsonNode thread = thread(t, token, c.threadId);
        if (thread == null) return false;
        JsonNode item = thread.path("topLevelComment");
        String parent = item.path("id").asText();
        if (c.action == Action.REPLY) return c.commentId.equals(parent) && thread.path("canReply").asBoolean()
                && !held(item.path("snippet"));
        if (!c.commentId.equals(parent)) {
            item = client.find(token, false, c.commentId);
            if (!c.commentId.equals(item.path("id").asText()) || !parent.equals(item.path("snippet").path("parentId").asText())) return false;
        }
        JsonNode fields = item.path("snippet");
        if (c.action == Action.EDIT || c.action == Action.DELETE) return mine(t, fields);
        return !mine(t, fields) && (c.action == Action.REJECT || held(fields));
    }

    private JsonNode thread(Target t, String token, String id) {
        JsonNode row = client.find(token, true, id);
        JsonNode snippet = row.path("snippet");
        return id.equals(row.path("id").asText()) && belongs(t, snippet)
                && valid(snippet.path("topLevelComment").path("id").asText(), ID) ? snippet : null;
    }

    private static boolean belongs(Target t, JsonNode snippet) {
        return t.video.equals(snippet.path("videoId").asText()) && t.account.getExternalAccountId().equals(snippet.path("channelId").asText());
    }
    private static boolean held(JsonNode fields) {
        String status = fields.path("moderationStatus").asText();
        return "heldForReview".equals(status) || "likelySpam".equals(status);
    }
    private static boolean pendingReply(JsonNode top, JsonNode reply) {
        return top.path("id").asText().equals(reply.path("snippet").path("parentId").asText()) && held(reply.path("snippet"));
    }
    private static boolean mine(Target t, JsonNode fields) {
        return t.account.getExternalAccountId().equals(fields.path("authorChannelId").path("value").asText());
    }
    private static boolean valid(String text, String regex) { return text != null && text.matches(regex); }
    private static Map<String, Object> state(String state) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("state", state);
        return result;
    }
    private static String error(TkSocialPlatformException ex) {
        if (ex.isUncertain()) return "UNKNOWN";
        if (ex.isReauthRequired()) return "AUTH_REQUIRED";
        switch (ex.getCode()) {
            case "YOUTUBE_COMMENTS_DISABLED": return "DISABLED";
            case "CHANNEL_HTTP_403": return "FORBIDDEN";
            case "CHANNEL_HTTP_404": return "NOT_FOUND";
            case "CHANNEL_HTTP_429": return "LIMIT";
            default: return "UNAVAILABLE";
        }
    }
}
