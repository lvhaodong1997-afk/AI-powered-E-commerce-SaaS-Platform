package cn.iocoder.yudao.module.tk.service.tiktok;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.tk.service.scope.TkDataScopeService;
import cn.iocoder.yudao.module.tk.service.scope.TkUserScope;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Getter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.MultiValueMap;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.Callable;

import static cn.iocoder.yudao.framework.common.exception.enums.GlobalErrorCodeConstants.FORBIDDEN;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;

/** Single-node, one operator. The encrypted test session is never a production account or task. */
@Service
public class TkTiktokDualAuthTestService {
    private static final String B_SCOPES = "user.info.basic,video.publish,video.upload";
    private static final String A_SCOPES = "user.info.basic,video.list";
    private static final long LIFETIME = 30 * 60_000L;
    private static final ObjectMapper JSON = new ObjectMapper();
    private final TkTiktokApiClient api;
    private final TkTiktokTokenCipher cipher;
    private final TkDataScopeService scopes;
    private final StringRedisTemplate redis;
    private final long tenantId, userId, configTenantId;
    private final String cacheKey;
    private final Clock clock;

    @Autowired
    public TkTiktokDualAuthTestService(TkTiktokApiClient api, TkTiktokTokenCipher cipher, TkDataScopeService scopes,
            StringRedisTemplate redis, @Value("${tk.tiktok.dual-test.tenant-id:0}") long tenantId,
            @Value("${tk.tiktok.dual-test.user-id:0}") long userId,
            @Value("${tk.tiktok.dual-test.config-tenant-id:0}") long configTenantId) {
        this(api, cipher, scopes, redis, tenantId, userId, configTenantId, Clock.systemUTC());
    }

    TkTiktokDualAuthTestService(TkTiktokApiClient api, TkTiktokTokenCipher cipher, TkDataScopeService scopes,
            StringRedisTemplate redis, long tenantId, long userId, long configTenantId, Clock clock) {
        this.api = api;
        this.cipher = cipher;
        this.scopes = scopes;
        this.redis = redis;
        this.tenantId = tenantId;
        this.userId = userId;
        this.configTenantId = configTenantId;
        this.cacheKey = "tk:dual-test:v1:" + configTenantId + ":" + tenantId + ":" + userId;
        this.clock = clock;
    }

    public boolean available() {
        if (tenantId <= 0 || userId <= 0 || configTenantId <= 0) return false;
        TkUserScope scope = scopes.getCurrentScope();
        return scope.isTenantAdmin() && Objects.equals(scope.getTenantId(), tenantId)
                && Objects.equals(scope.getUserId(), userId);
    }

    private <T> T withAppConfig(Callable<T> operation) {
        return TenantUtils.execute(configTenantId, operation);
    }

    private static String random() { return UUID.randomUUID().toString().replace("-", ""); }

    private static class Grant {
        public String openId, access, refresh;
        public long accessUntil, refreshUntil;
    }

    private static class Run {
        public String id, owner, phase, note, aKey, bKey, aName, bName, publishId, videoId;
        public String qrUrl, qrToken, ticket, state;
        public long expires, qrExpires, nextPoll, nextCheck;
        public boolean scanned;
        public Grant publisher, stats;
        public Long views;

        void clearQr() {
            qrUrl = qrToken = ticket = state = null;
            scanned = false;
        }

        void retry(String reason) {
            clearQr();
            phase = "RETRY";
            note = reason;
        }

        void finish(String phase, String message) {
            clearQr();
            this.phase = phase;
            note = message;
            publisher = stats = null;
        }
    }

    @Getter
    public static class Status {
        private final String id, phase, note, publisherName, statsName, videoId, qrUrl;
        private final boolean publisherGranted, statsGranted, scanned;
        private final Long views;
        private final long remainingSeconds, qrRemainingSeconds;

        private Status(Run r, long now) {
            id = r.id;
            phase = r.phase;
            note = r.note;
            publisherGranted = r.bName != null;
            statsGranted = r.aName != null;
            publisherName = r.bName;
            statsName = r.aName;
            videoId = r.videoId;
            views = r.views;
            remainingSeconds = Math.max(0, (r.expires - now) / 1000);
            qrRemainingSeconds = r.qrUrl == null ? 0 : Math.max(0, (r.qrExpires - now) / 1000);
            scanned = r.scanned;
            qrUrl = r.qrUrl;
        }
    }

