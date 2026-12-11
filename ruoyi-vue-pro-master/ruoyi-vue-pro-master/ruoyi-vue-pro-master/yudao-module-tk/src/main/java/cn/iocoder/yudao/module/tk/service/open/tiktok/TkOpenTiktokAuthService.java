package cn.iocoder.yudao.module.tk.service.open.tiktok;

import cn.hutool.core.util.StrUtil;
import cn.hutool.crypto.digest.DigestUtil;
import cn.hutool.extra.qrcode.QrCodeUtil;
import cn.iocoder.yudao.module.tk.controller.open.tiktok.vo.TkOpenTiktokAuthVO;
import cn.iocoder.yudao.module.tk.dal.dataobject.openapi.TkOpenTiktokAuthSessionDO;
import cn.iocoder.yudao.module.tk.dal.dataobject.openapi.TkOpenTiktokConnectionDO;
import cn.iocoder.yudao.module.tk.dal.mysql.openapi.TkOpenTiktokAuthSessionMapper;
import cn.iocoder.yudao.module.tk.dal.mysql.openapi.TkOpenTiktokConnectionMapper;
import cn.iocoder.yudao.module.tk.framework.openapi.*;
import cn.iocoder.yudao.module.tk.service.open.api.TkOpenApiCallbackService;
import cn.iocoder.yudao.module.tk.service.open.platform.TkOpenPublishPlatformAdapter;
import cn.iocoder.yudao.module.tk.service.open.platform.TkOpenPublishPlatformRegistry;
import cn.iocoder.yudao.module.tk.service.open.platform.TkOpenTiktokPlatformAdapter;
import cn.iocoder.yudao.module.tk.service.tiktok.TkTiktokChannelService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.Resource;
import java.time.LocalDateTime;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.nio.charset.StandardCharsets;
import java.util.*;

@Service
@Slf4j
public class TkOpenTiktokAuthService {

    private static final int SESSION_MINUTES = 15;
    private final TkOpenTiktokAuthSessionMapper sessionMapper;
    private final TkOpenTiktokConnectionMapper connectionMapper;
    private final TkOpenPublishPlatformRegistry platformRegistry;
    private final TkOpenApiSecretCipher secretCipher;
    private final TkOpenApiCallbackService callbackService;
    private final TkOpenTiktokVideoRegionService videoRegionService;
    @Resource
    private TkOpenTiktokConnectionTokenService connectionTokenService;
    @Resource
    private TkTiktokChannelService channelService;
    private final String redirectUri;
    private final String launchBaseUrl;

    public TkOpenTiktokAuthService(TkOpenTiktokAuthSessionMapper sessionMapper,
                                   TkOpenTiktokConnectionMapper connectionMapper,
                                   TkOpenPublishPlatformRegistry platformRegistry,
                                   TkOpenApiSecretCipher secretCipher,
                                   TkOpenApiCallbackService callbackService,
                                   TkOpenTiktokVideoRegionService videoRegionService,
                                   @Value("${tk.open-api.tiktok-redirect-uri:https://tkassetplant.fnn.net.cn/admin-api/tk/open/v1/tiktok/auth/callback}")
                                   String redirectUri,
                                   @Value("${tk.open-api.tiktok-launch-base-url:https://tkassetplant.fnn.net.cn/admin-api/tk/open/v1/tiktok/auth/sessions}")
                                   String launchBaseUrl) {
        this.sessionMapper = sessionMapper;
        this.connectionMapper = connectionMapper;
        this.platformRegistry = platformRegistry;
        this.secretCipher = secretCipher;
        this.callbackService = callbackService;
        this.videoRegionService = videoRegionService;
        this.redirectUri = redirectUri;
        this.launchBaseUrl = StrUtil.removeSuffix(launchBaseUrl, "/");
    }

