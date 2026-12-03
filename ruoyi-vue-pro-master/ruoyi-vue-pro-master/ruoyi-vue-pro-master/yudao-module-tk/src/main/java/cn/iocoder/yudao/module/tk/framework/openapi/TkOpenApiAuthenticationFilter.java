package cn.iocoder.yudao.module.tk.framework.openapi;

import cn.iocoder.yudao.framework.common.util.servlet.ServletUtils;
import cn.iocoder.yudao.module.tk.dal.dataobject.openapi.TkOpenApiRequestLogDO;
import cn.iocoder.yudao.module.tk.dal.mysql.openapi.TkOpenApiRequestLogMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.filter.OncePerRequestFilter;

import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDate;

@Slf4j
public class TkOpenApiAuthenticationFilter extends OncePerRequestFilter {
    private static final String YOUTUBE = "/admin-api/tk/open/v1/youtube/";
    private static final String FACEBOOK = "/admin-api/tk/open/v1/facebook/";
    private static final String INSTAGRAM = "/admin-api/tk/open/v1/instagram/";
    private static final String BUSINESS = "/admin-api/tk/open/v1/tiktok-business/";
    static final String BUSINESS_RELAY = "/admin-api/tk/open/v2/tiktok-business/";

    public static final String HEADER_CLIENT_ID = "X-TK-Client-Id";
    public static final String HEADER_TIMESTAMP = "X-TK-Timestamp";
    public static final String HEADER_NONCE = "X-TK-Nonce";
    public static final String HEADER_REQUEST_ID = "X-TK-Request-Id";
    public static final String HEADER_SIGNATURE = "X-TK-Signature";
    public static final String HEADER_CONTENT_SHA256 = "X-TK-Content-SHA256";
    public static final String VERIFIED_CHUNK_DIGEST = TkOpenApiAuthenticationFilter.class.getName() + ".chunkDigest";
    private static final java.util.regex.Pattern BUSINESS_VIDEO_PART = java.util.regex.Pattern.compile(BUSINESS_RELAY
            + "video-uploads/bizconn_[0-9a-f]{32}/[0-9a-f]{64}/chunks/[0-7]");

    private final TkOpenApiAuthenticationService authenticationService;
    private final TkOpenApiRequestLogMapper requestLogMapper;
    private final int maxSignedBodyBytes;

    public TkOpenApiAuthenticationFilter(TkOpenApiAuthenticationService authenticationService,
                                         TkOpenApiRequestLogMapper requestLogMapper,
                                         @Value("${tk.open-api.max-signed-body-bytes:8388608}") int maxSignedBodyBytes) {
        this.authenticationService = authenticationService;
        this.requestLogMapper = requestLogMapper;
        this.maxSignedBodyBytes = maxSignedBodyBytes;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        if (uri != null && (uri.startsWith(BUSINESS) || uri.startsWith(BUSINESS_RELAY))) {
            return "OPTIONS".equalsIgnoreCase(request.getMethod());
        }
        if (uri != null && (uri.startsWith(FACEBOOK) || uri.startsWith(INSTAGRAM))) {
            return "OPTIONS".equals(request.getMethod()) || (("GET".equals(request.getMethod()) || "HEAD".equals(request.getMethod()))
                    && uri.matches("/admin-api/tk/open/v1/(facebook|instagram)/provider-media/metatask_[0-9a-f]{32}"));
        }
        if (uri != null && uri.startsWith(YOUTUBE)) {
            return "OPTIONS".equalsIgnoreCase(request.getMethod()) || ("GET".equals(request.getMethod())
                    && (uri.equals(YOUTUBE + "auth/callback") || uri.matches(YOUTUBE + "auth/sessions/ytauth_[0-9a-f]{32}/launch")));
        }
        if (uri != null && uri.startsWith("/admin-api/tk/open/v1/x/")) {
            return "OPTIONS".equalsIgnoreCase(request.getMethod()) || (uri.matches(
                    "/admin-api/tk/open/v1/x/auth/sessions/[A-Za-z0-9_-]{43}/consent")
                    && ("GET".equals(request.getMethod()) || "POST".equals(request.getMethod())));
        }
        return uri == null || !uri.contains("/tk/open/v1/tiktok/")
                || uri.endsWith("/auth/callback") || isPublicLaunchUri(uri)
                || "OPTIONS".equalsIgnoreCase(request.getMethod());
    }