    private Run load() {
        if (!available()) throw exception(FORBIDDEN);
        String stored = redis.opsForValue().get(cacheKey);
        if (stored == null) return null;
        if (!stored.startsWith("aesgcm:")) throw exception(FORBIDDEN);
        Run r;
        try {
            r = JSON.readValue(withAppConfig(() -> cipher.decrypt(stored)), Run.class);
        } catch (IOException | RuntimeException e) {
            throw invalidParamException("测试凭证不可用，请等待测试缓存到期");
        }
        if (!cacheKey.equals(r.owner)) throw exception(FORBIDDEN);
        if (clock.millis() >= r.expires) {
            redis.delete(cacheKey);
            return null;
        }
        return r;
    }

    private Status save(Run r) {
        String encrypted = withAppConfig(() -> cipher.encrypt(JSON.writeValueAsString(r)));
        long remaining = r.expires - clock.millis();
        if (remaining <= 0) {
            redis.delete(cacheKey);
            return null;
        }
        redis.opsForValue().set(cacheKey, encrypted, Duration.ofMillis(remaining));
        return new Status(r, clock.millis());
    }

    private Run require(String id, String phase) {
        Run r = load();
        if (r == null || !r.id.equals(id) || !phase.equals(r.phase)) throw invalidParamException("测试已结束或步骤已更新");
        return r;
    }

    public synchronized Status start() {
        Run current = load();
        if (current != null && !"FAILED".equals(current.phase) && !"VERIFIED".equals(current.phase)) {
            return snapshot(current);
        }
        TkTiktokApiClient b = api.forChannel("B");
        Run r = new Run();
        r.aKey = withAppConfig(api::getClientKey);
        r.bKey = b.getClientKey();
        if (StrUtil.hasBlank(r.aKey, r.bKey) || r.aKey.equals(r.bKey) || !withAppConfig(api::isConfigured) || !b.isConfigured()) {
            throw invalidParamException("两个应用必须配置独立凭据");
        }
        r.id = random();
        r.owner = cacheKey;
        r.expires = clock.millis() + LIFETIME;
        issue(r);
        return save(r);
    }

    public synchronized void close(String id) {
        Run r = load();
        if (r != null && r.id.equals(id)) redis.delete(cacheKey);
    }

    public synchronized Status retry(String id) {
        Run r = require(id, "RETRY");
        issue(r);
        return save(r);
    }

    private TkTiktokApiClient client(Run r, boolean publishing) {
        TkTiktokApiClient client = publishing ? api.forChannel("B") : api;
        if (!Objects.equals(publishing ? r.bKey : r.aKey, withAppConfig(client::getClientKey))) {
            throw new IllegalStateException("App changed");
        }
        return client;
    }

    private void issue(Run r) {
        boolean publishing = r.publisher == null;
        String channel = publishing ? "B" : "A";
        r.clearQr();
        r.state = random();
        r.ticket = random();
        try {
            TkTiktokApiClient client = client(r, publishing);
            JsonNode qr = withAppConfig(() -> client.createQrCode(r.state, publishing ? B_SCOPES : A_SCOPES));
            String url = qr.path("scan_qrcode_url").asText("");
            String token = qr.path("token").asText("");
            URI uri = URI.create(url);
            // TikTok Login Kit returns an in-app deep link, not a browser login URL.
            String signed = TkTiktokAuthServiceImpl.applyClientTicket(url, r.ticket);
            MultiValueMap<String, String> params = UriComponentsBuilder.fromUriString(signed).build(true).getQueryParams();
            if (qr.hasNonNull("error") || StrUtil.isBlank(token) || !"aweme".equalsIgnoreCase(uri.getScheme())
                    || !"authorize".equalsIgnoreCase(uri.getRawAuthority()) || !uri.getRawPath().isEmpty()
                    || uri.getFragment() != null || !Collections.singletonList(publishing ? r.bKey : r.aKey).equals(params.get("client_key"))
                    || !Collections.singletonList(r.ticket).equals(params.get("client_ticket"))) {
                r.retry(channel + " 二维码创建失败，请检查应用扫码权限");
                return;
            }
            r.qrUrl = signed;
            r.qrToken = token;
            long seconds = Math.min(180, Math.max(1, qr.path("expires_in").asLong(180)));
            r.qrExpires = Math.min(r.expires, clock.millis() + seconds * 1000);
            r.nextPoll = clock.millis() + 2000;
            r.phase = channel;
            r.note = null;
        } catch (RuntimeException e) {
            r.retry(channel + " 二维码暂不可用，请重试");
        }
    }

    private Status snapshot(Run r) {
        if (r.qrUrl != null && clock.millis() >= r.qrExpires) {
            r.retry(r.phase + " 二维码已过期");
            return save(r);
        }
        // A restart after the upload fence must never cause another automatic upload.
        if ("UPLOADING".equals(r.phase)) {
            r.finish("FAILED", "上传结果未知，请先核对 TikTok 收件箱，避免重复发送");
            return save(r);
        }
        return new Status(r, clock.millis());
    }