    @Transactional(rollbackFor = Exception.class)
    public TkOpenTiktokAuthVO.SessionResp createSession(TkOpenTiktokAuthVO.SessionCreateReq request) {
        String clientId = TkOpenApiContext.getRequiredPrincipal().getClientId();
        TkOpenTiktokConnectionDO existing = connectionMapper.selectByClientAndExternalAccountId(
                clientId, request.getExternalAccountId());
        String channel = existing == null
                ? (channelService == null ? TkTiktokChannelService.A : channelService.newAuthorizationChannel())
                : TkTiktokChannelService.stored(existing.getChannelId());
        TkOpenPublishPlatformAdapter adapter = platform(channel);
        if (!adapter.isConfigured()) {
            throw TkOpenApiException.unavailable("TIKTOK_CONFIG_REQUIRED", "TikTok application is not configured");
        }
        String state = UUID.randomUUID().toString().replace("-", "");
        String authSessionId = TkOpenApiIds.next("auth");
        String authorizeUrl = null;
        String qrToken = null;
        String qrUrl = null;
        String clientTicket = null;
        if ("REDIRECT".equals(request.getAuthMode()) || "AUTO".equals(request.getAuthMode())) {
            authorizeUrl = adapter.buildAuthorizeUrl(state, redirectUri);
        }
        if ("QR_CODE".equals(request.getAuthMode()) || "AUTO".equals(request.getAuthMode())) {
            clientTicket = TkOpenApiIds.next("ticket");
            TkOpenPublishPlatformAdapter.QrCodeResult result;
            try {
                result = adapter.createQrCode(state);
            } catch (Exception ex) {
                result = new TkOpenPublishPlatformAdapter.QrCodeResult(false, null, null, ex.getMessage());
            }
            if (result.isSuccess() && StrUtil.isNotBlank(result.getToken()) && StrUtil.isNotBlank(result.getUrl())) {
                qrToken = result.getToken();
                qrUrl = applyClientTicket(result.getUrl(), clientTicket);
            } else if ("QR_CODE".equals(request.getAuthMode())) {
                throw TkOpenApiException.unavailable("AUTHORIZATION_FAILED",
                        StrUtil.blankToDefault(result.getFailReason(), "TikTok QR authorization failed"));
            }
        }
        TkOpenTiktokAuthSessionDO session = TkOpenTiktokAuthSessionDO.builder()
                .authSessionId(authSessionId)
                .clientId(clientId)
                .externalAccountId(request.getExternalAccountId())
                .clientState(request.getClientState())
                .authMode(request.getAuthMode())
                .channelId(channel)
                .oauthState(state)
                .clientTicket(clientTicket)
                .qrcodeToken(qrToken)
                .qrcodeUrl(qrUrl)
                .authorizeUrl(authorizeUrl)
                .status("WAITING")
                .expireTime(LocalDateTime.now().plusMinutes(SESSION_MINUTES))
                .build();
        sessionMapper.insert(session);
        return toSessionResp(session);
    }

    @Transactional(rollbackFor = Exception.class)
    public TkOpenTiktokAuthVO.SessionStatusResp getSession(String authSessionId) {
        String clientId = TkOpenApiContext.getRequiredPrincipal().getClientId();
        TkOpenTiktokAuthSessionDO session = requireSessionForUpdate(clientId, authSessionId);
        expireIfNeeded(session);
        if (isQrMode(session.getAuthMode()) && "WAITING".equals(session.getStatus())
                && StrUtil.isNotBlank(session.getQrcodeToken())) {
            pollQrSession(session);
        }
        return toStatusResp(session);
    }

    @Transactional(rollbackFor = Exception.class)
    public TkOpenTiktokAuthVO.SessionStatusResp getPublicSessionStatus(String authSessionId) {
        TkOpenTiktokAuthSessionDO session = sessionMapper.selectByAuthSessionIdForUpdate(authSessionId);
        if (session == null) {
            throw TkOpenApiException.notFound("AUTH_SESSION_NOT_FOUND", "authorization session does not exist");
        }
        expireIfNeeded(session);
        if (isQrMode(session.getAuthMode()) && "WAITING".equals(session.getStatus())
                && StrUtil.isNotBlank(session.getQrcodeToken())) {
            pollQrSession(session);
        }
        TkOpenTiktokAuthVO.SessionStatusResp response = toStatusResp(session);
        // The browser launch poll is public and must not expose the provider identity.
        response.setProviderIdentity(null);
        return response;
    }

