package cn.iocoder.yudao.module.tk.service.open.meta;

import cn.iocoder.yudao.module.tk.controller.open.meta.TkOpenMetaController;
import cn.iocoder.yudao.module.tk.dal.dataobject.openapi.TkOpenApiClientDO;
import cn.iocoder.yudao.module.tk.dal.dataobject.social.TkSocialAccountDO;
import cn.iocoder.yudao.module.tk.dal.mysql.openapi.TkOpenApiClientMapper;
import cn.iocoder.yudao.module.tk.dal.mysql.openapi.TkOpenApiRequestLogMapper;
import cn.iocoder.yudao.module.tk.framework.openapi.*;
import cn.iocoder.yudao.module.tk.service.open.api.TkOpenApiCallbackService;
import cn.iocoder.yudao.module.tk.service.social.auth.TkSocialProperties;
import cn.iocoder.yudao.module.tk.service.social.auth.TkSocialTokenCipher;
import cn.iocoder.yudao.module.tk.service.social.platform.TkSocialPlatformClient;
import cn.iocoder.yudao.module.tk.service.social.platform.TkSocialPlatformException;
import cn.iocoder.yudao.module.tk.service.social.stats.TkSocialStatsCollector;
import cn.iocoder.yudao.module.tk.service.upload.TkOssObjectStorageService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;

