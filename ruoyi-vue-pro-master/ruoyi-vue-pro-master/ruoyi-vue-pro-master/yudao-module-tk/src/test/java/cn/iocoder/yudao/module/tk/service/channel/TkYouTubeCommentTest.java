package cn.iocoder.yudao.module.tk.service.channel;

import cn.iocoder.yudao.module.tk.dal.dataobject.social.TkSocialAccountDO;
import cn.iocoder.yudao.module.tk.dal.dataobject.social.TkSocialAuthSessionDO;
import cn.iocoder.yudao.module.tk.dal.dataobject.social.TkSocialPublishDetailDO;
import cn.iocoder.yudao.module.tk.dal.mysql.social.TkSocialAccountMapper;
import cn.iocoder.yudao.module.tk.dal.mysql.social.TkSocialAuthSessionMapper;
import cn.iocoder.yudao.module.tk.dal.mysql.social.TkSocialPublishDetailMapper;
import cn.iocoder.yudao.module.tk.service.open.x.TkOpenXCallbackOutcome;
import cn.iocoder.yudao.module.tk.service.social.auth.TkSocialAuthService;
import cn.iocoder.yudao.module.tk.service.social.auth.TkSocialTokenCipher;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.util.StreamUtils;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static cn.iocoder.yudao.module.tk.service.channel.TkYouTubeCommentService.Action.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TkYouTubeCommentTest {
    private final TkSocialAccountDO account = new TkSocialAccountDO();
    private final TkSocialPublishDetailDO detail = new TkSocialPublishDetailDO();
    private final TkChannelAccountService accounts = mock(TkChannelAccountService.class);
    private final TkYouTubeCommentClient google = mock(TkYouTubeCommentClient.class);
    private final TkYouTubeCommentService.Filters filter = new TkYouTubeCommentService.Filters();
    private final TkYouTubeCommentService.Change change = new TkYouTubeCommentService.Change();
    private final ObjectNode thread = TkChannelHttp.JSON.createObjectNode().put("id", "thread");
    private final ObjectNode snippet = thread.putObject("snippet").put("videoId", "abcdefghijk").put("channelId", "UC_1").put("canReply", true);
    private final ObjectNode top = snippet.putObject("topLevelComment").put("id", "top").putObject("snippet");
    private final DriverManagerDataSource source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
            + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
    private TkYouTubeCommentService service;

    @BeforeEach
    void setup() throws Exception {
        JdbcTemplate db = new JdbcTemplate(source);
        try (java.io.InputStream sql = new ClassPathResource("sql/tk_youtube_comment_action_mysql.sql").getInputStream()) {
            db.execute(StreamUtils.copyToString(sql, StandardCharsets.UTF_8)
                    .replace(" CHARACTER SET ascii COLLATE ascii_bin", "").split(" ENGINE=")[0]);
        }
        TkSocialPublishDetailMapper records = mock(TkSocialPublishDetailMapper.class);
        service = new TkYouTubeCommentService(records, accounts, google, db);
        account.setId(4L); account.setTenantId(1L); account.setCompanyId(2L); account.setCreator("3");
        account.setScopes(TkChannelOAuthClient.COMMENTS); account.setStatus("AUTHORIZED"); account.setExternalAccountId("UC_1");
        detail.setSocialAccountId(4L); detail.setTenantId(1L); detail.setCompanyId(2L); detail.setCreator("3");
        detail.setPlatform("youtube"); detail.setStatus("SUCCESS"); detail.setExternalPostId("abcdefghijk");
        when(records.selectById(9L)).thenReturn(detail);
        when(accounts.owned("youtube", 4L)).thenReturn(account);
        when(accounts.token(account)).thenReturn("access");
        when(google.find("access", true, "thread")).thenReturn(thread);
        top.putObject("authorChannelId").put("value", "other");
        change.requestId = UUID.randomUUID().toString(); change.text = " private draft ";
        change.threadId = "thread"; change.commentId = "top";
    }

    @Test void requiresOwnedSuccessfulRecordAndExactScope() {
        account.setScopes(TkChannelOAuthClient.COMMENTS + ".invalid");
        assertEquals("AUTH_REQUIRED", service.list(9, filter).get("state"));
        change.action = POST;
        assertEquals("AUTH_REQUIRED", service.change(9, change).get("state"));
        detail.setCompanyId(5L);
        assertThrows(RuntimeException.class, () -> service.authorize(9));
        detail.setCompanyId(2L); detail.setStatus("FAILED");
        assertThrows(RuntimeException.class, () -> service.activity(9));
        verifyNoInteractions(google);
    }

    @Test void filtersForeignThreadsAndReturnsOnlyDisplayFields() {
        top.put("textDisplay", "visible").put("textOriginal", "hidden").put("authorProfileImageUrl", "https://invalid.test/image");
        ObjectNode result = TkChannelHttp.JSON.createObjectNode().put("nextPageToken", "page2");
        ObjectNode other = thread.deepCopy(); other.with("snippet").put("channelId", "other");
        result.putArray("items").add(thread).add(other);
        when(google.threads("access", "abcdefghijk", false, null, null)).thenReturn(result);
        String page = service.list(9, filter).toString();
        assertTrue(page.contains("visible") && page.contains("page2"));
        assertFalse(page.contains("hidden") || page.contains("invalid.test") || page.contains("access"));
        assertEquals(page.indexOf("visible"), page.lastIndexOf("visible"));
    }

    @Test void unknownWriteStaysReservedAndReceiptContainsNoContent() {
        change.action = POST;
        doThrow(TkChannelHttp.failure(503, true)).when(google).post("access", "UC_1", "abcdefghijk", "private draft");
        assertEquals("UNKNOWN", service.change(9, change).get("state"));
        assertEquals("DUPLICATE", service.change(9, change).get("state"));
        verify(google).post("access", "UC_1", "abcdefghijk", "private draft");
        String receipt = service.activity(9).toString();
        assertTrue(receipt.contains("UNKNOWN") && receipt.contains("POST"));
        assertFalse(receipt.contains("draft") || receipt.contains("access"));
    }

    @Test void validatesVideoAndReplyParentBeforeWriting() {
        change.action = REPLY; snippet.put("videoId", "another-vid");
        assertEquals("NOT_ALLOWED", service.change(9, change).get("state"));
        snippet.put("videoId", "abcdefghijk");
        change.action = DELETE; change.commentId = "child";
        ObjectNode reply = TkChannelHttp.JSON.createObjectNode().put("id", "child");
        ObjectNode fields = reply.putObject("snippet").put("parentId", "foreign");
        fields.putObject("authorChannelId").put("value", "UC_1");
        when(google.find("access", false, "child")).thenReturn(reply);
        assertEquals("NOT_ALLOWED", service.change(9, change).get("state"));
        fields.put("parentId", "top");
        assertEquals("OK", service.change(9, change).get("state"));
        verify(google).delete("access", "child");
        verify(google, never()).reply(any(), any(), any());
    }

    @Test void managesOnlyPermittedActions() {
        for (TkYouTubeCommentService.Action action : new TkYouTubeCommentService.Action[]{EDIT, DELETE, APPROVE}) {
            change.action = action;
            assertEquals("NOT_ALLOWED", service.change(9, change).get("state"));
        }
        change.action = REPLY;
        assertEquals("OK", service.change(9, change).get("state"));
        verify(google).reply("access", "top", "private draft");
        top.put("moderationStatus", "heldForReview");
        for (TkYouTubeCommentService.Action action : new TkYouTubeCommentService.Action[]{APPROVE, REJECT}) {
            change.action = action; change.requestId = UUID.randomUUID().toString();
            assertEquals("OK", service.change(9, change).get("state"));
            verify(google).moderate("access", "top", action == APPROVE);
        }
        top.putObject("authorChannelId").put("value", "UC_1");
        change.action = EDIT; change.requestId = UUID.randomUUID().toString();
        assertEquals("OK", service.change(9, change).get("state"));
        verify(google).edit("access", "top", "private draft");
    }

    @Test void pendingReplyCanOnlyBeModeratedWhileStillHeldUnderSameParent() {
        filter.held = true; filter.page = "page2";
        ObjectNode result = TkChannelHttp.JSON.createObjectNode();
        result.putArray("items").add(thread);
        ObjectNode fields = thread.putObject("replies").putArray("comments").addObject().put("id", "child")
                .putObject("snippet").put("parentId", "top").put("moderationStatus", "heldForReview");
        when(google.threads("access", "abcdefghijk", true, null, "page2")).thenReturn(result);
        assertTrue(service.list(9, filter).toString().contains("child"));
        change.review = filter; change.commentId = "child"; change.action = APPROVE;
        assertEquals("OK", service.change(9, change).get("state"));
        verify(google).moderate("access", "child", true);
        fields.put("moderationStatus", "published");
        change.action = REJECT; change.requestId = UUID.randomUUID().toString();
        assertEquals("NOT_ALLOWED", service.change(9, change).get("state"));
        verify(google, never()).moderate("access", "child", false);
    }

    @Test void encodesSearchAndAcceptsEmptyModerationResponse() {
        TkChannelHttp http = mock(TkChannelHttp.class);
        TkYouTubeCommentClient api = new TkYouTubeCommentClient(http);
        ObjectNode result = TkChannelHttp.JSON.createObjectNode(); result.putArray("items");
        when(http.json(eq("GET"), contains("searchTerms=a%26b%2Bc"), eq("Bearer access"), isNull(), eq(false))).thenReturn(result);
        assertSame(result, api.threads("access", "abcdefghijk", true, "a&b+c", "p="));
        when(http.send(eq("POST"), endsWith("/comments/setModerationStatus?id=top&moderationStatus=published"),
                eq("Bearer access"), isNull(), isNull(), anyMap(), eq(true))).thenReturn(new TkChannelHttp.Response(204, null, null, null));
        api.moderate("access", "top", true);
    }

    @Test void supplementalConsentCannotReplaceAnotherChannelOrDowngradePublishing() throws Exception {
        String state = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA";
        TkChannelProperties props = new TkChannelProperties();
        TkChannelProperties.Credentials cfg = props.getYoutube();
        cfg.setClientId("client"); cfg.setClientSecret("test"); cfg.setEnabled(true); cfg.setRedirectUri("https://example.test/callback");
        assertFalse(new TkChannelOAuthClient(null).authorization("youtube", cfg, state, "verifier").contains("force-ssl"));
        TkSocialAuthSessionMapper sessions = mock(TkSocialAuthSessionMapper.class);
        TkSocialAuthSessionDO session = new TkSocialAuthSessionDO();
        session.setId(1L); session.setTenantId(1L); session.setCompanyId(2L); session.setCreator("3"); session.setPlatform("youtube");
        when(sessions.findByStateHash(TkSocialAuthService.hash(state))).thenReturn(session);
        when(sessions.claim(eq(1L), any(), any(), any())).thenReturn(1);
        when(sessions.finish(eq(1L), any(), any(), any(), any(), any())).thenReturn(1);
        TkOpenXAuthService open = mock(TkOpenXAuthService.class);
        when(open.handleOfficialCallback("youtube", "code", state, null, null)).thenReturn(TkOpenXCallbackOutcome.unhandled());
        TkSocialTokenCipher cipher = mock(TkSocialTokenCipher.class);
        when(cipher.decrypt(null, TkSocialAuthService.sessionContext(session))).thenReturn("comments:4:verifier");
        TkChannelOAuthClient oauth = mock(TkChannelOAuthClient.class);
        ObjectNode grant = TkChannelHttp.JSON.createObjectNode().put("access_token", "access").put("refresh_token", "refresh").put("expires_in", 3600);
        when(oauth.exchange("youtube", cfg, "code", "verifier")).thenReturn(grant);
        when(oauth.account("youtube", "access")).thenReturn(TkChannelHttp.JSON.readTree("{\"id\":\"UC_1\"}"));
        TkSocialAccountMapper mapper = mock(TkSocialAccountMapper.class);
        TkChannelAccountService auth = new TkChannelAccountService(props, oauth, mapper, sessions, null, cipher,
                new DataSourceTransactionManager(source), null, open);
        assertFalse(auth.callback("youtube", "code", state, null, null));
        grant.put("scope", TkChannelOAuthClient.COMMENTS);
        assertFalse(auth.callback("youtube", "code", state, null, null));
        verify(mapper, never()).insert(any(TkSocialAccountDO.class));
        verify(mapper, never()).updateById(any(TkSocialAccountDO.class));
        when(mapper.findExternal(1L, "youtube", "UC_1")).thenReturn(account);
        when(mapper.selectOne(any())).thenReturn(account);
        assertTrue(auth.callback("youtube", "code", state, null, null));
        verify(mapper).updateById(account);
    }
}
