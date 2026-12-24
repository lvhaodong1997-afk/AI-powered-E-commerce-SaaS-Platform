package cn.iocoder.yudao.module.tk.service.tiktok;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.tk.service.scope.TkDataScopeService;
import cn.iocoder.yudao.module.tk.service.scope.TkUserScope;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.Getter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.Callable;

import static cn.iocoder.yudao.framework.common.exception.enums.GlobalErrorCodeConstants.FORBIDDEN;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;

/** Single-operator, single-node experiment. Never persist a grant into a production account. */
@Service
public class TkTiktokDualAuthTestService {
    public static final String PREFIX = "pair_";
    private static final String CALLBACK = "/admin-api/tk/tiktok-auth/callback";
    private static final String B_SCOPES = "user.info.basic,video.publish,video.upload";
    private static final String A_SCOPES = "user.info.basic,video.list";
    private static final long LIFETIME = 30 * 60_000L;
    private final TkTiktokApiClient api;
    private final TkTiktokTokenCipher cipher;
    private final TkDataScopeService scopes;
    private final long tenantId;
    private final long userId;
    private final long configTenantId;
    private final Clock clock;
    private volatile Run active;

    @org.springframework.beans.factory.annotation.Autowired
    public TkTiktokDualAuthTestService(TkTiktokApiClient api, TkTiktokTokenCipher cipher, TkDataScopeService scopes,
            @Value("${tk.tiktok.dual-test.tenant-id:0}") long tenantId,
            @Value("${tk.tiktok.dual-test.user-id:0}") long userId,
            @Value("${tk.tiktok.dual-test.config-tenant-id:0}") long configTenantId) {
        this(api, cipher, scopes, tenantId, userId, configTenantId, Clock.systemUTC());
    }

    TkTiktokDualAuthTestService(TkTiktokApiClient api, TkTiktokTokenCipher cipher, TkDataScopeService scopes,
                               long tenantId, long userId, long configTenantId, Clock clock) {
        this.api = api;
        this.cipher = cipher;
        this.scopes = scopes;
        this.tenantId = tenantId;
        this.userId = userId;
        this.configTenantId = configTenantId;
        this.clock = clock;
    }

    public boolean available() {
        if (tenantId <= 0 || userId <= 0 || configTenantId <= 0) return false;
        TkUserScope scope = scopes.getCurrentScope();
        return scope.isTenantAdmin() && Objects.equals(scope.getTenantId(), tenantId)
                && Objects.equals(scope.getUserId(), userId);
    }

    // Only app credentials and the token cipher belong to the configured platform tenant.
    private <T> T withAppConfig(Callable<T> operation) {
        return TenantUtils.execute(configTenantId, operation);
    }

    private void guard() {
        if (!available()) throw exception(FORBIDDEN);
    }

    private static String random() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private static class Run {
        final String id = random();
        final String callback;
        final long expires;
        String ticket = random(), browser, state, bToken, aToken, bName, aName, publishId, videoId;
        String phase = "WAITING", note;
        boolean bGranted, aGranted;
        Long views;
        long lastCheck;

        Run(String callback, long expires) {
            this.callback = callback;
            this.expires = expires;
        }

        void finish(String phase, String message) {
            this.phase = phase;
            note = message;
            ticket = browser = state = bToken = aToken = null;
        }
    }

    @Getter
    public static class Status {
        private final String id, phase, note, publisherName, statsName, videoId, qrUrl;
        private final boolean publisherGranted, statsGranted;
        private final Long views;
        private final long remainingSeconds;

        private Status(Run r, long now, boolean initial) {
            id = r.id;
            phase = r.phase;
            note = r.note;
            publisherGranted = r.bGranted;
            statsGranted = r.aGranted;
            publisherName = r.bName;
            statsName = r.aName;
            videoId = r.videoId;
            views = r.views;
            remainingSeconds = Math.max(0, (r.expires - now) / 1000);
            qrUrl = initial ? r.callback.substring(0, r.callback.lastIndexOf('/')) + "/dual-test/phone#" + r.ticket : null;
        }
    }

    public synchronized Status start() {
        guard();
        TkTiktokApiClient b = api.forChannel("B");
        String callback = withAppConfig(api::getRedirectUri);
        if (!withAppConfig(api::isConfigured) || !b.isConfigured() || callback == null || !callback.equals(b.getRedirectUri())
                || !callback.matches("https://[a-zA-Z0-9.-]+(:[0-9]+)?" + CALLBACK)) {
            throw invalidParamException("两个应用必须配置独立凭据和相同的 HTTPS 普通授权回调");
        }
        Run previous = active;
        if (previous != null) {
            synchronized (previous) {
                if ("UPLOADING".equals(previous.phase) && live(previous)) throw invalidParamException("测试草稿正在上传");
                previous.finish("CLOSED", null);
            }
        }
        Run run = new Run(callback, clock.millis() + LIFETIME);
        active = run;
        return new Status(run, clock.millis(), true);
    }

