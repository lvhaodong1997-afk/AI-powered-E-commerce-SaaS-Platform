package cn.iocoder.yudao.module.tk.controller.open.business;

import cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog;
import cn.iocoder.yudao.framework.tenant.core.aop.TenantIgnore;
import cn.iocoder.yudao.module.tk.framework.openapi.TkOpenApiAuthenticationFilter;
import cn.iocoder.yudao.module.tk.framework.openapi.TkOpenApiResponse;
import cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkBusinessVideoUploadService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import java.io.IOException;

@RestController
@TenantIgnore
@RequiredArgsConstructor
@RequestMapping("/admin-api/tk/open/v2/tiktok-business/video-uploads/{connection}/{key}")
public class TkBusinessVideoUploadController {
    private final TkBusinessVideoUploadService service;

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ApiAccessLog(enable = false)
    public TkOpenApiResponse<TkBusinessVideoUploadService.View> start(@PathVariable("connection") String connection,
            @PathVariable("key") String key, HttpServletRequest request, @RequestBody Start body) {
        return TkOpenApiResponse.success(service.start(request.getQueryString(), connection, key, body.fileSize));
    }

    @GetMapping
    @ApiAccessLog(enable = false)
    public TkOpenApiResponse<TkBusinessVideoUploadService.View> status(@PathVariable("connection") String connection,
            @PathVariable("key") String key, HttpServletRequest request) {
        return TkOpenApiResponse.success(service.status(request.getQueryString(), connection, key));
    }

    @PutMapping(value = "/chunks/{index}", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    @ApiAccessLog(enable = false)
    public TkOpenApiResponse<TkBusinessVideoUploadService.View> chunk(@PathVariable("connection") String connection,
            @PathVariable("key") String key, @PathVariable("index") int index, HttpServletRequest request) throws IOException {
        return TkOpenApiResponse.success(service.chunk(request.getQueryString(), connection, key, index,
                request.getContentLengthLong(), (String) request.getAttribute(TkOpenApiAuthenticationFilter.VERIFIED_CHUNK_DIGEST), request.getInputStream()));
    }

    @PostMapping("/complete")
    @ApiAccessLog(enable = false)
    public TkOpenApiResponse<TkBusinessVideoUploadService.View> complete(@PathVariable("connection") String connection,
            @PathVariable("key") String key, HttpServletRequest request) {
        return TkOpenApiResponse.success(service.complete(request.getQueryString(), connection, key));
    }

    @DeleteMapping
    @ApiAccessLog(enable = false)
    public TkOpenApiResponse<Boolean> cancel(@PathVariable("connection") String connection,
            @PathVariable("key") String key, HttpServletRequest request) {
        service.cancel(request.getQueryString(), connection, key);
        return TkOpenApiResponse.success(true);
    }

    @lombok.Data public static class Start { private long fileSize; }
}
