package cn.iocoder.yudao.module.tk.service.channel;

import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.tk.dal.dataobject.social.TkSocialAccountDO;
import cn.iocoder.yudao.module.tk.dal.dataobject.social.TkSocialPublishDetailDO;
import cn.iocoder.yudao.module.tk.dal.mysql.social.TkSocialAccountMapper;
import cn.iocoder.yudao.module.tk.dal.mysql.social.TkSocialPublishDetailMapper;
import cn.iocoder.yudao.module.tk.service.social.platform.TkSocialPlatformException;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import javax.annotation.PreDestroy;
import java.io.IOException;
import java.time.*;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;
import static cn.iocoder.yudao.module.tk.service.channel.TkChannelHttp.JSON;
import static cn.iocoder.yudao.module.tk.service.channel.TkChannelProperties.YOUTUBE;

@Service
@RequiredArgsConstructor
@Slf4j
public class TkYouTubeSubscriberService {
    private final TkChannelAccountService accounts;
    private final TkSocialAccountMapper mapper;
    private final TkSocialPublishDetailMapper records;
    private final TkYouTubeSubscriberClient client;
    private final StringRedisTemplate redis;
    private static final ZoneId PACIFIC = ZoneId.of("America/Los_Angeles");
    private final AtomicBoolean scanning = new AtomicBoolean();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "youtube-subscriber-sync");
        thread.setDaemon(true);
        return thread;
    });

    public ObjectNode channel(long id, boolean refresh) {
        return read(accounts.owned(YOUTUBE, id), null, refresh);
    }

    public ObjectNode video(long id, boolean refresh) {
        TkSocialPublishDetailDO detail = records.selectById(id);
        if (detail == null || !YOUTUBE.equals(detail.getPlatform()) || !"SUCCESS".equals(detail.getStatus())
                || detail.getExternalPostId() == null || !detail.getExternalPostId().matches("[A-Za-z0-9_-]{11}"))
            throw invalidParamException("没有可查询的 YouTube 作品");
        TkSocialAccountDO account = accounts.owned(YOUTUBE, detail.getSocialAccountId());
        if (!Objects.equals(detail.getTenantId(), account.getTenantId()) || !Objects.equals(detail.getCompanyId(), account.getCompanyId())
                || !Objects.equals(detail.getCreator(), account.getCreator())) throw invalidParamException("发布频道不可用");
        return read(account, detail.getExternalPostId(), refresh);
    }

    private ObjectNode read(TkSocialAccountDO account, String video, boolean refresh) {
        if (!eligible(account) || !accounts.ready(YOUTUBE)) return state("REAUTH_REQUIRED");
        AtomicReference<ObjectNode> result = new AtomicReference<>();
        TenantUtils.execute(account.getTenantId(), () -> result.set(sync(account, video, refresh)));
        // The owner may have disconnected or switched authorization during a slow report.
        TkSocialAccountDO current = accounts.owned(YOUTUBE, account.getId());
        if (!eligible(current) || !key(current, video).equals(key(account, video))) return state("REAUTH_REQUIRED");
        return result.get().put("accountId", account.getId().toString());
    }

    private boolean eligible(TkSocialAccountDO account) {
        return account != null && YOUTUBE.equals(account.getPlatform()) && "AUTHORIZED".equals(account.getStatus())
                && account.getTenantId() != null && account.getCompanyId() != null && account.getCreator() != null
                && account.getExternalAccountId() != null && account.getExternalAccountId().matches("[A-Za-z0-9_-]{1,128}");
    }

    private static String key(TkSocialAccountDO a, String video) {
        return "tk:yt:subscribers:v1:" + a.getTenantId() + ":" + a.getCompanyId() + ":" + a.getCreator() + ":" + a.getId()
                + ":" + a.getExternalAccountId() + ":" + a.getLastAuthTime() + ":" + TkChannelOAuthClient.analyticsGranted(a.getScopes())
                + (video == null ? ":channel" : ":video:" + video);
    }

    private ObjectNode sync(TkSocialAccountDO a, String video, boolean refresh) {
        String key = key(a, video);
        LocalDate end = LocalDate.now(PACIFIC).minusDays(1);
        try {
            String saved = redis.opsForValue().get(key);
            ObjectNode cached = saved == null ? null : (ObjectNode) JSON.readTree(saved);
            if (cached != null && !refresh && (!TkChannelOAuthClient.analyticsGranted(a.getScopes())
                    || end.toString().equals(cached.path("end").asText()))) return cached;
            // One outstanding request per channel/record. No token or raw Google response is cached.
            if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key + ":busy", "1", Duration.ofMinutes(3))))
                return cached == null ? state("SYNCING") : cached.put("throttled", true);
            ObjectNode data = fetch(a, video, end).put("end", end.toString());
            boolean retry = !"OK".equals(data.path("state").asText()) || "UNAVAILABLE".equals(data.path("report").path("state").asText());
            redis.opsForValue().set(key(a, video), data.toString(), retry ? Duration.ofMinutes(15) : Duration.ofHours(6));
            if (video == null) log.info("YouTube channel sync: state={}, subscribers={}, views={}, videos={}, analytics={}",
                    data.path("state").asText(), data.path("totals").has("subscriberCount"), data.path("totals").has("viewCount"),
                    data.path("totals").has("videoCount"), data.path("report").path("state").asText("SKIPPED"));
            if (refresh || retry) redis.expire(key + ":busy", Duration.ofSeconds(45));
            else redis.delete(key + ":busy");
            return data;
        } catch (IOException | RuntimeException ex) {
            log.warn("YouTube subscriber sync unavailable: account={}, reason={}", a.getId(), ex.getClass().getSimpleName());
            return state("UNAVAILABLE");
        }
    }

    private ObjectNode fetch(TkSocialAccountDO account, String video, LocalDate end) {
        ObjectNode data = state("OK");
        try {
            if (video != null && !TkChannelOAuthClient.analyticsGranted(account.getScopes()))
                return data.set("report", state("AUTH_REQUIRED"));
            String token = accounts.statisticsToken(account);
            if (video == null) data.set("totals", client.totals(token, account.getExternalAccountId()));
            if (!TkChannelOAuthClient.analyticsGranted(account.getScopes())) data.set("report", state("AUTH_REQUIRED"));
            else {
                try {
                    data.set("report", client.daily(token, account.getExternalAccountId(), video, end));
                } catch (RuntimeException ex) {
                    data.set("report", state(failure(ex)));
                }
            }
            return data.put("syncedAt", Instant.now().toString());
        } catch (RuntimeException ex) {
            return state(failure(ex));
        }
    }

    private static String failure(RuntimeException ex) {
        if (ex instanceof TkSocialPlatformException) {
            TkSocialPlatformException error = (TkSocialPlatformException) ex;
            if (error.isReauthRequired()) return "REAUTH_REQUIRED";
            if ("CHANNEL_HTTP_403".equals(error.getCode())) return "NOT_PERMITTED";
        }
        return "UNAVAILABLE";
    }

    private static ObjectNode state(String value) { return JSON.createObjectNode().put("state", value); }

    @Scheduled(initialDelay = 30000, fixedDelay = 60000)
    public void schedule() {
        if (!accounts.ready(YOUTUBE) || !scanning.compareAndSet(false, true)) return;
        worker.execute(() -> {
            try { scan(); }
            catch (RuntimeException ex) { log.warn("YouTube subscriber job failed: {}", ex.getClass().getSimpleName()); }
            finally { scanning.set(false); }
        });
    }

    void scan() {
        long cursor = 0;
        while (!Thread.currentThread().isInterrupted()) {
            List<TkSocialAccountDO> batch = mapper.youtubeSyncCandidates(cursor);
            for (TkSocialAccountDO item : batch) {
                if (Thread.currentThread().isInterrupted()) return;
                cursor = item.getId();
                if (item.getTenantId() == null) continue;
                try {
                    TenantUtils.execute(item.getTenantId(), () -> {
                        if (eligible(item)) sync(item, null, false);
                    });
                } catch (RuntimeException ex) { log.warn("YouTube subscriber job skipped account {}", item.getId()); }
            }
            if (batch.size() < 100) return;
        }
    }

    @PreDestroy
    public void stop() { worker.shutdownNow(); }
}
