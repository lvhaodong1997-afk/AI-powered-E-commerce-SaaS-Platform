package cn.iocoder.yudao.module.tk.controller.open.business;

import cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog;
import cn.iocoder.yudao.framework.tenant.core.aop.TenantIgnore;
import cn.iocoder.yudao.module.tk.framework.openapi.TkOpenApiResponse;
import cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkBusinessOpenAuthorization;
import cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkBusinessOpenService;
import cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkBusinessSubmissionService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import javax.validation.Valid;
import java.util.List;

@RestController
@TenantIgnore
@RequiredArgsConstructor
@RequestMapping({"/admin-api/tk/open/v1/tiktok-business", "/admin-api/tk/open/v2/tiktok-business"})
public class TkOpenTiktokBusinessController {
    private final TkBusinessOpenService business;
    private final TkBusinessOpenAuthorization authorization;

    @PostMapping("/auth/sessions")
    @ApiAccessLog(enable = false)
    public TkOpenApiResponse<TkBusinessOpenAuthorization.SessionView> startAuthorization(HttpServletRequest request,
                                                                                        @RequestBody AuthStart body) {
        return TkOpenApiResponse.success(authorization.start(request.getQueryString(), body.kind));
    }

    @GetMapping("/auth/sessions/{id}")
    @ApiAccessLog(enable = false)
    public TkOpenApiResponse<TkBusinessOpenAuthorization.SessionView> session(HttpServletRequest request,
                                                                            @PathVariable("id") String id) {
        return TkOpenApiResponse.success(authorization.status(request.getQueryString(), id));
    }

    @lombok.Data
    public static class AuthStart { private String kind; }

    @GetMapping("/connections")
    @ApiAccessLog(enable = false)
    public TkOpenApiResponse<List<TkBusinessOpenService.ConnectionView>> connections(HttpServletRequest request) {
        return TkOpenApiResponse.success(business.connections(request.getQueryString()));
    }

    @GetMapping("/auth/connections/{id}")
    @ApiAccessLog(enable = false)
    public TkOpenApiResponse<TkBusinessOpenService.ConnectionView> authorization(HttpServletRequest request, @PathVariable("id") String id) {
        return TkOpenApiResponse.success(business.authorization(request.getQueryString(), id));
    }

    @PostMapping(value = "/media/{connectionId}/{type}", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    @ApiAccessLog(enable = false)
    public TkOpenApiResponse<TkBusinessOpenService.MediaView> upload(HttpServletRequest request, @PathVariable("connectionId") String connectionId,
                                                                     @PathVariable("type") String type, @RequestBody byte[] content) {
        return TkOpenApiResponse.success(business.upload(request.getQueryString(), connectionId, type, content));
    }

    @PostMapping(value = "/media/{connectionId}/video-url", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ApiAccessLog(enable = false)
    public TkOpenApiResponse<TkBusinessOpenService.MediaView> registerVideoUrl(HttpServletRequest request,
            @PathVariable("connectionId") String connectionId, @RequestBody TkBusinessOpenService.VideoUrl body) {
        return TkOpenApiResponse.success(business.registerVideoUrl(request.getQueryString(), connectionId, body));
    }

    @PostMapping("/publish/tasks")
    @ApiAccessLog(enable = false)
    public TkOpenApiResponse<TkBusinessSubmissionService.Task> create(HttpServletRequest request,
            @Valid @RequestBody TkBusinessOpenService.Publish body,
            @RequestHeader(name = "Idempotency-Key", required = false) String key) {
        return TkOpenApiResponse.success(business.create(request.getQueryString(), body, key));
    }

    @GetMapping("/publish/tasks/{id}")
    @ApiAccessLog(enable = false)
    public TkOpenApiResponse<TkBusinessSubmissionService.Task> status(HttpServletRequest request, @PathVariable("id") String id) {
        return TkOpenApiResponse.success(business.status(request.getQueryString(), id));
    }
}
