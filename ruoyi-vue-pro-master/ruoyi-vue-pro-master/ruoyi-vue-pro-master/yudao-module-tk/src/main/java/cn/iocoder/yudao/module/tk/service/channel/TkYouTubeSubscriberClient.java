package cn.iocoder.yudao.module.tk.service.channel;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static cn.iocoder.yudao.module.tk.service.channel.TkChannelHttp.JSON;
import static cn.iocoder.yudao.module.tk.service.channel.TkChannelOAuthClient.bearer;

@Component
@RequiredArgsConstructor
class TkYouTubeSubscriberClient {
    private final TkChannelHttp http;

    ObjectNode totals(String token, String channel) {
        JsonNode items = http.json("GET", TkChannelOAuthClient.YT_API + "/channels?part=id,statistics&mine=true&maxResults=2",
                bearer(token), null, false).path("items");
        JsonNode stats = items.path(0).path("statistics");
        if (!items.isArray() || items.size() != 1 || !channel.equals(items.get(0).path("id").asText()) || !stats.isObject())
            throw new IllegalStateException("Unexpected YouTube channel");
        boolean hidden = stats.path("hiddenSubscriberCount").asBoolean();
        ObjectNode result = JSON.createObjectNode().put("hidden", hidden);
        for (String name : new String[]{"subscriberCount", "viewCount", "videoCount"}) {
            String value = stats.path(name).asText("");
            if (hidden && "subscriberCount".equals(name)) continue;
            if (value.matches("[0-9]{1,20}")) result.put(name, value);
        }
        return result;
    }

    ObjectNode daily(String token, String channel, String video, LocalDate end) {
        LocalDate start = end.minusDays(29);
        UriComponentsBuilder uri = UriComponentsBuilder.fromHttpUrl("https://youtubeanalytics.googleapis.com/v2/reports")
                .queryParam("ids", "channel==" + channel).queryParam("metrics", "subscribersGained,subscribersLost")
                .queryParam("dimensions", "day").queryParam("sort", "day")
                .queryParam("startDate", start).queryParam("endDate", end);
        if (video != null) uri.queryParam("filters", "video==" + video);
        JsonNode report = http.json("GET", uri.build().encode().toUriString(), bearer(token), null, false);
        List<String> headers = new ArrayList<>();
        report.path("columnHeaders").forEach(h -> headers.add(h.path("name").asText()));
        int day = headers.indexOf("day"), gained = headers.indexOf("subscribersGained"), lost = headers.indexOf("subscribersLost");
        if (day < 0 || gained < 0 || lost < 0 || (report.has("rows") && !report.path("rows").isArray()))
            throw new IllegalStateException("Invalid YouTube report");
        Map<LocalDate, ObjectNode> rows = new TreeMap<>();
        for (JsonNode row : report.path("rows")) {
            LocalDate date = LocalDate.parse(row.path(day).asText());
            if (date.isBefore(start) || date.isAfter(end) || rows.containsKey(date))
                throw new IllegalStateException("Unexpected YouTube report day");
            rows.put(date, JSON.createObjectNode().put("day", date.toString())
                    .put("gained", count(row.path(gained))).put("lost", count(row.path(lost))));
        }
        ObjectNode result = JSON.createObjectNode().put("end", end.toString());
        ArrayNode days = result.putArray("days");
        // Do not turn delayed or suppressed dates into zero subscribers.
        for (LocalDate date = start; !date.isAfter(end); date = date.plusDays(1))
            days.add(rows.getOrDefault(date, JSON.createObjectNode().put("day", date.toString())));
        return result.put("state", rows.isEmpty() ? "EMPTY" : "OK");
    }

    private static long count(JsonNode value) {
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < 0)
            throw new IllegalStateException("Invalid YouTube metric");
        return value.longValue();
    }
}
