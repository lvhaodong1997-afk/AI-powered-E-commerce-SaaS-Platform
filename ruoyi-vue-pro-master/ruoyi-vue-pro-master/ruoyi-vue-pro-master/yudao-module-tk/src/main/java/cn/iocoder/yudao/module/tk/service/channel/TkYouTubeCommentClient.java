package cn.iocoder.yudao.module.tk.service.channel;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;

import java.nio.charset.StandardCharsets;
import java.util.*;

import static cn.iocoder.yudao.module.tk.service.channel.TkChannelOAuthClient.*;

@Component
@RequiredArgsConstructor
class TkYouTubeCommentClient {
    private final TkChannelHttp http;

    JsonNode threads(String token, String video, boolean held, String query, String page) {
        return get(token, "/commentThreads", "part", held ? "snippet,replies" : "snippet", "videoId", video, "moderationStatus", held ? "heldForReview" : "published",
                "searchTerms", query, "maxResults", "20", "pageToken", page);
    }

    JsonNode replies(String token, String parent, String page) {
        return get(token, "/comments", "part", "snippet", "parentId", parent, "maxResults", "20", "pageToken", page);
    }

    JsonNode find(String token, boolean thread, String id) {
        return get(token, thread ? "/commentThreads" : "/comments", "part", "snippet", "id", id).path("items").path(0);
    }

    private JsonNode get(String token, String path, String... filters) {
        UriComponentsBuilder url = UriComponentsBuilder.fromHttpUrl(YT_API + path)
                .queryParam("textFormat", "plainText");
        Map<String, String> values = new LinkedHashMap<>();
        for (int i = 0; i < filters.length; i += 2) {
            if (filters[i + 1] == null || filters[i + 1].isEmpty()) continue;
            url.queryParam(filters[i], "{" + filters[i] + "}");
            values.put(filters[i], filters[i + 1]);
        }
        JsonNode result = http.json("GET", url.encode().buildAndExpand(values).toUriString(), bearer(token), null, false);
        if (result == null || !result.path("items").isArray()) throw TkChannelHttp.failure(0, false);
        return result;
    }

    void post(String token, String channel, String video, String text) {
        ObjectNode body = TkChannelHttp.JSON.createObjectNode();
        body.putObject("snippet").put("channelId", channel).put("videoId", video)
                .putObject("topLevelComment").putObject("snippet").put("textOriginal", text);
        write(token, "POST", "/commentThreads?part=snippet", body);
    }

    void reply(String token, String parent, String text) {
        ObjectNode body = TkChannelHttp.JSON.createObjectNode();
        body.putObject("snippet").put("parentId", parent).put("textOriginal", text);
        write(token, "POST", "/comments?part=snippet", body);
    }

    void edit(String token, String id, String text) {
        ObjectNode body = TkChannelHttp.JSON.createObjectNode().put("id", id);
        body.putObject("snippet").put("textOriginal", text);
        write(token, "PUT", "/comments?part=snippet", body);
    }

    void delete(String token, String id) {
        write(token, "DELETE", "/comments?id=" + id, null);
    }

    void moderate(String token, String id, boolean approve) {
        write(token, "POST", "/comments/setModerationStatus?id=" + id + "&moderationStatus="
                + (approve ? "published" : "rejected"), null);
    }

    private void write(String token, String method, String path, ObjectNode body) {
        TkChannelHttp.Response response = http.send(method, YT_API + path, bearer(token), body == null ? null : TkChannelHttp.JSON_TYPE,
                body == null ? null : body.toString().getBytes(StandardCharsets.UTF_8), Collections.emptyMap(), true);
        if (response.status < 200 || response.status >= 300 || (body != null && response.json.path("id").asText("").isEmpty()))
            throw TkChannelHttp.failure(0, true);
    }
}
