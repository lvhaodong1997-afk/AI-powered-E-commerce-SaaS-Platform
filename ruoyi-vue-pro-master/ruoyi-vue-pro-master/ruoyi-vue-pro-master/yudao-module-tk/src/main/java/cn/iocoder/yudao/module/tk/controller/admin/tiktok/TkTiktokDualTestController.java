package cn.iocoder.yudao.module.tk.controller.admin.tiktok;

import cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.tk.service.tiktok.TkTiktokDualAuthTestService;
import cn.iocoder.yudao.module.tk.service.tiktok.TkTiktokDualAuthTestService.Status;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import javax.annotation.Resource;
import javax.servlet.http.HttpServletResponse;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

@RestController
@RequestMapping("/tk/tiktok-auth/dual-test")
public class TkTiktokDualTestController {
    private static final String PERMISSION = "@ss.hasPermission('tk:tiktok-account:authorize')";
    @Resource
    private TkTiktokDualAuthTestService service;

    @ModelAttribute
    public void disableCaching(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
    }

    @GetMapping("/available")
    @PreAuthorize(PERMISSION)
    @ApiAccessLog(enable = false)
    public CommonResult<Boolean> available() {
        return success(service.available());
    }

    @PostMapping("/start")
    @PreAuthorize(PERMISSION)
    @ApiAccessLog(enable = false)
    public CommonResult<Status> start() {
        return success(service.start());
    }

    @GetMapping("/{id}/status")
    @PreAuthorize(PERMISSION)
    @ApiAccessLog(enable = false)
    public CommonResult<Status> status(@PathVariable("id") String id) {
        return success(service.status(id));
    }

    @PostMapping("/{id}/retry")
    @PreAuthorize(PERMISSION)
    @ApiAccessLog(enable = false)
    public CommonResult<Status> retry(@PathVariable("id") String id) {
        return success(service.retry(id));
    }

    @PostMapping("/{id}/close")
    @PreAuthorize(PERMISSION)
    @ApiAccessLog(enable = false)
    public CommonResult<Boolean> close(@PathVariable("id") String id) {
        service.close(id);
        return success(true);
    }

    @PostMapping(value = "/{id}/draft", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize(PERMISSION + " and @ss.hasPermission('tk:tiktok-publish:create')")
    @ApiAccessLog(enable = false)
    public CommonResult<Status> draft(@PathVariable("id") String id, @RequestParam("file") MultipartFile file,
                                      @RequestParam("confirmed") boolean confirmed) {
        return success(service.draft(id, file, confirmed));
    }

    @PostMapping("/{id}/verify")
    @PreAuthorize(PERMISSION)
    @ApiAccessLog(enable = false)
    public CommonResult<Status> verify(@PathVariable("id") String id) {
        return success(service.verify(id));
    }
}