    public String renderLaunchPage(String authSessionId) {
        TkOpenTiktokAuthSessionDO session = sessionMapper.selectByAuthSessionId(authSessionId);
        if (session == null) {
            return renderPage("TikTok authorization unavailable", "Authorization session does not exist or has expired", null,
                    null, null);
        }
        String imageUrl = null;
        if (StrUtil.isNotBlank(session.getQrcodeUrl())) {
            try {
                imageUrl = buildQrCodeImageUrl(session.getQrcodeUrl());
            } catch (Exception ex) {
                imageUrl = null;
            }
        }
        String statusUrl = launchBaseUrl + "/" + session.getAuthSessionId() + "/launch/status";
        return renderPage("TikTok authorization", "WAITING".equals(session.getStatus())
                        ? "Complete authorization in the browser or scan the QR code."
                        : session.getStatus(), session.getAuthorizeUrl(), imageUrl, statusUrl);
    }

    public List<TkOpenTiktokAuthVO.ConnectionResp> getConnections(String externalAccountId, String status,
                                                                   String username) {
        if (username != null && !username.matches("[A-Za-z0-9._]{1,32}")) {
            throw TkOpenApiException.badRequest("INVALID_USERNAME", "username must be a TikTok username without @");
        }
        String clientId = TkOpenApiContext.getRequiredPrincipal().getClientId();
        String effectiveStatus = username != null && status == null ? "AUTHORIZED" : status;
        List<TkOpenTiktokAuthVO.ConnectionResp> result = new ArrayList<>();
        TkOpenTiktokAuthVO.VideoRegionResp region = null;
        for (TkOpenTiktokConnectionDO connection : connectionMapper.selectListByClient(
                clientId, externalAccountId, effectiveStatus, username)) {
            TkOpenTiktokAuthVO.ConnectionResp response = toConnectionResp(connection);
            if (username != null && "AUTHORIZED".equals(connection.getAuthStatus())) {
                if (region == null) {
                    try {
                        region = videoRegionService.lookup(connection.getUsername());
                    } catch (Exception ex) {
                        log.warn("[getConnections][video region unavailable for username({}): {}]",
                                connection.getUsername(), ex.toString());
                        region = new TkOpenTiktokAuthVO.VideoRegionResp();
                        region.setStatus("UNAVAILABLE");
                        region.setFetchedAt(LocalDateTime.now());
                    }
                }
                response.setVideoRegion(region);
            }
            result.add(response);
        }
        return result;
    }

    public TkOpenTiktokAuthVO.ConnectionResp refreshProfile(String connectionId) {
        String clientId = TkOpenApiContext.getRequiredPrincipal().getClientId();
        TkOpenTiktokConnectionDO connection = connectionMapper.selectByClientAndConnectionId(clientId, connectionId);
        if (connection == null) {
            throw TkOpenApiException.notFound("CONNECTION_NOT_FOUND", "connection does not exist");
        }
        TkOpenPublishPlatformAdapter adapter = platform(connection.getChannelId());
        String accessToken = validAccessToken(connection, adapter, false);
        TkOpenPublishPlatformAdapter.PlatformUser user = adapter.queryUserInfo(accessToken);
        if (user.isAccessTokenInvalid()) {
            accessToken = validAccessToken(connection, adapter, true);
            user = adapter.queryUserInfo(accessToken);
        }
        if (!user.isSuccess()) {
            throw TkOpenApiException.badRequest("PROFILE_QUERY_FAILED",
                    StrUtil.blankToDefault(user.getFailReason(), "TikTok account profile query failed"));
        }
        applyUserProfile(connection, user);
        connection.setStatsUpdatedAt(LocalDateTime.now());
        connection.setFailReason(null);
        TkOpenTiktokConnectionDO profile = new TkOpenTiktokConnectionDO().setId(connection.getId())
                .setOpenId(connection.getOpenId()).setDisplayName(connection.getDisplayName())
                .setUsername(connection.getUsername()).setStatsUpdatedAt(connection.getStatsUpdatedAt());
        applyUserProfile(profile, user);
        connectionMapper.updateById(profile);
        return toConnectionResp(connection);
    }