import static cn.iocoder.yudao.module.tk.framework.openapi.TkOpenApiAuthenticationFilter.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class TkOpenMetaStatsTest {
    private static final String WS = "01234567-89ab-cdef-0123-456789abcdef";
    private static final String CONN = "metaconn_0123456789abcdef0123456789abcdef";
    private static final String SECOND_CONN = "metaconn_1123456789abcdef0123456789abcdef";
    private static final String TASK = "metatask_0123456789abcdef0123456789abcdef";
    private static final String PROFILE = "/connections/" + CONN + "/stats";
    private static final String INSIGHTS = "/publish/tasks/" + TASK + "/insights";
    private final ObjectMapper json = new ObjectMapper();
    private final Map<String, String> replies = new HashMap<>();
    private final List<String> calls = new ArrayList<>();
    private final SingleConnectionDataSource source = new SingleConnectionDataSource(
            "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE", true);
    private final JdbcTemplate db = new JdbcTemplate(source);
    private final AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
    private final TkOpenApiClientDO client = TkOpenApiClientDO.builder().clientId("app").clientName("App")
            .clientSecretCipher("cipher").status(0).allowedIps("127.0.0.1").build();
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        new ResourceDatabasePopulator(new ClassPathResource("sql/tk_open_meta_openapi_mysql.sql")).execute(source);
        TkSocialProperties social = new TkSocialProperties();
        social.setEnabled(true);
        social.setEncryptionKey(Base64.getEncoder().encodeToString(new byte[32]));
        TkOpenApiClientMapper clients = mock(TkOpenApiClientMapper.class);
        when(clients.selectByClientId("app")).thenReturn(client);
        TkOpenApiSecretCipher secret = mock(TkOpenApiSecretCipher.class);
        when(secret.decrypt("cipher")).thenReturn("fixture");
        TkOpenApiAuthenticationService authentication = new TkOpenApiAuthenticationService(
                clients, secret, mock(TkOpenApiGatewayPolicy.class), 300);
        context.registerBean(JdbcTemplate.class, () -> db);
        context.registerBean(TkOpenApiClientMapper.class, () -> clients);
        context.registerBean(TkSocialProperties.class, () -> social);
        context.registerBean(ObjectMapper.class, () -> json);
        context.registerBean(TransactionTemplate.class, () -> mock(TransactionTemplate.class));
        context.getBeanFactory().registerSingleton("callbacks", mock(TkOpenApiCallbackService.class));
        context.getBeanFactory().registerSingleton("tkOssObjectStorageService", mock(TkOssObjectStorageService.class));
        context.registerBean(TkSocialPlatformClient.class, () -> new TkSocialPlatformClient(social, this::graph));
        context.register(TkSocialTokenCipher.class, TkOpenMetaController.class);
        context.scan(TkOpenMetaAccess.class.getPackage().getName());
        context.refresh();
        TkOpenMetaAccess.Settings settings = context.getBean(TkOpenMetaAccess.Settings.class);
        settings.setFacebookEnabled(true);
        settings.setInstagramEnabled(true);
        mvc = MockMvcBuilders.standaloneSetup(context.getBean(TkOpenMetaController.class))
                .setControllerAdvice(new TkOpenApiExceptionHandler())
                .addFilters(new TkOpenApiAuthenticationFilter(authentication, mock(TkOpenApiRequestLogMapper.class), 8192))
                .build();
    }

    @AfterEach
    void close() {
        context.close();
        source.destroy();
    }

    private void connect(String platform) {
        connect(platform, CONN, "42", "fixture-token");
        replies.put("me:id", "{\"id\":\"42\"}");
        replies.put("me:user_id", "{\"user_id\":\"42\",\"id\":\"999\"}");
    }

    private void connect(String platform, String id, String external, String token) {
        String encrypted = context.getBean(TkSocialTokenCipher.class).encrypt(token,
                "meta-open:connection:app:" + WS + ":" + platform + ":" + id);
        db.update("INSERT INTO tk_open_meta_connection(id,client_id,workspace_id,platform,external_id,account_name,"
                + "token_cipher,status) VALUES (?,'app',?,?,?,'name',?,'AUTHORIZED')", id, WS, platform, external, encrypted);
    }

    private JsonNode graph(String method, String url, Map<String, String> params, String token, boolean mutation) {
        assertEquals("GET", method);
        assertFalse(mutation);
        assertFalse(url.contains("?") || url.contains(token) || params.containsKey("access_token"));
        String key = url.substring(url.lastIndexOf('/') + 1) + ":" + params.getOrDefault("fields", params.get("metric"));
        calls.add(key);
        if ("other-token".equals(token) && "me:id".equals(key)) return json.createObjectNode().put("id", "77");
        assertEquals(key.startsWith("77_") ? "other-token" : "fixture-token", token);
        String body = replies.getOrDefault(key, "{}");
        if ("DENIED".equals(body)) throw new TkSocialPlatformException("META_10", "fixture-token", false, true, false);
        try { return json.readTree(body); } catch (Exception e) { throw new AssertionError(e); }
    }

    private MockHttpServletRequestBuilder signed(String method, String path, String body) {
        String target = TkOpenMetaAccess.ROOT + path + "?workspaceId=" + WS;
        String time = Long.toString(Instant.now().getEpochSecond());
        String nonce = UUID.randomUUID().toString();
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        String canonical = TkOpenApiSigner.canonicalRequest(method, target, time, nonce, bytes);
        return request(HttpMethod.valueOf(method), target).contentType("application/json").content(bytes)
                .header(HEADER_CLIENT_ID, "app").header(HEADER_REQUEST_ID, "req-test")
                .header(HEADER_TIMESTAMP, time).header(HEADER_NONCE, nonce)
                .header(HEADER_SIGNATURE, TkOpenApiSigner.hmacBase64("fixture", canonical));
    }

    private JsonNode data(String method, String path, String body) throws Exception {
        String raw = mvc.perform(signed(method, path, body)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertFalse(raw.contains("fixture-token") || raw.contains("other-token") || raw.contains("access_token") || raw.contains("token_cipher"));
        JsonNode wrapper = json.readTree(raw);
        assertEquals(0, wrapper.get("code").intValue());
        assertEquals("req-test", wrapper.get("requestId").textValue());
        return wrapper.get("data");
    }

    private JsonNode metric(JsonNode data, String key) {
        for (JsonNode m : data.path("metrics")) if (key.equals(m.path("key").asText())) return m;
        throw new AssertionError("Missing " + key + " in " + data);
    }

    @Test
    void signedConnectionReturnsRealZeroPermissionAndUnknownSeparately() throws Exception {
        connect("instagram");
        client.setPermissions("instagram.auth");
        replies.put("42:followers_count", "{\"followers_count\":0}");
        replies.put("42:follows_count", "DENIED");
        replies.put("42:username", "{\"username\":\"creator\"}");
        replies.put("42:account_type", "{\"account_type\":\"BUSINESS\"}");
        replies.put("42:profile_picture_url", "{\"profile_picture_url\":\"https://cdn.example/p?access_token=fixture-token\"}");
        JsonNode data = data("GET", "instagram" + PROFILE, "");
        assertEquals(WS, data.get("workspaceId").textValue());
        assertEquals(CONN, data.get("connectionId").textValue());
        assertEquals("42", data.get("externalAccountId").textValue());
        assertEquals("creator", data.get("username").textValue());
        assertEquals("BUSINESS", data.get("accountType").textValue());
        assertFalse(data.has("avatarUrl"));
        assertEquals(3, data.get("metrics").size());
        assertEquals(json.readTree("{\"key\":\"followers\",\"value\":0,\"availability\":\"AVAILABLE\","
                + "\"sourceMetric\":\"followers_count\"}"), metric(data, "followers"));
        assertEquals("PERMISSION_REQUIRED", metric(data, "following").get("availability").asText());
        assertTrue(metric(data, "following").get("value").isNull());
        assertEquals("UNKNOWN", metric(data, "mediaCount").get("availability").asText());
        assertEquals(data, data("GET", "instagram/connections/" + CONN + "/profile", ""));
        assertEquals(data, data("POST", "instagram" + PROFILE + "/sync", "{}"));
    }

    private void task(String id, String platform, String type, String media, String post) {
        db.update("INSERT INTO tk_open_meta_task(id,client_id,workspace_id,platform,connection_id,media_type,body_text,"
                + "idempotency_key,request_hash,status,next_at,expires_at,container_id,provider_media_id,provider_post_id) "
                + "VALUES (?,'app',?,?,?,?,'private',?,'hash','SUCCESS',NOW(),NOW(),'555',?,?)",
                id, WS, platform, CONN, type, id, media, post);
    }

    @Test
    void reelsTotalIncludesReplaysAndSharesUseResolvedPagePost() throws Exception {
        connect("facebook");
        task(TASK, "facebook", "VIDEO", "200", "200");
        client.setPermissions("facebook.publish");
        replies.put("200:post_id", "{\"post_id\":\"42_800\"}");
        replies.put("42_800:shares", "{\"shares\":{\"count\":3}}");
        replies.put("video_insights:fb_reels_total_plays",
                "{\"data\":[{\"name\":\"fb_reels_total_plays\",\"values\":[{\"value\":17}]}]}");
        replies.put("200:created_time", "{\"created_time\":\"2026-09-10T02:03:04+0800\"}");
        replies.put("200:picture", "{\"picture\":\"https://scontent.fbcdn.net/image.jpg\"}");
        JsonNode data = data("GET", "facebook" + INSIGHTS, "");
        assertEquals(WS, data.get("workspaceId").textValue());
        assertEquals(CONN, data.get("connectionId").textValue());
        assertEquals(TASK, data.get("taskId").textValue());
        assertEquals("200", data.get("providerMediaId").textValue());
        assertEquals("2026-09-10T02:03:04+08:00", data.get("publishedAt").textValue());
        assertEquals("https://scontent.fbcdn.net/image.jpg", data.get("coverUrl").textValue());
        assertEquals(6, data.get("metrics").size());
        assertEquals("fb_reels_total_plays", metric(data, "views").get("sourceMetric").asText());
        assertEquals(17, metric(data, "views").get("value").intValue());
        assertEquals(3, metric(data, "shares").get("value").intValue());
        assertFalse(calls.contains("video_insights:blue_reels_play_count"));
        assertEquals(data, data("POST", "facebook" + INSIGHTS + "/sync", "{}"));
    }

    @Test
    void textHasNoViewRequestAndNoInventedTimeOrCover() throws Exception {
        connect("facebook");
        task(TASK, "facebook", "TEXT", null, "42_800");
        client.setPermissions("facebook.publish");
        replies.put("42_800:created_time", "{\"created_time\":\"2026-09-10T02:03:04\"}");
        replies.put("42_800:likes.limit(0).summary(true)", "{\"likes\":{\"summary\":{\"total_count\":5}}}");
        JsonNode data = data("GET", "facebook" + INSIGHTS, "");
        assertEquals("42_800", data.get("providerPostId").textValue());
        assertFalse(data.has("publishedAt") || data.has("coverUrl") || data.has("providerMediaId"));
        assertEquals("UNSUPPORTED", metric(data, "views").get("availability").textValue());
        assertTrue(metric(data, "views").get("value").isNull());
        assertEquals(5, metric(data, "likes").get("value").intValue());
        assertTrue(calls.stream().noneMatch(k -> k.contains("insights:")));
    }

    @Test
    void instagramUsesPublishedMediaAndKeepsUnrelatedMetricsAfterDenial() throws Exception {
        connect("instagram");
        task(TASK, "instagram", "VIDEO", "200", null);
        client.setPermissions("instagram.publish");
        replies.put("200:like_count", "{\"like_count\":0}");
        replies.put("200:timestamp", "{\"timestamp\":\"2026-09-10T02:03:04Z\"}");
        replies.put("200:thumbnail_url", "{\"thumbnail_url\":\"https://scontent.cdninstagram.com/p?%61ccess_token=secret\"}");
        replies.put("insights:views", "{\"data\":[{\"name\":\"views\",\"total_value\":{\"value\":12}}]}");
        replies.put("insights:saved", "DENIED");
        JsonNode data = data("POST", "instagram" + INSIGHTS + "/sync", "");
        assertEquals("200", data.get("providerMediaId").textValue());
        assertFalse(data.has("providerPostId") || data.has("coverUrl"));
        assertEquals("2026-09-10T02:03:04Z", data.get("publishedAt").textValue());
        assertEquals(12, metric(data, "views").get("value").intValue());
        assertEquals("PERMISSION_REQUIRED", metric(data, "saves").get("availability").textValue());
        assertEquals("AVAILABLE", metric(data, "likes").get("availability").textValue());
        assertTrue(calls.stream().noneMatch(k -> k.startsWith("555:")));
    }

    @Test
    void rejectsUnsignedTamperedAndUnsubscribedRequestsBeforeGraph() throws Exception {
        connect("instagram");
        client.setPermissions("instagram.auth");
        mvc.perform(request(HttpMethod.GET, TkOpenMetaAccess.ROOT + "instagram" + PROFILE))
                .andExpect(status().isUnauthorized());
        mvc.perform(signed("GET", "instagram" + PROFILE, "").queryParam("workspaceId", WS))
                .andExpect(status().isUnauthorized());
        mvc.perform(signed("POST", "instagram" + PROFILE + "/sync", "{}").content("{ }"))
                .andExpect(status().isUnauthorized());
        mvc.perform(signed("GET", "facebook" + PROFILE, "")).andExpect(status().isForbidden());
        mvc.perform(signed("GET", "instagram" + INSIGHTS, "")).andExpect(status().isForbidden());
        client.setPermissions("instagram.publish");
        mvc.perform(signed("GET", "instagram" + PROFILE, "")).andExpect(status().isForbidden());
        context.getBean(TkOpenMetaAccess.Settings.class).setInstagramEnabled(false);
        mvc.perform(signed("POST", "instagram" + INSIGHTS + "/sync", "")).andExpect(status().isServiceUnavailable());
        assertTrue(calls.isEmpty());
    }

    @Test
    void requiresScopedSuccessfulTaskAndMatchingAuthorizedConnection() throws Exception {
        connect("instagram");
        task(TASK, "instagram", "VIDEO", "200", null);
        client.setPermissions("facebook.publish,instagram.auth,instagram.publish");
        String path = "instagram" + INSIGHTS;
        mvc.perform(signed("GET", "facebook" + INSIGHTS, "")).andExpect(status().isNotFound());
        db.update("UPDATE tk_open_meta_task SET client_id='other'");
        mvc.perform(signed("GET", path, "")).andExpect(status().isNotFound());
        db.update("UPDATE tk_open_meta_task SET client_id='app',workspace_id='other'");
        mvc.perform(signed("GET", path, "")).andExpect(status().isNotFound());
        db.update("UPDATE tk_open_meta_task SET workspace_id=?,status='FAILED'", WS);
        mvc.perform(signed("GET", path, "")).andExpect(status().isConflict());
        db.update("UPDATE tk_open_meta_task SET status='SUCCESS',connection_id=?", SECOND_CONN);
        mvc.perform(signed("GET", path, "")).andExpect(status().isNotFound());
        db.update("UPDATE tk_open_meta_task SET connection_id=?", CONN);
        db.update("UPDATE tk_open_meta_connection SET workspace_id='other'");
        mvc.perform(signed("GET", path, "")).andExpect(status().isNotFound());
        db.update("UPDATE tk_open_meta_connection SET workspace_id=?,status='REVOKED'", WS);
        mvc.perform(signed("GET", path, "")).andExpect(status().isConflict());
        db.update("UPDATE tk_open_meta_connection SET status='AUTHORIZED',token_expires_at='2020-01-01 00:00:00'");
        mvc.perform(signed("GET", "instagram" + PROFILE, "")).andExpect(status().isConflict());
        assertTrue(calls.isEmpty());
    }

    @Test
    void mismatchedTokenIdentityCannotReadConnectionOrTask() throws Exception {
        connect("instagram");
        task(TASK, "instagram", "VIDEO", "200", null);
        client.setPermissions("instagram.auth,instagram.publish");
        replies.put("me:user_id", "{\"user_id\":\"7\",\"id\":\"42\"}");
        mvc.perform(signed("GET", "instagram" + PROFILE, "")).andExpect(status().isConflict());
        mvc.perform(signed("GET", "instagram" + INSIGHTS, "")).andExpect(status().isConflict());
        assertEquals(Arrays.asList("me:user_id", "me:user_id"), calls);
    }

    @Test
    void boundedBatchValidatesAllTasksBeforeAnyProviderReadAndKeepsOrder() throws Exception {
        connect("facebook");
        client.setPermissions("facebook.publish");
        task(TASK, "facebook", "TEXT", null, "42_800");
        String second = TASK.substring(0, TASK.length() - 1) + "0";
        String path = "facebook/publish/tasks/insights/batch";
        String body = "{\"taskIds\":[\"" + second + "\",\"" + TASK + "\"]}";
        mvc.perform(signed("POST", path, "{\"taskIds\":[]}")).andExpect(status().isBadRequest());
        mvc.perform(signed("POST", path, body.replace(second, TASK))).andExpect(status().isBadRequest());
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 6; i++) ids.add(TASK.substring(0, TASK.length() - 1) + i);
        mvc.perform(signed("POST", path, json.writeValueAsString(Collections.singletonMap("taskIds", ids))))
                .andExpect(status().isBadRequest());
        String missingLast = json.writeValueAsString(Collections.singletonMap("taskIds", Arrays.asList(TASK, second)));
        mvc.perform(signed("POST", path, missingLast)).andExpect(status().isNotFound());
        assertTrue(calls.isEmpty());
        task(second, "facebook", "IMAGE", "200", "42_700");
        JsonNode batch = data("POST", path, body);
        assertEquals(2, batch.size());
        assertEquals(second, batch.get(0).get("taskId").textValue());
        assertEquals(TASK, batch.get(1).get("taskId").textValue());
        assertEquals(6, batch.get(1).get("metrics").size());
        assertEquals(1, Collections.frequency(calls, "me:id"));
    }

    @Test
    void batchUsesEachTasksOwnIdentityAndConnectionEvenWithinOneWorkspace() throws Exception {
        connect("facebook");
        connect("facebook", SECOND_CONN, "77", "other-token");
        client.setPermissions("facebook.publish");
        String second = TASK.substring(0, TASK.length() - 1) + "1";
        task(TASK, "facebook", "TEXT", null, "42_800");
        task(second, "facebook", "TEXT", null, "77_800");
        db.update("UPDATE tk_open_meta_task SET connection_id=? WHERE id=?", SECOND_CONN, second);
        replies.put("42_800:shares", "{\"shares\":{\"count\":0}}");
        replies.put("77_800:shares", "{\"shares\":{\"count\":9}}");
        String body = json.writeValueAsString(Collections.singletonMap("taskIds", Arrays.asList(TASK, second)));
        JsonNode batch = data("POST", "facebook/publish/tasks/insights/batch", body);
        assertEquals(2, Collections.frequency(calls, "me:id"));
        assertEquals(CONN, batch.get(0).get("connectionId").textValue());
        assertEquals(SECOND_CONN, batch.get(1).get("connectionId").textValue());
        assertEquals(0, metric(batch.get(0), "shares").get("value").intValue());
        assertEquals(9, metric(batch.get(1), "shares").get("value").intValue());
    }

    @Test
    void facebookAvatarKeepsSignedCdnQuery() throws Exception {
        connect("facebook");
        client.setPermissions("facebook.auth");
        String url = "https://scontent-lhr8-1.xx.fbcdn.net/v/t39.30808-1/123_n.jpg"
                + "?stp=dst-jpg_s200x200_tt6&_nc_cat=1&ccb=1-7&_nc_sid=6ee11a&_nc_ohc=Ax-y_123"
                + "&_nc_oc=Ab1&_nc_zt=24&_nc_ht=scontent-lhr8-1.xx.fbcdn.net&_nc_gid=foo-3&oh=00_A-bC&oe=68FDAB12";
        replies.put("42:picture", "{\"picture\":{\"data\":{\"url\":\"" + url + "\"}}}");
        assertEquals(url, data("GET", "facebook" + PROFILE, "").path("avatarUrl").textValue());
    }

    @Test
    void instagramCoverKeepsSignedCdnQuery() throws Exception {
        connect("instagram");
        client.setPermissions("instagram.publish");
        task(TASK, "instagram", "VIDEO", "200", null);
        String url = "https://scontent.cdninstagram.com/v/t51.2885-15/123.jpg"
                + "?stp=dst-jpg_e35_sh0.08&efg=YWJjZA%3D%3D&_nc_cat=103&edm=APs17CUBAAAA"
                + "&ig_cache_key=MTIzNA%3D%3D.3-ccb7-5&oh=00_AZ-9&oe=689FAB10&_nc_sid=10d13b";
        replies.put("200:thumbnail_url", "{\"thumbnail_url\":\"" + url + "\"}");
        assertEquals(url, data("POST", "instagram" + INSIGHTS + "/sync", "").path("coverUrl").textValue());
    }

    @Test
    void unsafeCdnQueriesAreOmittedWithoutDroppingMetrics() throws Exception {
        connect("instagram");
        client.setPermissions("instagram.auth");
        replies.put("42:followers_count", "{\"followers_count\":7}");
        for (String query : Arrays.asList("access_token=secret", "_nc_access_token=secret", "_nc_unknown=x",
                "redirect=external", "%61ccess_token=secret", "%6fh=abc", "oh=fixture-token", "oh=access_token",
                "oh=abc%26access_token%3Dsecret", "oh=abc%2526secret", "efg=foo%3Dbar", "efg=%66ixture-token",
                "oh=abc;token=secret", "oh=abc%0d%0a", "oh=abc&oh=def", "oh=abc#token", "oh=", "oh=foo&")) {
            String url = "https://scontent.cdninstagram.com/123.jpg?oe=68FDAB12&" + query;
            replies.put("42:profile_picture_url", "{\"profile_picture_url\":\"" + url + "\"}");
            JsonNode data = data("GET", "instagram" + PROFILE, "");
            assertFalse(data.has("avatarUrl"), query);
            assertEquals(7, metric(data, "followers").get("value").intValue());
        }
    }

    @Test
    void facebookProfileOmitsCredentialsEvenInCdnPaths() throws Exception {
        connect("facebook");
        client.setPermissions("facebook.auth");
        replies.put("42:followers_count", "{\"followers_count\":4000000000}");
        replies.put("42:picture", "{\"picture\":{\"data\":{\"url\":\"https://scontent.fbcdn.net/fixture-token/p.jpg\"}}}");
        JsonNode data = data("GET", "facebook" + PROFILE, "");
        assertFalse(data.has("avatarUrl"));
        assertEquals("FACEBOOK_PAGE", data.get("accountType").textValue());
        assertEquals(4000000000L, metric(data, "followers").get("value").longValue());
        assertEquals("UNSUPPORTED", metric(data, "following").get("availability").textValue());
        assertEquals("UNSUPPORTED", metric(data, "mediaCount").get("availability").textValue());
    }

    @Test
    void foreignPagePostIsNeverQueriedAndMissingReelTotalsStayUnknown() throws Exception {
        connect("facebook");
        client.setPermissions("facebook.publish");
        task(TASK, "facebook", "VIDEO", "200", "200");
        replies.put("200:post_id", "{\"post_id\":\"77_800\"}");
        replies.put("video_insights:post_impressions_unique",
                "{\"data\":[{\"name\":\"post_impressions_unique\",\"values\":[{\"value\":4}]}]}");
        JsonNode data = data("GET", "facebook" + INSIGHTS, "");
        assertEquals("UNKNOWN", metric(data, "views").get("availability").textValue());
        assertTrue(metric(data, "views").get("value").isNull());
        assertEquals(4, metric(data, "reach").get("value").intValue());
        assertFalse(calls.contains("77_800:shares") || calls.contains("video_insights:blue_reels_play_count"));
        calls.clear();
        db.update("UPDATE tk_open_meta_task SET provider_post_id='77_800', media_type='IMAGE'");
        mvc.perform(signed("GET", "facebook" + INSIGHTS, "")).andExpect(status().isConflict());
        assertTrue(calls.isEmpty());
    }

    @Test
    void timeBudgetStopsTheNextGraphReadInsideOneCollection() {
        TkSocialPlatformClient client = context.getBean(TkSocialPlatformClient.class);
        Runnable budget = () -> {
            if (calls.size() == 1) throw TkOpenApiException.unavailable("META_STATS_TIMEOUT", "Timed out");
        };
        TkSocialPlatformClient reader = client.statisticsReader(budget);
        TkSocialAccountDO account = new TkSocialAccountDO();
        account.setPlatform("INSTAGRAM");
        account.setExternalAccountId("42");
        TkOpenApiException failure = assertThrows(TkOpenApiException.class,
                () -> new TkSocialStatsCollector(reader).account(account, "fixture-token"));
        assertEquals("META_STATS_TIMEOUT", failure.getCode());
        assertEquals(Collections.singletonList("42:followers_count"), calls);
    }
}
