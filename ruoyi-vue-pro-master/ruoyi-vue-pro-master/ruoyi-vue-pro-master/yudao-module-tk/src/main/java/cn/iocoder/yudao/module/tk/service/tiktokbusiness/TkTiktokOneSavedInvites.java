package cn.iocoder.yudao.module.tk.service.tiktokbusiness;

import cn.hutool.crypto.digest.DigestUtil;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokBusinessAccountDO;
import cn.iocoder.yudao.module.tk.service.scope.TkDataScopeService;
import cn.iocoder.yudao.module.tk.service.scope.TkUserScope;
import cn.iocoder.yudao.module.tk.service.tiktokone.TkTiktokOneAttachRules;
import cn.iocoder.yudao.module.tk.service.tiktokone.TkTiktokOneInviteLinkRules;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.databind.JsonNode;
import com.google.zxing.Binarizer;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.NotFoundException;
import com.google.zxing.Result;
import com.google.zxing.client.j2se.BufferedImageLuminanceSource;
import com.google.zxing.common.GlobalHistogramBinarizer;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.multi.qrcode.QRCodeMultiReader;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.Value;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkBusinessSubmissionService.invalid;
import static cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkBusinessSubmissionService.missing;

@Service
@RequiredArgsConstructor
@Slf4j
public class TkTiktokOneSavedInvites {
    private static final String SELECT = "SELECT id,invite_link,remark FROM tk_tiktok_one_saved_invite"
            + " WHERE tenant_id=? AND company_id=? AND user_id=?";
    private static final RowMapper<Invite> ROW = (rs, index) -> new Invite(rs.getString(1), rs.getString(2), rs.getString(3));
    private static final byte[] PNG = {(byte) 137, 80, 78, 71, 13, 10, 26, 10};
    private static final int MAX_FILE_BYTES = 8 * 1024 * 1024;
    static final String ONGOING_COLLABS = "HasOngoingCollabs";

    private final JdbcTemplate jdbc;
    private final TkDataScopeService scope;
    private final TkTiktokBusinessAccountService accounts;
    private final TkTiktokBusinessTokenService tokens;
    private final TkTiktokBusinessApiClient api;
    private final TkTiktokOneJoinedCampaigns joins;
    private final TkTiktokOneJoinProbe probe;

    public List<Invite> list() {
        Owner owner = owner();
        return jdbc.query(SELECT + " ORDER BY updated_at DESC,id DESC", ROW, owner.tenant, owner.company, owner.user);
    }

    public Invite save(SaveRequest request) {
        Owner owner = owner();
        if (request == null || request.inviteLink == null || request.inviteLink.length() > 2048) {
            throw invalid("请输入有效的 TikTok 官方 HTTPS 邀请链接");
        }
        String link;
        try {
            link = clean(request.inviteLink);
        } catch (IllegalArgumentException ex) {
            throw invalid("请输入有效的 TikTok 官方 HTTPS 邀请链接（最多 1024 字符）");
        }
        String remark = remark(request.remark);
        String hash = DigestUtil.sha256Hex(link);
        String id = UUID.randomUUID().toString();
        try {
            jdbc.update("INSERT INTO tk_tiktok_one_saved_invite (id,tenant_id,company_id,user_id,invite_link,link_hash,remark)"
                            + " VALUES (?,?,?,?,?,?,?)", id, owner.tenant, owner.company, owner.user, link, hash, remark);
            return new Invite(id, link, remark);
        } catch (DuplicateKeyException ex) {
            // A repeated import never overwrites the user's existing remark.
            return jdbc.query(SELECT + " AND link_hash=?", ROW, owner.tenant, owner.company, owner.user, hash)
                    .stream().filter(row -> row.inviteLink.equals(link)).findFirst().orElseThrow(() -> ex);
        }
    }