    public synchronized Status status(String id) {
        Run r = load();
        if (r == null || !r.id.equals(id)) return null;
        long now = clock.millis();
        if (r.qrUrl == null || now < r.nextPoll || now >= r.qrExpires) return snapshot(r);
        r.nextPoll = now + 2000;
        boolean publishing = "B".equals(r.phase);
        try {
            TkTiktokApiClient client = client(r, publishing);
            JsonNode result = withAppConfig(() -> client.checkQrCode(r.qrToken));
            String status = result.path("status").asText("").toLowerCase(Locale.ROOT);
            String ticket = result.path("client_ticket").asText("");
            if (result.hasNonNull("error") || clock.millis() >= r.qrExpires) {
                r.retry(r.phase + " 二维码不可用，请重新扫码");
            } else if ((!ticket.isEmpty() || "confirmed".equals(status) || "scanned".equals(status)) && !r.ticket.equals(ticket)) {
                r.retry("扫码凭据不匹配，请重新扫码");
            } else if ("confirmed".equals(status)) {
                exchange(r, client, result, publishing);
            } else if ("scanned".equals(status) || "new".equals(status) || "waiting".equals(status)) {
                r.scanned = "scanned".equals(status);
            } else {
                r.retry(r.phase + ("expired".equals(status) ? " 二维码已过期" : " 授权未完成，请重试"));
            }
        } catch (RuntimeException e) {
            r.retry(r.phase + " 扫码或授权校验失败，请重试");
        }
        return save(r);
    }

    private static String missingScope(String scopes, boolean publishing) {
        List<String> granted = Arrays.asList(StrUtil.nullToEmpty(scopes).split("[,\\s]+"));
        for (String required : (publishing ? B_SCOPES : A_SCOPES).split(",")) {
            if (!granted.contains(required)) return required;
        }
        return null;
    }

    private void exchange(Run r, TkTiktokApiClient client, JsonNode result, boolean publishing) {
        String redirect = result.path("redirect_uri").asText("");
        String state = redirect.isEmpty() ? null : UriComponentsBuilder.fromUriString(redirect).build().getQueryParams().getFirst("state");
        String code = TkTiktokAuthServiceImpl.extractQrAuthCode(result);
        if (StrUtil.isBlank(code) || (state != null && !r.state.equals(state))
                || (result.hasNonNull("state") && !r.state.equals(result.path("state").asText()))) {
            r.retry("扫码结果不匹配，请重新扫码");
            return;
        }
        TkTiktokApiClient.TokenRefreshResult data = TkTiktokApiClient.parseTokenRefresh(
                withAppConfig(() -> client.exchangeCode(code, null, null)));
        String missing = missingScope(data.getScopes(), publishing);
        if (!data.isSuccess() || StrUtil.isBlank(data.getOpenId())) throw new IllegalStateException();
        if (missing != null) {
            r.retry(r.phase + " 未确认授权 " + missing);
            return;
        }
        TkTiktokApiClient.UserInfo user = client.queryBasicIdentity(data.getAccessToken());
        if (!user.isSuccess() || !data.getOpenId().equals(user.getOpenId())) throw new IllegalStateException();
        Grant grant = new Grant();
        grant.openId = data.getOpenId();
        update(grant, data);
        r.clearQr();
        if (publishing) {
            r.publisher = grant;
            r.bName = StrUtil.nullToEmpty(user.getDisplayName());
            issue(r);
        } else {
            r.stats = grant;
            r.aName = StrUtil.nullToEmpty(user.getDisplayName());
            r.phase = "READY";
            r.note = "两次授权已完成，尚未验证是否为同一账号";
        }
    }

    private void update(Grant grant, TkTiktokApiClient.TokenRefreshResult data) {
        if (StrUtil.isBlank(data.getAccessToken()) || data.getAccessTokenExpiresIn() == null
                || data.getAccessTokenExpiresIn() <= 0) throw new IllegalStateException();
        if (StrUtil.isNotBlank(data.getRefreshToken())) grant.refresh = data.getRefreshToken();
        if (data.getRefreshTokenExpiresIn() != null && data.getRefreshTokenExpiresIn() > 0) {
            grant.refreshUntil = clock.millis() + data.getRefreshTokenExpiresIn() * 1000L;
        }
        if (StrUtil.isBlank(grant.refresh) || grant.refreshUntil <= clock.millis()) throw new IllegalStateException();
        grant.access = data.getAccessToken();
        grant.accessUntil = clock.millis() + data.getAccessTokenExpiresIn() * 1000L;
    }