    private boolean live(Run r) {
        return r == active && clock.millis() < r.expires;
    }

    @Scheduled(fixedDelay = 60000)
    public synchronized void expire() {
        Run r = active;
        if (r != null && !live(r)) {
            synchronized (r) { r.finish("EXPIRED", null); }
            active = null;
        }
    }

    public synchronized void close(String id) {
        guard();
        Run r = active;
        if (r != null && r.id.equals(id)) {
            synchronized (r) { r.finish("CLOSED", null); }
            active = null;
        }
    }

    public Status status(String id) {
        guard();
        Run r = active;
        if (r == null || !r.id.equals(id)) return null;
        synchronized (r) { return live(r) ? new Status(r, clock.millis(), false) : null; }
    }

    private String consent(Run r, boolean publishing) {
        TkTiktokApiClient client = publishing ? api.forChannel("B") : api;
        r.state = PREFIX + random();
        r.phase = publishing ? "B" : "A";
        return UriComponentsBuilder.fromHttpUrl("https://www.tiktok.com/v2/auth/authorize/")
                .queryParam("client_key", withAppConfig(client::getClientKey)).queryParam("response_type", "code")
                .queryParam("scope", publishing ? B_SCOPES : A_SCOPES).queryParam("redirect_uri", r.callback)
                .queryParam("state", r.state).build().encode().toUriString();
    }

    public String begin(String ticket, String browser) {
        Run r = active;
        if (r == null || StrUtil.hasBlank(ticket, browser)) return null;
        synchronized (r) {
            if (!live(r) || !ticket.equals(r.ticket) || !"WAITING".equals(r.phase)) return null;
            r.ticket = null;
            r.browser = browser;
            return TenantUtils.execute(tenantId, () -> consent(r, true));
        }
    }

    public enum Outcome { INVALID, FAILED, DECLINED, NEXT, COMPLETE }

    @Getter
    @lombok.AllArgsConstructor
    public static class Step {
        private final Outcome outcome;
        private final String redirect;
    }

    public Step callback(String state, String browser, String code, String error) {
        Run r = active;
        Step invalid = new Step(Outcome.INVALID, null);
        if (r == null || StrUtil.hasBlank(state, browser)) return invalid;
        boolean publishing;
        synchronized (r) {
            if (!live(r) || !state.equals(r.state) || !browser.equals(r.browser)) return invalid;
            publishing = "B".equals(r.phase);
            r.state = null;
            if (StrUtil.isNotBlank(error) || StrUtil.isBlank(code)) {
                boolean declined = "access_denied".equals(error);
                r.finish(declined ? "DECLINED" : "FAILED", (publishing ? "B 发布" : "A 统计")
                        + (declined ? "授权已取消" : "未返回授权码，请检查应用回调和权限"));
                return new Step(declined ? Outcome.DECLINED : Outcome.FAILED, null);
            }
            r.phase = publishing ? "B_CHECK" : "A_CHECK";
        }
        try {
            return TenantUtils.execute(tenantId, () -> exchange(r, publishing, code));
        } catch (RuntimeException ex) {
            synchronized (r) {
                if (!live(r)) return invalid;
                r.finish("FAILED", publishing ? "B 发布授权或身份校验失败" : "A 统计授权或身份校验失败");
                return new Step(Outcome.FAILED, null);
            }
        }
    }

    private Step exchange(Run r, boolean publishing, String code) {
        TkTiktokApiClient client = publishing ? api.forChannel("B") : api;
        JsonNode response = withAppConfig(() -> client.exchangeCode(code, r.callback, null));
        JsonNode data = response.hasNonNull("access_token") ? response : response.path("data");
        String token = data.path("access_token").asText("");
        String openId = data.path("open_id").asText("");
        if (StrUtil.hasBlank(token, openId)) throw new IllegalStateException();
        List<String> granted = Arrays.asList(data.path("scope").asText("").split("[,\\s]+"));
        for (String required : (publishing ? B_SCOPES : A_SCOPES).split(",")) {
            if (!granted.contains(required)) {
                synchronized (r) {
                    if (live(r)) r.finish("FAILED", (publishing ? "B" : "A") + " 未确认授权 " + required);
                }
                return new Step(Outcome.FAILED, null);
            }
        }
        TkTiktokApiClient.UserInfo user = client.queryBasicIdentity(token);
        if (!user.isSuccess() || !openId.equals(user.getOpenId())) throw new IllegalStateException();
        String encrypted = withAppConfig(() -> cipher.encrypt(token));
        synchronized (r) {
            if (!live(r)) return new Step(Outcome.INVALID, null);
            if (publishing) {
                r.bName = user.getDisplayName();
                r.bToken = encrypted;
                r.bGranted = true;
                return new Step(Outcome.NEXT, consent(r, false));
            }
            r.aName = user.getDisplayName();
            r.aToken = encrypted;
            r.aGranted = true;
            r.browser = null;
            r.phase = "READY";
            return new Step(Outcome.COMPLETE, null);
        }
    }