    public Invite updateRemark(String id, RemarkRequest request) {
        Owner owner = owner();
        Invite old = require(owner, id);
        if (request == null) throw invalid("请求不能为空");
        String remark = remark(request.remark);
        jdbc.update("UPDATE tk_tiktok_one_saved_invite SET remark=?,updated_at=CURRENT_TIMESTAMP"
                        + " WHERE tenant_id=? AND company_id=? AND user_id=? AND id=?",
                remark, owner.tenant, owner.company, owner.user, id);
        return new Invite(old.id, old.inviteLink, remark);
    }

    public JoinState status(long accountId, String id) {
        return joinDetail(accountId, id).getState();
    }

    public JoinDetail joinDetail(long accountId, String id) {
        Owner owner = owner();
        return joins.detail(account(owner, accountId, false), require(owner, id).inviteLink);
    }

    public JoinVerification verifyJoin(long accountId, String id) {
        Owner owner = owner();
        String invite = require(owner, id).inviteLink;
        TkTiktokBusinessAccountDO account = account(owner, accountId, false);
        JoinDetail detail = joins.detail(account, invite);
        if (detail.getSource() == JoinSource.OFFICIAL) {
            return new JoinVerification(detail, TkTiktokOneJoinProbe.Outcome.RECORDED_OFFICIAL);
        }
        TkTiktokOneJoinProbe.Outcome outcome = probe.check(owner.tenant, owner.company, invite);
        detail = joins.detail(account, invite);
        return new JoinVerification(detail, detail.getSource() == JoinSource.OFFICIAL
                ? TkTiktokOneJoinProbe.Outcome.RECORDED_OFFICIAL : outcome);
    }

    public String resolveForAccount(long accountId, String id) {
        Owner owner = owner();
        account(owner, accountId, true);
        return require(owner, id).inviteLink;
    }

    public String requireJoined(long accountId, String id) {
        Owner owner = owner();
        String link = require(owner, id).inviteLink;
        if (joins.status(account(owner, accountId, true), link) != JoinState.JOINED_CONFIRMED) {
            throw invalid("请先确认达人已加入本项目");
        }
        return link;
    }

    public JoinState join(long accountId, String id) {
        Owner owner = owner();
        String link = require(owner, id).inviteLink;
        TkTiktokBusinessAccountDO account = account(owner, accountId, true);
        if (joins.status(account, link) == JoinState.JOINED_CONFIRMED) return JoinState.JOINED_CONFIRMED;
        String token = tokens.getValidAccessToken(accountId);
        JoinState result;
        JsonNode response = null;
        try {
            response = api.joinCreatorCampaign(token, TkTiktokOneAttachRules.joinBody(account.getOpenId(), link));
            result = classify(response);
        } catch (RuntimeException ex) {
            log.warn("[joinSavedInvite][uncertain join for account({}), errorType({})]", accountId, ex.getClass().getSimpleName());
            result = JoinState.UNKNOWN;
        }
        try {
            joins.record(account, link, result, response);
        } catch (org.springframework.dao.DataAccessException ex) {
            log.warn("[joinSavedInvite][could not persist outcome for account({}), errorType({})]", accountId, ex.getClass().getSimpleName());
            return JoinState.UNKNOWN;
        }
        return result;
    }

    static JoinState classify(JsonNode response) {
        if (hasOngoingCollabs(response)) return JoinState.UNKNOWN;
        if (TkTiktokOneJoinedCampaigns.confirmed(response)) return JoinState.JOINED_CONFIRMED;
        return response != null && response.isObject()
                && (errorCode(response) != null || TkTiktokBusinessApiClient.isBusinessError(response))
                ? JoinState.JOIN_FAILED : JoinState.UNKNOWN;
    }

    static boolean hasOngoingCollabs(JsonNode response) {
        if (response == null) return false;
        for (String field : Arrays.asList("code", "error", "message")) {
            if (ONGOING_COLLABS.equals(response.path(field).textValue())) return true;
        }
        return false;
    }