    public void disconnect(String connectionId) {
        String clientId = TkOpenApiContext.getRequiredPrincipal().getClientId();
        TkOpenTiktokConnectionDO connection = connectionMapper.selectByClientAndConnectionId(clientId, connectionId);
        if (connection == null) {
            throw TkOpenApiException.notFound("CONNECTION_NOT_FOUND", "connection does not exist");
        }
        connectionMapper.update(null, Wrappers.lambdaUpdate(TkOpenTiktokConnectionDO.class)
                .eq(TkOpenTiktokConnectionDO::getId, connection.getId())
                .set(TkOpenTiktokConnectionDO::getAuthStatus, "DISCONNECTED")
                .set(TkOpenTiktokConnectionDO::getTokenStatus, "REVOKED")
                .set(TkOpenTiktokConnectionDO::getAccessTokenCipher, "")
                .set(TkOpenTiktokConnectionDO::getRefreshTokenCipher, null));
    }

    @Transactional(rollbackFor = Exception.class)
    public TkOpenTiktokAuthCallbackResult handleCallback(String code, String state, String error, String description) {
        if (StrUtil.isBlank(state)) {
            return TkOpenTiktokAuthCallbackResult.of(false, "OAuth state is missing");
        }
        TkOpenTiktokAuthSessionDO session = sessionMapper.selectByOauthStateForUpdate(state);
        if (session == null) {
            return TkOpenTiktokAuthCallbackResult.of(false, "Authorization session does not exist or has expired");
        }
        if ("SUCCESS".equals(session.getStatus())) {
            return TkOpenTiktokAuthCallbackResult.of(true, "TikTok authorization completed");
        }
        if (!"WAITING".equals(session.getStatus())) {
            return TkOpenTiktokAuthCallbackResult.of(false,
                    StrUtil.blankToDefault(session.getFailReason(), "Authorization session is no longer active"));
        }
        if (session.getExpireTime().isBefore(LocalDateTime.now())) {
            return TkOpenTiktokAuthCallbackResult.of(false, "Authorization session does not exist or has expired");
        }
        if (StrUtil.isNotBlank(error) || StrUtil.isBlank(code)) {
            failSession(session, StrUtil.blankToDefault(description, StrUtil.blankToDefault(error, "TikTok did not return code")));
            return TkOpenTiktokAuthCallbackResult.of(false, session.getFailReason());
        }
        return completeAuthorization(session, code, false);
    }

    private void pollQrSession(TkOpenTiktokAuthSessionDO session) {
        TkOpenPublishPlatformAdapter.QrStatusResult result = platform(session.getChannelId()).checkQrCode(session.getQrcodeToken());
        if (!result.isSuccess()) {
            failSession(session, result.getFailReason());
            return;
        }
        boolean ticketRequired = "confirmed".equalsIgnoreCase(result.getStatus())
                || "scanned".equalsIgnoreCase(result.getStatus());
        if (ticketRequired && StrUtil.isBlank(result.getClientTicket())) {
            failSession(session, "TikTok QR authorization failed: client_ticket is missing");
            return;
        }
        if (StrUtil.isNotBlank(result.getClientTicket())
                && !StrUtil.equals(result.getClientTicket(), session.getClientTicket())) {
            failSession(session, "TikTok QR authorization failed: client_ticket does not match");
            return;
        }
        if ("confirmed".equalsIgnoreCase(result.getStatus()) && StrUtil.isNotBlank(result.getAuthorizationCode())) {
            completeAuthorization(session, result.getAuthorizationCode(), true);
        } else if ("expired".equalsIgnoreCase(result.getStatus())) {
            session.setStatus("EXPIRED");
            session.setFailReason("QR authorization has expired");
            sessionMapper.updateById(session);
        }
    }