    private Run requireRun(String id) {
        guard();
        Run r = active;
        if (r == null || !r.id.equals(id) || !live(r)) throw invalidParamException("测试已结束，请重新扫码");
        return r;
    }

    // Only the upload-to-inbox API is allowed. This test never calls Direct Post.
    public Status draft(String id, MultipartFile file, boolean confirmed) {
        Run r = requireRun(id);
        if (!confirmed || file == null || file.isEmpty() || file.getSize() > 8 * 1024 * 1024
                || !"video/mp4".equalsIgnoreCase(file.getContentType())) {
            throw invalidParamException("请确认发送并选择不超过 8 MB 的 MP4 视频");
        }
        byte[] bytes;
        try { bytes = file.getBytes(); } catch (java.io.IOException e) { throw invalidParamException("视频读取失败"); }
        if (bytes.length < 12 || bytes[4] != 'f' || bytes[5] != 't' || bytes[6] != 'y' || bytes[7] != 'p') {
            throw invalidParamException("无法识别 MP4 文件");
        }
        String encrypted;
        synchronized (r) {
            if (!live(r) || !"READY".equals(r.phase)) throw invalidParamException("本次测试不可重复发送草稿");
            r.phase = "UPLOADING";
            encrypted = r.bToken;
        }
        try {
            TkTiktokApiClient b = api.forChannel("B");
            Map<String, Object> source = new HashMap<>();
            source.put("source", "FILE_UPLOAD");
            source.put("video_size", bytes.length);
            source.put("chunk_size", bytes.length);
            source.put("total_chunk_count", 1);
            TkTiktokApiClient.PublishResult init = b.initVideoPost(withAppConfig(() -> cipher.decrypt(encrypted)), "UPLOAD_TO_INBOX",
                    Collections.singletonMap("source_info", source));
            if (!init.isSuccess() || StrUtil.hasBlank(init.getPublishId(), init.getUploadUrl())
                    || !"https".equalsIgnoreCase(URI.create(init.getUploadUrl()).getScheme())) throw new IllegalStateException();
            if (!live(r)) return null;
            b.uploadVideoChunks(init.getUploadUrl(), bytes, bytes.length, 1);
            synchronized (r) {
                if (!live(r)) return null;
                r.publishId = init.getPublishId();
                r.phase = "PENDING";
                r.note = "已发送到 B 账号收件箱，等待你在 TikTok 完成公开发布";
            }
        } catch (RuntimeException ex) {
            synchronized (r) { r.finish("FAILED", "草稿发送未确认，请先核对 TikTok 收件箱，避免重复发送"); }
        }
        return status(id);
    }

    public Status verify(String id) {
        Run r = requireRun(id);
        String b, a;
        synchronized (r) {
            if (!live(r) || !"PENDING".equals(r.phase)) throw invalidParamException("暂无待核验的测试作品");
            if (clock.millis() - r.lastCheck < 10000) throw invalidParamException("请稍后再核验");
            r.lastCheck = clock.millis();
            r.phase = "CHECKING";
            b = r.bToken;
            a = r.aToken;
        }
        String message;
        try {
            TkTiktokApiClient.PostStatusResult post = api.forChannel("B").fetchPostStatusOnce(
                    withAppConfig(() -> cipher.decrypt(b)), r.publishId);
            if (!post.isSuccess()) {
                message = "B 发布状态查询失败，请稍后再试";
            } else if ("FAILED".equals(post.getStatus())) {
                synchronized (r) { r.finish("FAILED", "TikTok 报告测试作品发布失败"); }
                return status(id);
            } else if (post.getPublicPostIds() == null || post.getPublicPostIds().isEmpty()) {
                message = "B 尚未返回公开作品 ID，请确认已公开发布并等待审核";
            } else {
                List<String> ids = post.getPublicPostIds();
                TkTiktokApiClient.VideoQueryResult result = api.queryVideoShareUrl(withAppConfig(() -> cipher.decrypt(a)), ids);
                message = result.isSuccess() ? "A 暂未查到 B 的公开作品，请稍后重试并核对两个账号" : "A 视频查询失败，请检查 video.list 授权";
                if (result.isSuccess()) {
                    for (TkTiktokApiClient.VideoInfo item : result.getVideos()) {
                        if (StrUtil.isBlank(item.getId()) || !ids.contains(item.getId())) continue;
                        if (item.getViewCount() == null) {
                            message = "作品 ID 已匹配，但尚未返回播放量";
                            continue;
                        }
                        synchronized (r) {
                            if (!live(r)) return null;
                            r.videoId = item.getId();
                            r.views = item.getViewCount();
                            r.finish("VERIFIED", "A 已查到 B 的同一条公开作品和播放量");
                        }
                        return status(id);
                    }
                }
            }
        } catch (RuntimeException ex) {
            message = "TikTok 查询暂不可用，请稍后重试";
        }
        synchronized (r) {
            if (!live(r)) return null;
            r.note = message;
            r.phase = "PENDING";
        }
        return status(id);
    }
}