    static String joinReason(JoinState state, JsonNode response) {
        if (response == null) return null;
        if (state == JoinState.UNKNOWN && hasOngoingCollabs(response)) return ONGOING_COLLABS;
        if (state != JoinState.JOIN_FAILED) return null;
        String code = safeDetail(errorCode(response));
        String message = safeDetail(response.path("message").textValue());
        if (message == null && code == null) message = safeDetail(response.path("error").textValue());
        if (code == null) return message;
        if (message == null || message.equals(code) || message.length() + code.length() + 2 > 400) return code;
        return code + ": " + message;
    }

    private static String errorCode(JsonNode response) {
        String code = response.path("code").asText();
        if (!"0".equals(code) && code.matches("-?\\d{1,16}|[A-Za-z][A-Za-z0-9_.-]{0,63}")) return code;
        String error = response.path("error").textValue();
        return error != null && error.matches("[A-Za-z][A-Za-z0-9_.-]{0,63}") ? error : null;
    }

    static String safeDetail(String text) {
        if (text == null) return null;
        String value = text.trim();
        // Do not retain links, query parameters, or credential-shaped values in provider messages.
        if (value.isEmpty() || value.length() > 400 || !value.matches("[\\p{L}\\p{N} .,:;!?_()'-]+")
                || value.matches("(?is).*(?:bearer\\s|(?:token|secret|password|aio_?code|authorization)\\s*:|[A-Za-z0-9_-]{24,}).*")) {
            return null;
        }
        return value;
    }

    private TkTiktokBusinessAccountDO account(Owner owner, long id, boolean writable) {
        TkTiktokBusinessAccountDO account = accounts.getAuthorizedAccount(id);
        // Site OAuth assigns the tenant ID as the company for tenant-wide shared accounts.
        if (account.getTenantId() == null || account.getTenantId() != owner.tenant || account.getCompanyId() == null
                || (account.getCompanyId() != owner.company && account.getCompanyId() != owner.tenant)
                || account.getOpenId() == null || account.getOpenId().isEmpty()) throw missing();
        if (writable) scope.validateWritable(account.getTenantId(), account.getCompanyId());
        return account;
    }

    private Owner owner() {
        TkUserScope current = scope.getCurrentScope();
        Long company = current.isPlatformAdmin() ? scope.getWritableCompanyId(null) : current.getCompanyId();
        if (company == null || company <= 0) company = scope.getWritableCompanyId(null);
        if (!current.hasTenantScope() || company == null || current.getUserId() == null) throw missing();
        return new Owner(current.getTenantId(), company, current.getUserId());
    }

    private Invite require(Owner owner, String id) {
        return jdbc.query(SELECT + " AND id=?", ROW, owner.tenant, owner.company, owner.user, id)
                .stream().findFirst().filter(invite -> invite.id.equals(id)).orElseThrow(TkBusinessSubmissionService::missing);
    }

    public List<String> decodePoster(MultipartFile file) {
        owner();
        try {
            List<String> links = decode(file);
            if (!links.isEmpty()) return links;
        } catch (IllegalArgumentException ex) {
            throw invalid(ex.getMessage());
        }
        throw invalid("图片中未识别到二维码");
    }

    private static String remark(String value) {
        if (value != null && value.length() > 200) throw invalid("备注最多 200 字符");
        return value == null ? "" : value.trim();
    }

    static String clean(String value) {
        String link = TkTiktokOneInviteLinkRules.requireOfficialInviteLink(value);
        int fragment = link.indexOf('#');
        if (fragment >= 0) {
            List<String> parts = Arrays.asList(link.substring(fragment + 1).split("&", -1));
            List<String> remaining = parts.stream().filter(part -> !part.equals("linkSource=DirectLink")
                    && !part.equals("linkSource=QRCode")).collect(Collectors.toList());
            if (parts.size() != remaining.size()) {
                link = link.substring(0, fragment) + (remaining.isEmpty() ? "" : "#" + String.join("&", remaining));
            }
        }
        if (link.length() > 1024) throw new IllegalArgumentException("Invitation URL is too long");
        return link;
    }