    private TkOpenTiktokAuthCallbackResult completeAuthorization(TkOpenTiktokAuthSessionDO session, String code,
                                                                  boolean fromQrCode) {
        try {
            String channel = TkTiktokChannelService.stored(session.getChannelId());
            TkOpenPublishPlatformAdapter adapter = platform(channel);
            TkOpenPublishPlatformAdapter.OAuthTokenResult token = adapter.exchangeCode(code,
                    fromQrCode ? null : redirectUri);
            if (!token.isSuccess()) {
                failSession(session, token.getFailReason());
                return TkOpenTiktokAuthCallbackResult.of(false, session.getFailReason());
            }
            TkOpenPublishPlatformAdapter.PlatformUser user = adapter.queryUserInfo(token.getAccessToken());
            TkOpenTiktokConnectionDO connection = connectionMapper.selectByClientAndExternalAccountId(
                    session.getClientId(), session.getExternalAccountId());
            if (connection == null) {
                connection = TkOpenTiktokConnectionDO.builder()
                        .connectionId(TkOpenApiIds.next("conn"))
                        .clientId(session.getClientId())
                        .externalAccountId(session.getExternalAccountId())
                        .channelId(channel)
                        .build();
            } else if (!channel.equals(TkTiktokChannelService.stored(connection.getChannelId()))
                    || !Objects.equals(connection.getOpenId(), token.getOpenId())) {
                failSession(session, "Authorization no longer matches the existing connection");
                return TkOpenTiktokAuthCallbackResult.of(false, session.getFailReason());
            }
            connection.setOpenId(token.getOpenId());
            connection.setDisplayName(user.isSuccess() ? user.getDisplayName() : token.getOpenId());
            connection.setUsername(user.isSuccess() ? user.getUsername() : token.getOpenId());
            connection.setAvatarUrl(user.isSuccess() ? user.getAvatarUrl() : null);
            if (user.isSuccess()) {
                applyUserProfile(connection, user);
                connection.setStatsUpdatedAt(LocalDateTime.now());
            }
            connection.setScopes(token.getScopes());
            connection.setAccessTokenCipher(secretCipher.encrypt(token.getAccessToken()));
            connection.setRefreshTokenCipher(secretCipher.encrypt(token.getRefreshToken()));
            connection.setAccessTokenExpireTime(LocalDateTime.now().plusSeconds(defaultLong(token.getAccessTokenExpiresIn(), 86400L)));
            connection.setRefreshTokenExpireTime(LocalDateTime.now().plusSeconds(defaultLong(token.getRefreshTokenExpiresIn(), 31536000L)));
            connection.setTokenStatus("NORMAL");
            connection.setAuthStatus("AUTHORIZED");
            connection.setLastAuthTime(LocalDateTime.now());
            connection.setFailReason(null);
            if (connection.getId() == null) connectionMapper.insert(connection); else connectionMapper.updateById(connection);
            session.setStatus("SUCCESS");
            session.setConnectionId(connection.getConnectionId());
            session.setAccountName(connection.getDisplayName());
            session.setFailReason(null);
            sessionMapper.updateById(session);
            callbackService.enqueue(session.getClientId(), "authorization.completed", "CONNECTION",
                    connection.getConnectionId(), authPayload(session, connection, "AUTHORIZED"));
            return TkOpenTiktokAuthCallbackResult.of(true, "TikTok authorization completed");
        } catch (Exception ex) {
            failSession(session, "TikTok authorization failed: " + ex.getMessage());
            return TkOpenTiktokAuthCallbackResult.of(false, session.getFailReason());
        }
    }

