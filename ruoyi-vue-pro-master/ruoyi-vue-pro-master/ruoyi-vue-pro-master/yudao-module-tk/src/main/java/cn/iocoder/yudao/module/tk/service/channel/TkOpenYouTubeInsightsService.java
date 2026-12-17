package cn.iocoder.yudao.module.tk.service.channel;

import cn.iocoder.yudao.module.tk.framework.openapi.TkOpenApiException;
import cn.iocoder.yudao.module.tk.service.social.platform.TkSocialPlatformException;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.web.util.UriComponentsBuilder;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static cn.iocoder.yudao.module.tk.service.channel.TkOpenYouTubeAuthService.fields;

@Service
@RequiredArgsConstructor
public class TkOpenYouTubeInsightsService {
    private final TkOpenYouTubePublishService publish;
    private final TkOpenYouTubeAuthService auth;
    private final TkChannelHttp http;

    public Map<String, Object> video(String taskId) {
        return read(taskId, (task, channel, token) -> snapshot(
                get(TkChannelOAuthClient.YT_API + "/videos", token, "part", "status,snippet,statistics,contentDetails",
                        "id", task.getYoutubeVideoId()).path("items").path(0), channel));
    }

    public Map<String, Object> report(String taskId, String kind, int days) {
        if (days != 7 && days != 28 && days != 90) throw invalid();
        String dimensions;
        String metrics;
        switch (kind) {
            case "shares": dimensions = null; metrics = "shares"; break;
            case "daily":
                dimensions = "day";
                metrics = "views,engagedViews,likes,comments,shares,estimatedMinutesWatched,averageViewDuration,averageViewPercentage,subscribersGained,subscribersLost";
                break;
            case "retention": dimensions = "elapsedVideoTimeRatio"; metrics = "audienceWatchRatio,relativeRetentionPerformance"; break;
            case "traffic": dimensions = "insightTrafficSourceType"; metrics = "views,estimatedMinutesWatched"; break;
            case "country": dimensions = "country"; metrics = "views,estimatedMinutesWatched"; break;
            case "device": dimensions = "deviceType"; metrics = "views,estimatedMinutesWatched"; break;
            case "audience": dimensions = "ageGroup,gender"; metrics = "viewerPercentage"; break;
            default: throw invalid();
        }
        LocalDate end = LocalDate.now(ZoneId.of("America/Los_Angeles")).minusDays(1);
        LocalDate start = end.minusDays(days - 1L);
        return read(taskId, (task, channel, token) -> {
            JsonNode report = get("https://youtubeanalytics.googleapis.com/v2/reports", token,
                    "ids", "channel==" + channel, "filters", "video==" + task.getYoutubeVideoId(),
                    "metrics", metrics, "dimensions", dimensions, "startDate", start.toString(), "endDate", end.toString(),
                    "sort", "daily".equals(kind) || "retention".equals(kind) ? dimensions : null);
            List<String> columns = new ArrayList<>();
            report.path("columnHeaders").forEach(column -> columns.add(column.path("name").asText()));
            JsonNode rows = report.path("rows");
            return fields("state", rows.size() == 0 ? "EMPTY" : "AVAILABLE", "columns", columns,
                    "rows", rows.isArray() ? rows : TkChannelHttp.JSON.createArrayNode(),
                    "startDate", start.toString(), "endDate", end.toString());
        });
    }

    public Map<String, Object> comments(String taskId, String page, String parent) {
        if ((page != null && !page.matches("[A-Za-z0-9_+/=-]{1,512}"))
                || (parent != null && !parent.matches("[A-Za-z0-9_.-]{1,128}"))) throw invalid();
        return read(taskId, (task, channel, token) -> {
            String videoId = task.getYoutubeVideoId();
            if (parent != null) {
                JsonNode comment = get(TkChannelOAuthClient.YT_API + "/comments", token,
                        "part", "snippet", "id", parent).path("items").path(0).path("snippet");
                if (!videoId.equals(comment.path("videoId").asText()) || comment.hasNonNull("parentId"))
                    throw TkOpenApiException.notFound("YOUTUBE_COMMENT_NOT_FOUND", "comment does not belong to the video");
            }
            JsonNode data = get(TkChannelOAuthClient.YT_API + (parent == null ? "/commentThreads" : "/comments"), token,
                    "part", "snippet", "textFormat", "plainText", "maxResults", "20",
                    parent == null ? "videoId" : "parentId", parent == null ? videoId : parent, "pageToken", page);
            List<Map<String, Object>> items = new ArrayList<>();
            for (JsonNode item : data.path("items")) {
                JsonNode comment = parent == null ? item.path("snippet").path("topLevelComment") : item;
                JsonNode snippet = comment.path("snippet");
                items.add(fields("id", comment.path("id").asText(), "author", snippet.path("authorDisplayName").asText(),
                        "text", snippet.path("textDisplay").asText(), "publishedAt", instant(snippet.path("publishedAt")),
                        "likeCount", count(snippet.path("likeCount")),
                        "replyCount", parent == null ? count(item.path("snippet").path("totalReplyCount")) : null));
            }
            return fields("state", items.isEmpty() ? "EMPTY" : "AVAILABLE", "items", items,
                    "nextPageToken", data.path("nextPageToken").asText(null));
        });
    }