    static List<String> decode(MultipartFile file) {
        if (file == null || file.isEmpty() || file.getSize() > MAX_FILE_BYTES) {
            throw new IllegalArgumentException("请选择不超过 8 MB 的 PNG 或 JPEG 海报");
        }
        Set<String> links = new LinkedHashSet<>();
        try (BufferedInputStream source = new BufferedInputStream(file.getInputStream())) {
            source.mark(PNG.length);
            byte[] header = new byte[PNG.length];
            new DataInputStream(source).readFully(header);
            source.reset();
            String format = Arrays.equals(header, PNG) ? "PNG"
                    : header[0] == (byte) 0xff && header[1] == (byte) 0xd8 && header[2] == (byte) 0xff ? "JPEG" : null;
            if (format == null) throw new IllegalArgumentException("仅支持 PNG 或 JPEG 图片");
            try (ImageInputStream image = new MemoryCacheImageInputStream(source)) {
                Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName(format);
                if (!readers.hasNext()) throw new IllegalArgumentException("无法读取图片");
                ImageReader reader = readers.next();
                try {
                    reader.setInput(image, true, true);
                    if ((long) reader.getWidth(0) * reader.getHeight(0) > 16_000_000) {
                        throw new IllegalArgumentException("图片分辨率不能超过 1600 万像素");
                    }
                    BufferedImageLuminanceSource luminance = new BufferedImageLuminanceSource(reader.read(0));
                    boolean foundQr = collectLinks(new HybridBinarizer(luminance), links);
                    if (links.isEmpty()) {
                        // Local thresholds can lose small QR finder patterns on dark posters.
                        foundQr |= collectLinks(new GlobalHistogramBinarizer(luminance), links);
                    }
                    if (foundQr && links.isEmpty()) {
                        throw new IllegalArgumentException("已识别到二维码，但不是支持的 TikTok 官方邀请链接");
                    }
                } finally {
                    reader.dispose();
                }
            }
        } catch (IOException ex) {
            throw new IllegalArgumentException("图片无效或无法读取");
        }
        return new ArrayList<>(links);
    }

    private static boolean collectLinks(Binarizer binarizer, Set<String> links) {
        try {
            Result[] results = new QRCodeMultiReader().decodeMultiple(new BinaryBitmap(binarizer),
                    Collections.singletonMap(DecodeHintType.TRY_HARDER, Boolean.TRUE));
            for (Result result : results) {
                try {
                    links.add(clean(result.getText()));
                } catch (IllegalArgumentException ignored) {
                    // Ignore QR content that is not an official HTTPS link.
                }
            }
            return results.length > 0;
        } catch (NotFoundException ignored) {
            return false;
        }
    }

    public enum JoinState { JOINED_CONFIRMED, NEEDS_JOIN, JOIN_FAILED, UNKNOWN }

    public enum JoinSource { OFFICIAL, MANUAL, LEGACY }

    @Value
    public static class JoinDetail {
        JoinState state;
        boolean ongoingCollabs;
        String reason;
        String requestId;
        @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss")
        LocalDateTime attemptedAt;
        JoinSource source;
        @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss")
        LocalDateTime confirmedAt;
    }

    @Value
    public static class JoinVerification {
        JoinDetail detail;
        TkTiktokOneJoinProbe.Outcome outcome;
    }

    @Value
    public static class Invite {
        String id;
        String inviteLink;
        String remark;
    }

    @Data
    public static class RemarkRequest {
        private String remark;
    }

    @Data
    public static class SaveRequest {
        private String inviteLink;
        private String remark;
    }

    @Value
    private static class Owner {
        long tenant;
        long company;
        long user;
    }
}