    private boolean isPublicLaunchUri(String uri) {
        return uri.matches(".*/auth/sessions/[^/]+/launch(?:/status)?$");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        long started = System.currentTimeMillis();
        String requestId = resolveRequestId(request.getHeader(HEADER_REQUEST_ID));
        String clientId = request.getHeader(HEADER_CLIENT_ID);
        String requestTarget = requestTarget(request);
        String clientIp = resolveClientIp(request);
        String errorCode = null;
        response.setHeader(HEADER_REQUEST_ID, requestId);
        try {
            if (isBusinessVideoPart(request)) {
                if (request.getQueryString() != null) {
                    throw TkOpenApiException.badRequest("BUSINESS_VIDEO_UPLOAD_INVALID", "Video chunks do not accept a query string");
                }
                if (clientId == null || request.getHeader(HEADER_SIGNATURE) == null) {
                    throw TkOpenApiException.unauthorized("OPEN_API_AUTH_HEADER_MISSING", "required authentication header is missing");
                }
                String digest = request.getHeader(HEADER_CONTENT_SHA256);
                if (digest == null || !digest.matches("[0-9a-f]{64}")) {
                    throw TkOpenApiException.badRequest("BUSINESS_VIDEO_DIGEST_REQUIRED", "Provide the lowercase SHA-256 of the chunk");
                }
                TkOpenApiPrincipal principal = authenticationService.authenticateDigest(new TkOpenApiAuthRequest(
                        clientId, request.getHeader(HEADER_TIMESTAMP), request.getHeader(HEADER_NONCE),
                        request.getHeader(HEADER_SIGNATURE), request.getMethod(), requestTarget,
                        null, clientIp, "tiktok-business.publish"), digest);
                TkOpenApiContext.set(principal, requestId, true);
                request.setAttribute(VERIFIED_CHUNK_DIGEST, digest);
                filterChain.doFilter(request, response);
                return;
            }
            TkOpenApiCachedBodyRequest cachedRequest = cacheBody(request);
            TkOpenApiPrincipal principal = authenticationService.authenticate(new TkOpenApiAuthRequest(
                    clientId, request.getHeader(HEADER_TIMESTAMP), request.getHeader(HEADER_NONCE),
                    request.getHeader(HEADER_SIGNATURE), request.getMethod(), requestTarget,
                    cachedRequest.getBody(), clientIp, requiredPermission(request.getRequestURI())));
            TkOpenApiContext.set(principal, requestId, request.getRequestURI().startsWith(BUSINESS_RELAY));
            filterChain.doFilter(cachedRequest, response);
        } catch (TkOpenApiException ex) {
            errorCode = ex.getCode();
            writeError(response, ex.getHttpStatus(), ex.getCode(), ex.getMessage(), requestId);
        } catch (Exception ex) {
            errorCode = "OPEN_API_INTERNAL_ERROR";
            log.error("[doFilterInternal][requestId({}) open API request failed]", requestId, ex);
            writeError(response, 500, errorCode, "internal server error", requestId);
        } finally {
            TkOpenApiContext.clear();
            saveRequestLog(requestId, clientId, request.getMethod(), requestTarget, response.getStatus(), errorCode,
                    System.currentTimeMillis() - started, clientIp);
        }
    }

    static boolean isBusinessVideoPart(HttpServletRequest request) {
        return "PUT".equals(request.getMethod()) && BUSINESS_VIDEO_PART.matcher(request.getRequestURI()).matches();
    }

    private TkOpenApiCachedBodyRequest cacheBody(HttpServletRequest request) throws IOException {
        long contentLength = request.getContentLengthLong();
        if (contentLength > maxSignedBodyBytes) {
            throw new TkOpenApiException("OPEN_API_BODY_TOO_LARGE", "signed request body is too large", 413);
        }
        byte[] body = hasBody(request) ? readBody(request.getInputStream()) : new byte[0];
        return new TkOpenApiCachedBodyRequest(request, body);
    }

