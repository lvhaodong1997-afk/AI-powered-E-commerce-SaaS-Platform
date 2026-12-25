package cn.iocoder.yudao.module.tk.service.channel;

import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.tk.framework.openapi.TkOpenApiException;
import cn.iocoder.yudao.module.tk.service.channel.TkOpenYouTubeAuthService.Connection;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.BeanPropertyRowMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import javax.annotation.PreDestroy;
import java.io.IOException;
import java.time.*;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import static cn.iocoder.yudao.module.tk.service.channel.TkChannelHttp.JSON;
import static cn.iocoder.yudao.module.tk.service.channel.TkYouTubeSubscriberService.failure;
import static cn.iocoder.yudao.module.tk.service.channel.TkYouTubeSubscriberService.state;

@Service
@RequiredArgsConstructor
@Slf4j
public class TkOpenYouTubeSubscriberService {
    private final TkOpenYouTubeAccess access;
    private final TkOpenYouTubeAuthService auth;
    private final TkOpenYouTubePublishService publish;
    private final TkYouTubeSubscriberClient client;
    private final StringRedisTemplate redis;
    private final JdbcTemplate db;
    private final AtomicBoolean scanning = new AtomicBoolean();
    private final ExecutorService worker = Executors.newSingleThreadExecutor();

    public ObjectNode channel(String id, boolean refresh) {
        return read(access.requireClient("youtube.auth"), access.workspaceId(), id, null, refresh);
    }

    public ObjectNode video(String id) {
        TkOpenYouTubePublishService.Task task = publish.requireInsightTask(id);
        return read(task.getClientId(), task.getWorkspaceId(), task.getConnectionId(), task.getYoutubeVideoId(), false);
    }

    private ObjectNode read(String owner, String workspace, String id, String video, boolean refresh) {
        Connection row = auth.requireConnection(owner, workspace, id, false);
        String grant = auth.tokenData(row).path("grant").asText("legacy");
        String key = "tk:open:yt:subs:" + owner + ":" + workspace + ":" + id + ":" + grant + ":" + (video == null ? "channel" : "video:" + video);
        ObjectNode data;
        try { data = sync(row, video, key, refresh); }
        catch (IOException | RuntimeException ex) { return state("UNAVAILABLE"); }
        Connection current = auth.requireConnection(owner, workspace, id, false);
        if (!grant.equals(auth.tokenData(current).path("grant").asText("legacy"))
                || !row.getExternalChannelId().equals(current.getExternalChannelId())) return state("SYNCING");
        return data;
    }

    private ObjectNode sync(Connection row, String video, String key, boolean refresh) throws IOException {
        LocalDate end = LocalDate.now(ZoneId.of("America/Los_Angeles")).minusDays(1);
        String saved = redis.opsForValue().get(key);
        ObjectNode cached = saved == null ? null : (ObjectNode) JSON.readTree(saved);
        if (!refresh && cached != null && end.toString().equals(cached.path("end").asText())) return cached;
        if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key + ":busy", "1", Duration.ofMinutes(3))))
            return cached == null ? state("SYNCING") : cached.put("throttled", true);
        ObjectNode data = fetch(row, video, end).put("end", end.toString());
        boolean retry = !"OK".equals(data.path("state").asText()) || "UNAVAILABLE".equals(data.path("report").path("state").asText());
        redis.opsForValue().set(key, data.toString(), retry ? Duration.ofMinutes(15) : Duration.ofHours(6));
        redis.expire(key + ":busy", Duration.ofSeconds(45));
        if (video == null) log.info("Open YouTube sync: state={}, subscribers={}, analytics={}", data.path("state").asText(),
                data.path("totals").has("subscriberCount"), data.path("report").path("state").asText("SKIPPED"));
        return data;
    }

    private ObjectNode fetch(Connection row, String video, LocalDate end) {
        ObjectNode result = state("OK");
        try {
            String token = auth.accessToken(row, true);
            JsonNode grant = auth.tokenData(row);
            if (video == null) result.set("totals", client.totals(token, row.getExternalChannelId()));
            if (!TkChannelOAuthClient.analyticsGranted(grant.path("scope").asText(""))) result.set("report", state("AUTH_REQUIRED"));
            else {
                try { result.set("report", client.daily(token, row.getExternalChannelId(), video, end)); }
                catch (RuntimeException ex) { result.set("report", state(failure(ex))); }
            }
            return result.put("syncedAt", Instant.now().toString());
        } catch (TkOpenApiException ex) { return state("REAUTH_REQUIRED"); }
        catch (RuntimeException ex) { return state(failure(ex)); }
    }

    @Scheduled(initialDelay = 45000, fixedDelay = 60000)
    public void schedule() {
        if (!access.isEnabled() || !scanning.compareAndSet(false, true)) return;
        worker.execute(() -> {
            try { TenantUtils.executeIgnore(this::scan); }
            catch (RuntimeException ex) { log.warn("Open YouTube sync failed: {}", ex.getClass().getSimpleName()); }
            finally { scanning.set(false); }
        });
    }

    void scan() {
        long cursor = 0;
        while (!Thread.currentThread().isInterrupted()) {
            List<Connection> rows = db.query("SELECT id,client_id,workspace_id,connection_id FROM tk_open_youtube_connection "
                    + "WHERE id>? AND status='AUTHORIZED' ORDER BY id LIMIT 100", BeanPropertyRowMapper.newInstance(Connection.class), cursor);
            for (Connection row : rows) {
                if (Thread.currentThread().isInterrupted()) return;
                cursor = row.getId();
                try {
                    if (access.allowed(row.getClientId(), "youtube.auth"))
                        read(row.getClientId(), row.getWorkspaceId(), row.getConnectionId(), null, false);
                } catch (RuntimeException ex) { log.warn("Open YouTube sync skipped: {}", ex.getClass().getSimpleName()); }
            }
            if (rows.size() < 100) return;
        }
    }

    @PreDestroy public void stop() { worker.shutdownNow(); }
}