    private void failSession(TkOpenTiktokAuthSessionDO session, String reason) {
        session.setStatus("FAILED");
        session.setFailReason(StrUtil.maxLength(StrUtil.blankToDefault(reason, "Authorization failed"), 1000));
        sessionMapper.updateById(session);
        callbackService.enqueue(session.getClientId(), "authorization.failed", "AUTH_SESSION",
                session.getAuthSessionId(), authPayload(session, null, "FAILED"));
    }

    private Map<String, Object> authPayload(TkOpenTiktokAuthSessionDO session,
                                            TkOpenTiktokConnectionDO connection, String status) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("authSessionId", session.getAuthSessionId());
        payload.put("connectionId", connection == null ? null : connection.getConnectionId());
        payload.put("externalAccountId", session.getExternalAccountId());
        payload.put("accountName", connection == null ? null : connection.getDisplayName());
        if (connection != null) {
            payload.put("username", connection.getUsername());
            payload.put("avatarUrl", connection.getAvatarUrl());
            payload.put("bioDescription", connection.getBioDescription());
            payload.put("profileDeepLink", connection.getProfileDeepLink());
            payload.put("verified", connection.getVerified());
            payload.put("followerCount", connection.getFollowerCount());
            payload.put("followingCount", connection.getFollowingCount());
            payload.put("likesCount", connection.getLikesCount());
            payload.put("videoCount", connection.getVideoCount());
            payload.put("statsUpdatedAt", connection.getStatsUpdatedAt());
        }
        payload.put("status", status);
        payload.put("failReason", session.getFailReason());
        payload.put("clientState", session.getClientState());
        return payload;
    }

    private TkOpenTiktokAuthSessionDO requireSessionForUpdate(String clientId, String sessionId) {
        TkOpenTiktokAuthSessionDO session = sessionMapper.selectByClientAndSessionIdForUpdate(clientId, sessionId);
        if (session == null) {
            throw TkOpenApiException.notFound("AUTH_SESSION_NOT_FOUND", "authorization session does not exist");
        }
        return session;
    }

    private void expireIfNeeded(TkOpenTiktokAuthSessionDO session) {
        if ("WAITING".equals(session.getStatus()) && session.getExpireTime().isBefore(LocalDateTime.now())) {
            session.setStatus("EXPIRED");
            session.setFailReason("Authorization session has expired");
            sessionMapper.updateById(session);
        }
    }

    private TkOpenPublishPlatformAdapter platform(String channel) {
        return TkOpenTiktokPlatformAdapter.onChannel(platformRegistry.getRequired("TIKTOK"), channel);
    }

    private String validAccessToken(TkOpenTiktokConnectionDO connection,
                                    TkOpenPublishPlatformAdapter adapter, boolean force) {
        return connectionTokenService.getValidAccessToken(connection, adapter, force);
    }

    private void applyUserProfile(TkOpenTiktokConnectionDO connection,
                                  TkOpenPublishPlatformAdapter.PlatformUser user) {
        connection.setOpenId(StrUtil.blankToDefault(user.getOpenId(), connection.getOpenId()));
        connection.setDisplayName(StrUtil.blankToDefault(user.getDisplayName(), connection.getDisplayName()));
        connection.setUsername(StrUtil.blankToDefault(user.getUsername(), connection.getUsername()));
        connection.setAvatarUrl(user.getAvatarUrl());
        connection.setBioDescription(user.getBioDescription());
        connection.setProfileDeepLink(user.getProfileDeepLink());
        connection.setVerified(user.getVerified());
        connection.setFollowerCount(user.getFollowerCount());
        connection.setFollowingCount(user.getFollowingCount());
        connection.setLikesCount(user.getLikesCount());
        connection.setVideoCount(user.getVideoCount());
    }

    private long defaultLong(Long value, long fallback) {
        return value == null || value <= 0 ? fallback : value;
    }

    private TkOpenTiktokAuthVO.SessionResp toSessionResp(TkOpenTiktokAuthSessionDO session) {
        TkOpenTiktokAuthVO.SessionResp response = new TkOpenTiktokAuthVO.SessionResp();
        response.setAuthSessionId(session.getAuthSessionId());
        response.setExternalAccountId(session.getExternalAccountId());
        response.setClientState(session.getClientState());
        response.setAuthMode(session.getAuthMode());
        response.setAuthorizeUrl(session.getAuthorizeUrl());
        response.setQrcodeUrl(session.getQrcodeUrl());
        response.setQrcodeImageUrl(StrUtil.isBlank(session.getQrcodeUrl())
                ? null : buildQrCodeImageUrl(session.getQrcodeUrl()));
        response.setLaunchUrl(launchBaseUrl + "/" + session.getAuthSessionId() + "/launch");
        response.setStatus(session.getStatus());
        response.setExpireTime(session.getExpireTime());
        Instant expiresAt = session.getExpireTime().atZone(ZoneId.systemDefault()).toInstant();
        response.setExpiresAt(expiresAt.toString());
        response.setExpiresInSeconds(Math.max(0L, Duration.between(Instant.now(), expiresAt).getSeconds()));
        return response;
    }

    private boolean isQrMode(String authMode) {
        return "QR_CODE".equals(authMode) || "AUTO".equals(authMode);
    }

    private String buildQrCodeImageUrl(String qrcodeUrl) {
        byte[] png = QrCodeUtil.generatePng(qrcodeUrl, 320, 320);
        return "data:image/png;base64," + Base64.getEncoder().encodeToString(png);
    }

    private String applyClientTicket(String qrcodeUrl, String clientTicket) {
        String encodedTicket = java.net.URLEncoder.encode(clientTicket, StandardCharsets.UTF_8).replace("+", "%20");
        int index = qrcodeUrl.indexOf("client_ticket=");
        if (index < 0) {
            return qrcodeUrl + (qrcodeUrl.contains("?") ? "&" : "?") + "client_ticket=" + encodedTicket;
        }
        int valueStart = index + "client_ticket=".length();
        int valueEnd = qrcodeUrl.indexOf('&', valueStart);
        if (valueEnd < 0) {
            return qrcodeUrl.substring(0, valueStart) + encodedTicket;
        }
        return qrcodeUrl.substring(0, valueStart) + encodedTicket + qrcodeUrl.substring(valueEnd);
    }

    private String renderPage(String title, String message, String authorizeUrl, String qrcodeImageUrl,
                              String statusUrl) {
        StringBuilder html = new StringBuilder("<!doctype html><html><head><meta charset=\"utf-8\"><title>")
                .append(escapeHtml(title)).append("</title></head><body><h1>")
                .append(escapeHtml(title)).append("</h1><p id=\"message\">")
                .append(escapeHtml(StrUtil.blankToDefault(message, ""))).append("</p>");
        if (StrUtil.isNotBlank(qrcodeImageUrl)) {
            html.append("<img alt=\"TikTok QR code\" width=\"320\" height=\"320\" src=\"")
                    .append(escapeHtml(qrcodeImageUrl)).append("\">");
        }
        if (StrUtil.isNotBlank(authorizeUrl)) {
            html.append("<p><a href=\"").append(escapeHtml(authorizeUrl))
                    .append("\">Continue with browser authorization</a></p>");
        }
        if (StrUtil.isNotBlank(statusUrl)) {
            html.append("<script>(async function poll(){try{const r=await fetch('")
                    .append(escapeJs(statusUrl)).append("');const j=await r.json();const d=j.data||{};"
                            + "document.getElementById('message').textContent=d.status||'WAITING';"
                            + "if(d.status==='WAITING'){setTimeout(poll,3000);}else if(d.status==='SUCCESS'){"
                            + "document.getElementById('message').textContent='Authorization completed. You may close this window.';"
                            + "}else{setTimeout(poll,3000);}}catch(e){setTimeout(poll,5000);}})();</script>");
        }
        return html.append("</body></html>").toString();
    }

    private String escapeHtml(String value) {
        return StrUtil.blankToDefault(value, "").replace("&", "&amp;").replace("\"", "&quot;")
                .replace("<", "&lt;").replace(">", "&gt;");
    }

    private String escapeJs(String value) {
        return StrUtil.blankToDefault(value, "").replace("\\", "\\\\")
                .replace("'", "\\'").replace("\r", "\\r").replace("\n", "\\n");
    }

    private TkOpenTiktokAuthVO.SessionStatusResp toStatusResp(TkOpenTiktokAuthSessionDO session) {
        TkOpenTiktokAuthVO.SessionStatusResp response = new TkOpenTiktokAuthVO.SessionStatusResp();
        response.setAuthSessionId(session.getAuthSessionId());
        response.setExternalAccountId(session.getExternalAccountId());
        response.setClientState(session.getClientState());
        response.setConnectionId(session.getConnectionId());
        response.setAccountName(session.getAccountName());
        if (StrUtil.isNotBlank(session.getConnectionId())) {
            TkOpenTiktokConnectionDO connection = connectionMapper.selectByClientAndConnectionId(
                    session.getClientId(), session.getConnectionId());
            if (connection != null) {
                applyConnectionProfile(response, connection);
            }
        }
        response.setStatus(session.getStatus());
        response.setFailReason(session.getFailReason());
        response.setExpireTime(session.getExpireTime());
        Instant expiresAt = session.getExpireTime().atZone(ZoneId.systemDefault()).toInstant();
        response.setExpiresAt(expiresAt.toString());
        response.setExpiresInSeconds(Math.max(0L, Duration.between(Instant.now(), expiresAt).getSeconds()));
        return response;
    }

    private TkOpenTiktokAuthVO.ConnectionResp toConnectionResp(TkOpenTiktokConnectionDO connection) {
        TkOpenTiktokAuthVO.ConnectionResp response = new TkOpenTiktokAuthVO.ConnectionResp();
        response.setProviderIdentity(providerIdentity(connection));
        response.setConnectionId(connection.getConnectionId());
        response.setExternalAccountId(connection.getExternalAccountId());
        response.setAccountName(connection.getDisplayName());
        response.setUsername(connection.getUsername());
        response.setAvatarUrl(connection.getAvatarUrl());
        response.setBioDescription(connection.getBioDescription());
        response.setProfileDeepLink(connection.getProfileDeepLink());
        response.setVerified(connection.getVerified());
        response.setFollowerCount(connection.getFollowerCount());
        response.setFollowingCount(connection.getFollowingCount());
        response.setLikesCount(connection.getLikesCount());
        response.setVideoCount(connection.getVideoCount());
        response.setStatsUpdatedAt(connection.getStatsUpdatedAt());
        response.setAuthStatus(connection.getAuthStatus());
        response.setTokenStatus(connection.getTokenStatus());
        response.setLastAuthTime(connection.getLastAuthTime());
        return response;
    }

    private void applyConnectionProfile(TkOpenTiktokAuthVO.SessionStatusResp response,
                                        TkOpenTiktokConnectionDO connection) {
        response.setProviderIdentity(providerIdentity(connection));
        response.setAccountName(connection.getDisplayName());
        response.setUsername(connection.getUsername());
        response.setAvatarUrl(connection.getAvatarUrl());
        response.setBioDescription(connection.getBioDescription());
        response.setProfileDeepLink(connection.getProfileDeepLink());
        response.setVerified(connection.getVerified());
        response.setFollowerCount(connection.getFollowerCount());
        response.setFollowingCount(connection.getFollowingCount());
        response.setLikesCount(connection.getLikesCount());
        response.setVideoCount(connection.getVideoCount());
        response.setStatsUpdatedAt(connection.getStatsUpdatedAt());
    }

    private String providerIdentity(TkOpenTiktokConnectionDO connection) {
        if (TkOpenApiContext.getPrincipal() == null || connection == null || StrUtil.isBlank(connection.getOpenId())) {
            return null;
        }
        return DigestUtil.sha256Hex(("tiktok:" + connection.getOpenId()).getBytes(StandardCharsets.UTF_8));
    }

}