    private byte[] readBody(InputStream input) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream(
                (int) Math.min((long) maxSignedBodyBytes + 1L, 8192L));
        byte[] buffer = new byte[8192];
        while (output.size() <= maxSignedBodyBytes) {
            int remaining = (int) Math.min(buffer.length,
                    (long) maxSignedBodyBytes + 1L - output.size());
            int count = input.read(buffer, 0, remaining);
            if (count < 0) {
                break;
            }
            if (count == 0) {
                int value = input.read();
                if (value < 0) {
                    break;
                }
                output.write(value);
            } else {
                output.write(buffer, 0, count);
            }
        }
        if (output.size() > maxSignedBodyBytes) {
            throw new TkOpenApiException("OPEN_API_BODY_TOO_LARGE", "signed request body is too large", 413);
        }
        return output.toByteArray();
    }

    private boolean hasBody(HttpServletRequest request) {
        return !("GET".equalsIgnoreCase(request.getMethod()) || "HEAD".equalsIgnoreCase(request.getMethod()));
    }

    private String resolveClientIp(HttpServletRequest request) {
        String remoteAddress = request.getRemoteAddr();
        if (isLoopback(remoteAddress)) {
            String nginxRealIp = request.getHeader("X-Real-IP");
            if (nginxRealIp != null) {
                nginxRealIp = nginxRealIp.trim();
                if (!nginxRealIp.contains(",") && !nginxRealIp.contains("/")
                        && TkOpenApiIpMatcher.isValidRules(nginxRealIp)) {
                    return nginxRealIp;
                }
            }
        }
        return remoteAddress;
    }

    private boolean isLoopback(String address) {
        return "127.0.0.1".equals(address) || "0:0:0:0:0:0:0:1".equals(address) || "::1".equals(address);
    }

    private String requestTarget(HttpServletRequest request) {
        String query = request.getQueryString();
        return request.getRequestURI() + (query == null || query.isEmpty() ? "" : "?" + query);
    }

    private String requiredPermission(String uri) {
        if (uri.startsWith(BUSINESS) || uri.startsWith(BUSINESS_RELAY)) {
            String suffix = uri.substring(uri.startsWith(BUSINESS) ? BUSINESS.length() : BUSINESS_RELAY.length());
            return "tiktok-business." + TkBusinessOpenOperation.permissionFor(suffix);
        }
        if (uri.startsWith(FACEBOOK) || uri.startsWith(INSTAGRAM)) {
            String platform = uri.startsWith(FACEBOOK) ? "facebook" : "instagram";
            String suffix = uri.substring(uri.startsWith(FACEBOOK) ? FACEBOOK.length() : INSTAGRAM.length());
            return platform + (suffix.startsWith("media/") || suffix.startsWith("publish/") ? ".publish" : ".auth");
        }
        if (uri.startsWith(YOUTUBE)) {
            return (uri.startsWith(YOUTUBE + "media/") || uri.startsWith(YOUTUBE + "publish/"))
                    ? "youtube.publish" : "youtube.auth";
        }
        if (uri.startsWith("/admin-api/tk/open/v1/x/")) {
            return (uri.startsWith("/admin-api/tk/open/v1/x/publish/") || uri.startsWith("/admin-api/tk/open/v1/x/media/")) ? "x.publish" : "x.auth";
        }
        if (uri.contains("/media/")) {
            return "media";
        }
        if (uri.contains("/publish/")) {
            return "publish";
        }
        return "auth";
    }

    private String resolveRequestId(String requested) {
        if (requested != null && requested.matches("[A-Za-z0-9._:-]{1,128}")) {
            return requested;
        }
        return TkOpenApiIds.next("req");
    }

    private void writeError(HttpServletResponse response, int status, String code, String message, String requestId) {
        response.setStatus(status);
        ServletUtils.writeJSON(response, TkOpenApiResponse.error(code, message, requestId));
    }

    private void saveRequestLog(String requestId, String clientId, String method, String target, int status,
                                String errorCode, long duration, String clientIp) {
        if (clientId == null || clientId.trim().isEmpty()) {
            return;
        }
        try {
            requestLogMapper.insert(TkOpenApiRequestLogDO.builder()
                    .requestId(requestId)
                    .clientId(clientId)
                    .httpMethod(method)
                    .requestTarget(target)
                    .httpStatus(status)
                    .errorCode(errorCode)
                    .durationMs(duration)
                    .clientIp(clientIp)
                    .requestDate(LocalDate.now())
                    .build());
        } catch (Exception ex) {
            log.warn("[saveRequestLog][requestId({}) failed]", requestId, ex);
        }
    }
}
