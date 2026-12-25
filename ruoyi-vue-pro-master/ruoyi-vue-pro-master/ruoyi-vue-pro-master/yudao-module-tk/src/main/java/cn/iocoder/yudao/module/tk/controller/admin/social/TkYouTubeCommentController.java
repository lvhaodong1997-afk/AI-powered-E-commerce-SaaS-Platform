package cn.iocoder.yudao.module.tk.controller.admin.social;

import cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.tk.service.channel.TkYouTubeCommentService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletResponse;
import java.util.List;
import java.util.Map;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

@RestController
@RequiredArgsConstructor
@RequestMapping("/tk/channel-publish/youtube/history/{id}/comments")
public class TkYouTubeCommentController {
    private static final String READ = "@ss.hasPermission('tk:youtube-publish:query')";
    private static final String WRITE = READ + " and @ss.hasPermission('tk:youtube-publish:create')";
    private final TkYouTubeCommentService service;

    @ModelAttribute
    public void noCache(HttpServletResponse response) { response.setHeader("Cache-Control", "no-store"); }

    @PostMapping("/authorize") @ApiAccessLog(enable = false)
    @PreAuthorize(WRITE + " and @ss.hasPermission('tk:youtube-publish:authorize')")
    public CommonResult<Map<String, String>> authorize(@PathVariable("id") long id) {
        return success(service.authorize(id));
    }

    @PostMapping("/list") @ApiAccessLog(enable = false) @PreAuthorize(READ)
    public CommonResult<Map<String, Object>> list(@PathVariable("id") long id, @RequestBody TkYouTubeCommentService.Filters filters) {
        return success(service.list(id, filters));
    }

    @PostMapping("/actions") @ApiAccessLog(enable = false) @PreAuthorize(WRITE)
    public CommonResult<Map<String, Object>> change(@PathVariable("id") long id, @RequestBody TkYouTubeCommentService.Change change) {
        return success(service.change(id, change));
    }

    @GetMapping("/activity") @ApiAccessLog(enable = false) @PreAuthorize(READ)
    public CommonResult<List<Map<String, Object>>> activity(@PathVariable("id") long id) {
        return success(service.activity(id));
    }
}
