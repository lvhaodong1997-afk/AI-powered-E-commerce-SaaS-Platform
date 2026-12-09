package cn.iocoder.yudao.module.tk.service.tiktokbusiness;

import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokBusinessAccountDO;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokTtoTcmAccountDO;
import cn.iocoder.yudao.module.tk.dal.mysql.TkTiktokTtoTcmAccountMapper;
import cn.iocoder.yudao.module.tk.framework.openapi.TkOpenApiException;
import cn.iocoder.yudao.module.tk.service.scope.TkDataScopeService;
import cn.iocoder.yudao.module.tk.service.scope.TkUserScope;
import cn.iocoder.yudao.module.tk.service.tiktoktcm.TkTiktokTtoTcmTokenCipher;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.client.j2se.MatrixToImageWriter;
import com.google.zxing.qrcode.QRCodeWriter;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkTiktokOneSavedInvites.JoinState;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class TkTiktokOneSavedInvitesTest {
    private static final String LINK = "https://www.tiktok.com/t/ZS9Test-AbC/?x=%2F";
    private final TkDataScopeService scope = mock(TkDataScopeService.class);
    private final TkTiktokBusinessAccountService accounts = mock(TkTiktokBusinessAccountService.class);
    private final TkTiktokBusinessTokenService tokens = mock(TkTiktokBusinessTokenService.class);
    private final TkTiktokBusinessApiClient api = mock(TkTiktokBusinessApiClient.class);
    private final TkTiktokOneJoinProbe probe = mock(TkTiktokOneJoinProbe.class);
    private JdbcTemplate jdbc;
    private TkTiktokOneSavedInvites invites;
    private TkTiktokOneJoinedCampaigns joins;

    @BeforeEach
    void setup() {
        jdbc = new JdbcTemplate(new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", ""));
        jdbc.execute("CREATE TABLE tk_tiktok_one_saved_invite (id CHAR(36) PRIMARY KEY,tenant_id BIGINT,"
                + "company_id BIGINT,user_id BIGINT,invite_link VARCHAR(1024),link_hash CHAR(64),remark VARCHAR(200),"
                + "updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,UNIQUE(tenant_id,company_id,user_id,link_hash))");
        jdbc.execute("CREATE TABLE tk_tiktok_one_campaign_join (id BIGINT AUTO_INCREMENT PRIMARY KEY,"
                + "tenant_id BIGINT,company_id BIGINT,business_account_id BIGINT,open_id VARCHAR_IGNORECASE(128),"
                + "official_invite_link VARCHAR_IGNORECASE(1024),join_status VARCHAR(32),tiktok_request_id VARCHAR(128),"
                + "fail_reason VARCHAR(1024),create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,"
                + "joined_time TIMESTAMP,creator VARCHAR(64) DEFAULT '',deleted BOOLEAN DEFAULT FALSE)");
        joins = new TkTiktokOneJoinedCampaigns(jdbc);
        invites = new TkTiktokOneSavedInvites(jdbc, scope, accounts, tokens, api, joins, probe);
        setOwner(1, 2, 7);
    }

    @Test
    void stripsOnlyKnownFragmentParameters() {
        assertEquals(LINK, TkTiktokOneSavedInvites.clean(LINK + "#linkSource=QRCode"));
        assertEquals(LINK + "#joinSource=1&x=%2f", TkTiktokOneSavedInvites.clean(
                LINK + "#joinSource=1&linkSource=DirectLink&x=%2f"));
        assertEquals(LINK + "#linkSource=Other", TkTiktokOneSavedInvites.clean(LINK + "#linkSource=Other"));
        assertThrows(IllegalArgumentException.class, () -> TkTiktokOneSavedInvites.clean("https://tiktok.com.example.org/t/123"));
    }

    @Test
    void extractsInvitationFromPngWithoutResolvingIt() throws Exception {
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        MatrixToImageWriter.writeToStream(new QRCodeWriter().encode(LINK + "#linkSource=QRCode",
                BarcodeFormat.QR_CODE, 300, 300), "PNG", png);
        assertEquals(List.of(LINK), TkTiktokOneSavedInvites.decode(
                new MockMultipartFile("file", "poster.png", "image/png", png.toByteArray())));
        assertThrows(IllegalArgumentException.class, () -> TkTiktokOneSavedInvites.decode(
                new MockMultipartFile("file", "not-image.png", "image/png", new byte[]{1, 2, 3})));
    }

    @Test
    void returnsAllOfficialChoicesFromAJpeg() throws Exception {
        BufferedImage poster = new BufferedImage(900, 300, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = poster.createGraphics();
        String second = "https://www.tiktok.com/t/Second/";
        try {
            List<String> codes = List.of(LINK, second, "https://example.org/no");
            for (int i = 0; i < codes.size(); i++) {
                graphics.drawImage(MatrixToImageWriter.toBufferedImage(new QRCodeWriter().encode(codes.get(i),
                        BarcodeFormat.QR_CODE, 300, 300)), i * 300, 0, null);
            }
        } finally {
            graphics.dispose();
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageIO.write(poster, "JPEG", bytes);
        List<String> decoded = TkTiktokOneSavedInvites.decode(new MockMultipartFile("file", "poster.jpg", "image/jpeg", bytes.toByteArray()));
        assertEquals(java.util.Set.of(LINK, second), new java.util.HashSet<>(decoded));
    }

    @Test
    void readsSmallLowContrastQrOnDarkJpegPoster() throws Exception {
        String link = "https://www.tiktok.com/t/Example/";
        BufferedImage code = MatrixToImageWriter.toBufferedImage(new QRCodeWriter().encode(link + "#linkSource=QRCode",
                BarcodeFormat.QR_CODE, 37, 37, Map.of(EncodeHintType.MARGIN, 0, EncodeHintType.QR_VERSION, 5)));
        BufferedImage poster = new BufferedImage(450, 850, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = poster.createGraphics();
        try {
            graphics.setColor(new Color(20, 38, 41));
            graphics.fillRect(0, 0, 450, 850);
            graphics.setColor(Color.WHITE);
            graphics.fillRoundRect(331, 661, 87, 87, 12, 12);
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.drawImage(code, 335, 665, 79, 79, null);
        } finally {
            graphics.dispose();
        }
        for (int y = 665; y < 744; y++) {
            for (int x = 335; x < 414; x++) {
                int level = 60 + (poster.getRGB(x, y) & 255) * 195 / 255;
                poster.setRGB(x, y, level * 0x010101);
            }
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageIO.write(poster, "JPEG", bytes);
        assertEquals(List.of(link), invites.decodePoster(
                new MockMultipartFile("file", "poster.jpg", "image/jpeg", bytes.toByteArray())));
    }

    @Test
    void distinguishesUnreadableQrFromUnsupportedLinks() throws Exception {
        ByteArrayOutputStream blank = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(300, 300, BufferedImage.TYPE_INT_RGB), "PNG", blank);
        assertEquals("图片中未识别到二维码", assertThrows(TkOpenApiException.class, () -> invites.decodePoster(
                new MockMultipartFile("file", "blank.png", "image/png", blank.toByteArray()))).getMessage());

        ByteArrayOutputStream other = new ByteArrayOutputStream();
        MatrixToImageWriter.writeToStream(new QRCodeWriter().encode("https://example.org/", BarcodeFormat.QR_CODE,
                300, 300), "PNG", other);
        assertEquals("已识别到二维码，但不是支持的 TikTok 官方邀请链接", assertThrows(TkOpenApiException.class,
                () -> invites.decodePoster(new MockMultipartFile("file", "other.png", "image/png", other.toByteArray())))
                .getMessage());
    }

    @Test
    void savesOnlyCleanLinksAndIsolatesEveryOwnerDimension() {
        TkTiktokOneSavedInvites.Invite original = save(LINK + "#linkSource=DirectLink", "original");
        assertEquals(LINK, original.getInviteLink());
        assertEquals(original, save(LINK + "#linkSource=QRCode", "ignored"));
        assertNotEquals(original.getId(), save(LINK.replace("AbC", "abc"), "case-sensitive").getId());
        TkTiktokOneSavedInvites.RemarkRequest remark = new TkTiktokOneSavedInvites.RemarkRequest();
        remark.setRemark("updated");
        assertEquals("updated", invites.updateRemark(original.getId(), remark).getRemark());
        assertEquals("updated", save(LINK, "ignored").getRemark());

        for (long[] owner : new long[][]{{2, 2, 7}, {1, 3, 7}, {1, 2, 8}}) {
            setOwner(owner[0], owner[1], owner[2]);
            assertEquals(List.of(), invites.list());
            assertThrows(TkOpenApiException.class, () -> invites.updateRemark(original.getId(), remark));
            assertNotEquals(original.getId(), save(LINK, "private").getId());
        }
        verifyNoInteractions(api, accounts, tokens);
    }

    @Test
    void onlyConfirmedOutcomesUnlockTheSavedLinkAndSkipRepeatedJoins() throws Exception {
        String id = save(LINK, "test").getId();
        TkTiktokBusinessAccountDO account = TkTiktokBusinessAccountDO.builder().id(4L).companyId(2L).openId("open").build();
        account.setTenantId(1L);
        when(accounts.getAuthorizedAccount(4L)).thenReturn(account);
        when(tokens.getValidAccessToken(4L)).thenReturn("test-token");
        ObjectMapper json = new ObjectMapper();
        when(api.joinCreatorCampaign(eq("test-token"), argThat(body -> LINK.equals(body.get("tto_invite_link")))))
                .thenThrow(new IllegalStateException("timeout"))
                .thenReturn(json.readTree("{\"code\":4,\"message\":\"already joined\"}"), json.readTree("{\"code\":0}"));

        assertEquals(JoinState.NEEDS_JOIN, invites.status(4L, id));
        assertEquals(LINK, invites.resolveForAccount(4L, id));
        assertThrows(TkOpenApiException.class, () -> invites.requireJoined(4L, id));
        assertEquals(JoinState.UNKNOWN, invites.join(4L, id));
        assertEquals(JoinState.UNKNOWN, invites.status(4L, id));
        assertEquals(JoinState.JOIN_FAILED, invites.join(4L, id));
        assertEquals(JoinState.JOIN_FAILED, invites.status(4L, id));
        assertEquals(JoinState.JOINED_CONFIRMED, invites.join(4L, id));
        assertEquals(JoinState.JOINED_CONFIRMED, invites.join(4L, id));
        assertEquals(LINK, invites.requireJoined(4L, id));
        verify(api, times(3)).joinCreatorCampaign(anyString(), anyMap());

        account.setOpenId("OPEN");
        assertEquals(JoinState.NEEDS_JOIN, invites.status(4L, id));
        joins.record(account, LINK + "#linkSource=QRCode", JoinState.JOINED_CONFIRMED, null);
        assertEquals(JoinState.JOINED_CONFIRMED, invites.status(4L, id));
        assertEquals(JoinState.NEEDS_JOIN, joins.status(account, LINK.replace("AbC", "abc")));
        String withFragment = LINK + "#keep=1";
        String withMarker = LINK + "#linkSource=DirectLink&keep=1";
        joins.record(account, withMarker, JoinState.JOINED_CONFIRMED, null);
        assertEquals(JoinState.JOINED_CONFIRMED, joins.status(account, withFragment));
        assertEquals(false, joins.contains(account, withFragment));
        assertEquals(true, joins.contains(account, withMarker));

        account.setCompanyId(3L);
        assertThrows(TkOpenApiException.class, () -> invites.status(4L, id));
        assertThrows(TkOpenApiException.class, () -> invites.resolveForAccount(4L, id));
        account.setCompanyId(1L); // Shared site OAuth account.
        assertEquals(LINK, invites.resolveForAccount(4L, id));
        account.setTenantId(9L);
        assertThrows(TkOpenApiException.class, () -> invites.resolveForAccount(4L, id));
    }

    @Test
    void verificationPreservesManualConfirmationAndFailedAttemptWithoutJoining() {
        String id = save(LINK, "test").getId();
        TkTiktokBusinessAccountDO account = TkTiktokBusinessAccountDO.builder().id(4L).companyId(2L).openId("open").build();
        account.setTenantId(1L);
        when(accounts.getAuthorizedAccount(4L)).thenReturn(account);
        jdbc.update("INSERT INTO tk_tiktok_one_campaign_join (tenant_id,company_id,business_account_id,open_id,official_invite_link,join_status,fail_reason) VALUES (1,2,4,'open',?,'JOIN_FAILED','40002')", LINK);
        jdbc.update("INSERT INTO tk_tiktok_one_campaign_join (tenant_id,company_id,business_account_id,open_id,official_invite_link,join_status,creator) VALUES (1,2,4,'open',?,'JOINED_CONFIRMED','manual:user-reported-joined')", LINK);
        when(probe.check(1L, 2L, LINK)).thenReturn(TkTiktokOneJoinProbe.Outcome.CAMPAIGN_NOT_FOUND);

        TkTiktokOneSavedInvites.JoinVerification result = invites.verifyJoin(4L, id);
        assertEquals(TkTiktokOneJoinProbe.Outcome.CAMPAIGN_NOT_FOUND, result.getOutcome());
        assertEquals(JoinState.JOINED_CONFIRMED, result.getDetail().getState());
        assertEquals(TkTiktokOneSavedInvites.JoinSource.MANUAL, result.getDetail().getSource());
        assertNotEquals(null, result.getDetail().getConfirmedAt());
        assertEquals(Integer.valueOf(1), jdbc.queryForObject("SELECT COUNT(*) FROM tk_tiktok_one_campaign_join WHERE fail_reason='40002'", Integer.class));
        verifyNoInteractions(api, tokens);

        setOwner(1, 2, 8);
        assertThrows(TkOpenApiException.class, () -> invites.verifyJoin(4L, id));
        verify(probe, times(1)).check(1L, 2L, LINK);
    }

    @Test
    void usesRecordedOfficialReceiptWithoutAnotherProviderRequest() throws Exception {
        String id = save(LINK, "test").getId();
        TkTiktokBusinessAccountDO account = TkTiktokBusinessAccountDO.builder().id(4L).companyId(2L).openId("open").build();
        account.setTenantId(1L);
        when(accounts.getAuthorizedAccount(4L)).thenReturn(account);
        jdbc.update("INSERT INTO tk_tiktok_one_campaign_join (tenant_id,company_id,business_account_id,open_id,official_invite_link,join_status,creator) VALUES (1,2,4,'open',?,'JOINED_CONFIRMED','manual:user-reported-joined')", LINK);
        joins.recordSuccess(account, LINK, new ObjectMapper().readTree("{\"code\":0,\"data\":{}}"));

        TkTiktokOneSavedInvites.JoinVerification result = invites.verifyJoin(4L, id);
        assertEquals(TkTiktokOneJoinProbe.Outcome.RECORDED_OFFICIAL, result.getOutcome());
        assertEquals(TkTiktokOneSavedInvites.JoinSource.OFFICIAL, result.getDetail().getSource());
        verifyNoInteractions(probe, api, tokens);
    }

    @Test
    void missingMatchDoesNotCreateJoinEvidence() {
        String id = save(LINK, "test").getId();
        TkTiktokBusinessAccountDO account = TkTiktokBusinessAccountDO.builder().id(4L).companyId(2L).openId("open").build();
        account.setTenantId(1L);
        when(accounts.getAuthorizedAccount(4L)).thenReturn(account);
        when(probe.check(1L, 2L, LINK)).thenReturn(TkTiktokOneJoinProbe.Outcome.CAMPAIGN_NOT_FOUND);

        assertEquals(JoinState.NEEDS_JOIN, invites.verifyJoin(4L, id).getDetail().getState());
        assertEquals(Integer.valueOf(0), jdbc.queryForObject("SELECT COUNT(*) FROM tk_tiktok_one_campaign_join", Integer.class));
        verifyNoInteractions(api, tokens);
    }

    @Test
    void onlyUsesBrandCredentialsFromTheSameTenantAndCompany() throws Exception {
        TkTiktokTtoTcmAccountMapper brands = mock(TkTiktokTtoTcmAccountMapper.class);
        TkTiktokTtoTcmTokenCipher cipher = mock(TkTiktokTtoTcmTokenCipher.class);
        TkTiktokOneJoinProbe lookup = new TkTiktokOneJoinProbe(brands, cipher, api);
        TkTiktokTtoTcmAccountDO brand = TkTiktokTtoTcmAccountDO.builder().companyId(2L).status(0)
                .ttoTcmAccountId("123").accessTokenCipher("encrypted").build();
        brand.setTenantId(9L);
        when(brands.selectFirstAuthorized(2L)).thenAnswer(invocation -> {
            assertEquals(Long.valueOf(1L), TenantContextHolder.getTenantId());
            return brand;
        });
        assertEquals(TkTiktokOneJoinProbe.Outcome.AUTH_REQUIRED, lookup.check(1L, 2L, LINK));
        brand.setTenantId(1L);
        brand.setCompanyId(9L);
        assertEquals(TkTiktokOneJoinProbe.Outcome.AUTH_REQUIRED, lookup.check(1L, 2L, LINK));
        verifyNoInteractions(cipher, api);

        brand.setCompanyId(2L);
        when(cipher.decryptForVerification("encrypted")).thenReturn("token");
        when(api.listTcmCampaigns("token", "123")).thenReturn(new ObjectMapper().readTree(
                "{\"code\":0,\"data\":{\"campaigns\":[],\"page_info\":{\"total_page\":0}}}"));
        assertEquals(TkTiktokOneJoinProbe.Outcome.CAMPAIGN_NOT_FOUND, lookup.check(1L, 2L, LINK));
        verify(api).listTcmCampaigns("token", "123");
        verifyNoMoreInteractions(api);
    }

    @Test
    void campaignAndCreatorListDoNotProveParticipation() throws Exception {
        ObjectMapper json = new ObjectMapper();
        String page = "{\"code\":0,\"data\":{\"page_info\":{\"total_page\":1},\"campaigns\":["
                + "{\"campaign_id\":\"123\",\"invite_link\":\"" + LINK + "\",\"handle_names\":[\"creator\"]}]}}";
        assertEquals(TkTiktokOneJoinProbe.Outcome.NO_PARTICIPATION_EVIDENCE,
                TkTiktokOneJoinProbe.inspect(json.readTree(page), LINK));
        assertEquals(TkTiktokOneJoinProbe.Outcome.CAMPAIGN_NOT_FOUND,
                TkTiktokOneJoinProbe.inspect(json.readTree(page), LINK.replace("AbC", "abc")));
        assertEquals(TkTiktokOneJoinProbe.Outcome.SCAN_LIMIT,
                TkTiktokOneJoinProbe.inspect(json.readTree(page.replace("total_page\":1", "total_page\":2")), LINK + "&other=1"));
        assertEquals(TkTiktokOneJoinProbe.Outcome.QUERY_UNAVAILABLE,
                TkTiktokOneJoinProbe.inspect(json.readTree("{\"code\":40002}"), LINK));
    }

    @Test
    void distinguishesExactOngoingCollabFromOtherRejectionsAndKeepsPublishLocked() throws Exception {
        String id = save(LINK, "test").getId();
        TkTiktokBusinessAccountDO account = TkTiktokBusinessAccountDO.builder().id(4L).companyId(2L).openId("open").build();
        account.setTenantId(1L);
        when(accounts.getAuthorizedAccount(4L)).thenReturn(account);
        when(tokens.getValidAccessToken(4L)).thenReturn("test-token");
        ObjectMapper json = new ObjectMapper();
        when(api.joinCreatorCampaign(anyString(), anyMap())).thenReturn(
                json.readTree("{\"code\":4,\"message\":\"HasOngoingCollabs\",\"request_id\":\"request-1\"}"),
                json.readTree("{\"code\":4,\"message\":\"NotHasOngoingCollabs\"}"),
                json.readTree("{\"error\":\"InviteExpired\",\"message\":\"Invite expired: https://example.org/?token=secret\"}"));

        assertEquals(JoinState.UNKNOWN, invites.join(4L, id));
        assertEquals(JoinState.UNKNOWN, invites.status(4L, id));
        assertThrows(TkOpenApiException.class, () -> invites.requireJoined(4L, id));
        assertEquals("HasOngoingCollabs", latestReason());
        assertEquals(true, invites.joinDetail(4L, id).isOngoingCollabs());
        assertEquals("request-1", invites.joinDetail(4L, id).getRequestId());
        assertNotEquals(null, invites.joinDetail(4L, id).getAttemptedAt());
        assertEquals(JoinState.NEEDS_JOIN, invites.joinDetail(4L, save(LINK + "&different=1", "other").getId()).getState());
        assertEquals(JoinState.JOIN_FAILED, invites.join(4L, id));
        assertEquals("4: NotHasOngoingCollabs", latestReason());
        assertEquals(false, invites.joinDetail(4L, id).isOngoingCollabs());
        assertEquals("4: NotHasOngoingCollabs", invites.joinDetail(4L, id).getReason());
        assertEquals(JoinState.JOIN_FAILED, invites.join(4L, id));
        assertEquals("InviteExpired", latestReason());
        assertEquals(JoinState.UNKNOWN, TkTiktokOneSavedInvites.classify(json.readTree("{\"code\":0,\"message\":\"HasOngoingCollabs\"}")));
        joins.record(account, LINK, JoinState.JOIN_FAILED, null);
        assertEquals(null, invites.joinDetail(4L, id).getReason());
        setOwner(2, 2, 7);
        assertThrows(TkOpenApiException.class, () -> invites.joinDetail(4L, id));
    }

    private String latestReason() {
        return jdbc.queryForObject("SELECT fail_reason FROM tk_tiktok_one_campaign_join ORDER BY id DESC LIMIT 1", String.class);
    }

    private void setOwner(long tenant, long company, long user) {
        when(scope.getCurrentScope()).thenReturn(new TkUserScope(user, tenant, "TENANT_ADMIN", company));
        when(scope.getWritableCompanyId(null)).thenReturn(company);
    }

    private TkTiktokOneSavedInvites.Invite save(String link, String remark) {
        TkTiktokOneSavedInvites.SaveRequest request = new TkTiktokOneSavedInvites.SaveRequest();
        request.setInviteLink(link);
        request.setRemark(remark);
        return invites.save(request);
    }
}