    // Refresh on use, only through the original application. Persist token rotation before any side effect.
    private String access(Run r, boolean publishing, TkTiktokApiClient client) {
        Grant grant = publishing ? r.publisher : r.stats;
        if (grant.accessUntil - clock.millis() > 60000) return grant.access;
        if (grant.refreshUntil <= clock.millis()) throw new IllegalStateException();
        TkTiktokApiClient.TokenRefreshResult data = withAppConfig(() -> client.refreshAccessToken(grant.refresh));
        if (!data.isSuccess() || !grant.openId.equals(data.getOpenId()) || missingScope(data.getScopes(), publishing) != null) {
            throw new IllegalStateException();
        }
        update(grant, data);
        if (save(r) == null) throw new IllegalStateException();
        return grant.access;
    }

    public synchronized Status draft(String id, MultipartFile file, boolean confirmed) {
        Run r = require(id, "READY");
        if (!confirmed || file == null || file.isEmpty() || file.getSize() > 8 * 1024 * 1024
                || !"video/mp4".equalsIgnoreCase(file.getContentType())) {
            throw invalidParamException("请确认发送并选择不超过 8 MB 的 MP4 视频");
        }
        byte[] bytes;
        try { bytes = file.getBytes(); } catch (IOException e) { throw invalidParamException("视频读取失败"); }
        if (bytes.length < 12 || bytes[4] != 'f' || bytes[5] != 't' || bytes[6] != 'y' || bytes[7] != 'p') {
            throw invalidParamException("无法识别 MP4 文件");
        }
        TkTiktokApiClient b;
        String token;
        try {
            b = client(r, true);
            token = access(r, true, b);
        } catch (RuntimeException e) {
            r.finish("FAILED", "B 发布凭证校验失败，未发送草稿");
            return save(r);
        }
        r.phase = "UPLOADING";
        if (save(r) == null) return null;
        try {
            Map<String, Object> source = new HashMap<>();
            source.put("source", "FILE_UPLOAD");
            source.put("video_size", bytes.length);
            source.put("chunk_size", bytes.length);
            source.put("total_chunk_count", 1);
            TkTiktokApiClient.PublishResult init = b.initVideoPost(token, "UPLOAD_TO_INBOX",
                    Collections.singletonMap("source_info", source));
            if (!init.isSuccess() || StrUtil.hasBlank(init.getPublishId(), init.getUploadUrl())
                    || !"https".equalsIgnoreCase(URI.create(init.getUploadUrl()).getScheme())
                    || clock.millis() >= r.expires) throw new IllegalStateException();
            b.uploadVideoChunks(init.getUploadUrl(), bytes, bytes.length, 1);
            r.publishId = init.getPublishId();
            r.phase = "PENDING";
            r.note = "已发送到 B 账号收件箱，等待你在 TikTok 完成公开发布";
        } catch (RuntimeException ex) {
            r.finish("FAILED", "草稿发送未确认，请先核对 TikTok 收件箱，避免重复发送");
        }
        return save(r);
    }

    public synchronized Status verify(String id) {
        Run r = require(id, "PENDING");
        if (clock.millis() < r.nextCheck) throw invalidParamException("请稍后再核验");
        r.nextCheck = clock.millis() + 10000;
        try {
            TkTiktokApiClient b = client(r, true);
            TkTiktokApiClient.PostStatusResult post = b.fetchPostStatusOnce(access(r, true, b), r.publishId);
            if (!post.isSuccess()) {
                r.note = "B 发布状态查询失败，请稍后再试";
            } else if ("FAILED".equals(post.getStatus())) {
                r.finish("FAILED", "TikTok 报告测试作品发布失败");
            } else if (post.getPublicPostIds() == null || post.getPublicPostIds().isEmpty()) {
                r.note = "B 尚未返回公开作品 ID，请确认已公开发布并等待审核";
            } else {
                checkViews(r, post.getPublicPostIds());
            }
        } catch (RuntimeException ex) {
            r.note = "查询暂不可用，请检查两端授权后重试，不要重复发送草稿";
        }
        return save(r);
    }

    private void checkViews(Run r, List<String> ids) {
        TkTiktokApiClient a = client(r, false);
        TkTiktokApiClient.VideoQueryResult result = a.queryVideoShareUrl(access(r, false, a), ids);
        r.note = result.isSuccess() ? "A 暂未查到 B 的公开作品，请核对两个账号并等待审核" : "A 视频查询失败，请检查 video.list 授权";
        if (!result.isSuccess()) return;
        for (TkTiktokApiClient.VideoInfo item : result.getVideos()) {
            if (StrUtil.isBlank(item.getId()) || !ids.contains(item.getId())) continue;
            if (item.getViewCount() == null) {
                r.note = "作品 ID 已匹配，但尚未返回播放量";
                continue;
            }
            r.videoId = item.getId();
            r.views = item.getViewCount();
            r.finish("VERIFIED", "A 已查到 B 的同一条公开作品和播放量");
            return;
        }
    }
}