    private Map<String, Object> read(String taskId, Reader reader) {
        TkOpenYouTubePublishService.Task task = publish.requireInsightTask(taskId);
        TkOpenYouTubeAuthService.Connection connection = auth.requireConnection(task.getClientId(), task.getWorkspaceId(), task.getConnectionId(), false);
        try {
            Map<String, Object> result = reader.read(task, connection.getExternalChannelId(), auth.accessToken(connection));
            auth.requireConnection(task.getClientId(), task.getWorkspaceId(), task.getConnectionId(), false);
            return result;
        } catch (TkSocialPlatformException e) {
            if ("YOUTUBE_COMMENTS_DISABLED".equals(e.getCode())) return fields("state", "COMMENTS_DISABLED");
            if ("CHANNEL_HTTP_403".equals(e.getCode())) return fields("state", "NOT_PERMITTED");
            if ("CHANNEL_HTTP_404".equals(e.getCode())) return fields("state", "UNAVAILABLE");
            if (e.isReauthRequired()) return fields("state", "NOT_PERMITTED");
            throw TkOpenApiException.unavailable("YOUTUBE_INSIGHTS_UNAVAILABLE", "YouTube data is temporarily unavailable");
        }
    }

    private JsonNode get(String base, String token, String... pairs) {
        UriComponentsBuilder builder = UriComponentsBuilder.fromHttpUrl(base);
        Map<String, String> variables = new java.util.LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            if (pairs[i + 1] == null) continue;
            String name = "p" + i;
            builder.queryParam(pairs[i], "{" + name + "}");
            variables.put(name, pairs[i + 1]);
        }
        return http.json("GET", builder.encode().buildAndExpand(variables).toUriString(), TkChannelOAuthClient.bearer(token), null, false);
    }

    static Map<String, Object> snapshot(JsonNode video, String channel) {
        JsonNode snippet = video.path("snippet"), status = video.path("status"), stats = video.path("statistics");
        if (!channel.equals(snippet.path("channelId").asText())) return fields("state", "UNAVAILABLE");
        String privacy = status.path("privacyStatus").asText(null);
        return fields("state", "AVAILABLE", "videoId", video.path("id").asText(), "visibility", privacy,
                "uploadStatus", status.path("uploadStatus").asText(null), "title", snippet.path("title").asText(null),
                "thumbnailUrl", snippet.path("thumbnails").path("medium").path("url").asText(null),
                "duration", video.path("contentDetails").path("duration").asText(null),
                "publishedAt", "public".equals(privacy) ? instant(snippet.path("publishedAt")) : null,
                "scheduledAt", "private".equals(privacy) ? instant(status.path("publishAt")) : null,
                "viewCount", count(stats.path("viewCount")), "likeCount", count(stats.path("likeCount")),
                "commentCount", count(stats.path("commentCount")));
    }

    private static String instant(JsonNode node) {
        if (!node.isTextual()) return null;
        try { return Instant.parse(node.asText()).toString(); }
        catch (java.time.format.DateTimeParseException ex) { return null; }
    }

    private static Long count(JsonNode node) {
        try { long value = Long.parseLong(node.asText()); return value >= 0 ? value : null; }
        catch (NumberFormatException ignored) { return null; }
    }

    private static TkOpenApiException invalid() {
        return TkOpenApiException.badRequest("YOUTUBE_INSIGHT_FILTER_INVALID", "unsupported report or pagination filter");
    }

    @FunctionalInterface
    private interface Reader {
        Map<String, Object> read(TkOpenYouTubePublishService.Task task, String channel, String token);
    }
}
